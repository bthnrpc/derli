package com.derli.purchase;

import com.derli.billing.InvoiceTotals;
import com.derli.common.ApiException;
import com.derli.common.DocumentNumbers;
import com.derli.security.CurrentUser;
import com.derli.stock.StockService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * Tedarikçiye iade: alış faturasının bir kısmı ya da tamamı geri gönderilir. Tedarikçiye olan borç azalır; stoğa girmiş satır stoktan çıkar
 * (ürün bu arada satıldıysa iade edilemez). Birimin kullanımına, demirbaşa ya da bir işe alınan satırın iadesi yalnızca borcu düşürür.
 */
@RestController
@RequestMapping("/api/purchases")
@RequiredArgsConstructor
@Transactional
public class PurchaseReturnController {
    private final JdbcClient jdbc;
    private final SupplierController suppliers;
    private final StockService stock;
    private final DocumentNumbers numbers;
    private final CurrentUser currentUser;
    private final com.derli.collab.Activity activity;

    public record LineInput(@NotNull Long lineId, @NotNull @Positive @Digits(integer = 12, fraction = 3) BigDecimal qty) {}
    public record Input(@NotNull @PastOrPresent LocalDate date, @Size(max = 300) String reason, @NotEmpty @Size(max = 300) List<@Valid LineInput> lines) {}
    public record Returnable(Long lineId, Long productId, String description, BigDecimal qty, String unit, BigDecimal unitPrice, int vatRate, String useKind, BigDecimal left) {}
    public record Return(Long id, String no, LocalDate date, String reason, BigDecimal net, BigDecimal vat, BigDecimal total, String status, String createdBy) {}
    public record View(List<Returnable> lines, List<Return> returns) {}

    @GetMapping("/{id}/returns")
    @Transactional(readOnly = true)
    View view(@PathVariable Long id) {
        return new View(jdbc.sql("""
                select l.id as line_id, l.product_id, l.description, l.qty, l.unit, l.unit_price, l.vat_rate, l.use_kind,
                       l.qty - coalesce((select sum(rl.qty) from purchase_return_line rl join purchase_return r on r.id = rl.return_id where rl.purchase_line_id = l.id and r.status = 'ISSUED'), 0) as left
                from purchase_line l where l.purchase_id = :i order by l.id
                """).param("i", id).query(Returnable.class).list(),
                jdbc.sql("select id, no, return_date as date, reason, net, vat, total, status, created_by from purchase_return where purchase_id = :i order by id desc").param("i", id).query(Return.class).list());
    }

    @PostMapping("/{id}/returns")
    View create(@PathVariable Long id, @Valid @RequestBody Input in) {
        var p = jdbc.sql("select supplier_id, no, status, doc_date, branch_id from purchase where id = :i").param("i", id)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getString(3), rs.getObject(4, LocalDate.class), rs.getObject(5)}).optional().orElseThrow(() -> ApiException.notFound("Alış faturası"));
        com.derli.common.BranchScope.guard(p[4] == null ? null : ((Number) p[4]).longValue());
        if (!"POSTED".equals(p[2])) throw ApiException.rule("İptal edilmiş alışa iade yazılmaz");
        if (in.date().isBefore((LocalDate) p[3])) throw ApiException.rule("İade tarihi alış tarihinden önce olamaz");
        List<Returnable> left = view(id).lines();
        record Ready(Returnable line, BigDecimal qty, BigDecimal net) {}
        List<Ready> ready = new ArrayList<>();
        for (LineInput l : in.lines()) {
            Returnable line = left.stream().filter(x -> x.lineId().equals(l.lineId())).findFirst().orElseThrow(() -> ApiException.rule("Satır bu alışa ait değil"));
            if (l.qty().compareTo(line.left()) > 0) throw ApiException.rule(line.description() + " için en çok " + line.left().stripTrailingZeros().toPlainString() + " " + line.unit() + " iade edilebilir");
            ready.add(new Ready(line, l.qty(), InvoiceTotals.lineNet(l.qty(), line.unitPrice())));
        }
        InvoiceTotals t = InvoiceTotals.of(ready.stream().map(r -> new InvoiceTotals.Line(r.net(), r.line().vatRate())).toList(), 0);
        String no = numbers.next("AIA");
        Long rid = jdbc.sql("insert into purchase_return (no, purchase_id, supplier_id, return_date, reason, net, vat, total, created_by) values (:no, :p, :s, :d, :r, :net, :vat, :total, :by) returning id")
                .param("no", no).param("p", id).param("s", p[0]).param("d", in.date()).param("r", in.reason() == null || in.reason().isBlank() ? null : in.reason().trim(), Types.VARCHAR)
                .param("net", t.net()).param("vat", t.vat()).param("total", t.payable()).param("by", currentUser.get().getFullName()).query(Long.class).single();
        for (Ready r : ready) {
            jdbc.sql("insert into purchase_return_line (return_id, purchase_line_id, description, qty, unit, unit_price, vat_rate, net) values (:r, :l, :d, :q, :u, :p, :v, :n)").param("r", rid).param("l", r.line().lineId())
                    .param("d", r.line().description()).param("q", r.qty()).param("u", r.line().unit()).param("p", r.line().unitPrice()).param("v", r.line().vatRate()).param("n", r.net()).update();
            // Yalnızca stoğa girmiş satır stoktan çıkar; ürün kullanıldıysa StockService iadeyi reddeder
            if ("STOCK".equals(r.line().useKind()) && r.line().productId() != null) stock.undoReceive(r.line().productId(), r.qty(), r.line().unitPrice(), no);
        }
        suppliers.post((Long) p[0], in.date(), "PURCHASE_RETURN", null, t.payable(), BigDecimal.ZERO, no, "Tedarikçiye iade (" + p[1] + ")");
        activity.flow("PURCHASE", id, "Tedarikçiye iade yazıldı: " + no + ", " + t.payable().toPlainString() + " ₺");
        return view(id);
    }

    /** Yanlış yazılan iade: borç geri yazılır, stoktan çıkan ürün aynı maliyetle yeniden girer. */
    @PostMapping("/returns/{returnId}/cancel")
    View cancel(@PathVariable Long returnId) {
        var r = jdbc.sql("select purchase_id, supplier_id, no, total from purchase_return where id = :r and status = 'ISSUED'").param("r", returnId)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getBigDecimal(4)}).optional().orElseThrow(() -> ApiException.rule("İade bulunamadı ya da zaten iptal edilmiş"));
        jdbc.sql("update purchase_return set status = 'CANCELLED' where id = :r").param("r", returnId).update();
        jdbc.sql("select l.product_id, rl.qty, rl.unit_price from purchase_return_line rl join purchase_line l on l.id = rl.purchase_line_id where rl.return_id = :r and l.use_kind = 'STOCK' and l.product_id is not null")
                .param("r", returnId).query((rs, n) -> { stock.receive(rs.getLong(1), rs.getBigDecimal(2), rs.getBigDecimal(3), (String) r[2], "İade iptali"); return 0; }).list();
        suppliers.post((Long) r[1], LocalDate.now(), "PURCHASE_RETURN_CANCEL", null, BigDecimal.ZERO, (BigDecimal) r[3], (String) r[2], "Tedarikçiye iade iptal edildi");
        activity.flow("PURCHASE", (Long) r[0], "Tedarikçiye iade iptal edildi: " + r[2]);
        return view((Long) r[0]);
    }
}
