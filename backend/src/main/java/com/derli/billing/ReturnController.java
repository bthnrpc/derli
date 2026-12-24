package com.derli.billing;

import com.derli.common.ApiException;
import com.derli.common.DocumentNumbers;
import com.derli.customer.LedgerEntry;
import com.derli.customer.LedgerService;
import com.derli.security.CurrentUser;
import com.derli.stock.StockMove;
import com.derli.stock.StockService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * İade ve fiyat farkı faturası (Odoo'daki alacak dekontu): kesilmiş faturanın bir kısmı ya da tamamı geri alınır.
 * Kurallar: satır başına iade, faturadaki adetten daha önce iade edilenler düşüldükten sonra kalanı aşamaz. İade cariye alacak yazar
 * (INVOICE_RETURN) ve bağlı olduğu faturayı kapatır; fatura zaten ödenmişse müşteri alacaklı kalır, para "Para iadesi" ile geri ödenir.
 * "Ürün stoğa dönsün" seçilirse ürünlü satırlar çıktığı maliyetle stoğa girer. İade silinmez, iptal edilir (ters kayıt).
 */
@RestController
@RequestMapping("/api/invoices")
@RequiredArgsConstructor
@Transactional
public class ReturnController {
    private final JdbcClient jdbc;
    private final InvoiceService invoices;
    private final LedgerService ledger;
    private final StockService stock;
    private final DocumentNumbers numbers;
    private final CurrentUser currentUser;
    private final com.derli.collab.Activity activity;

    /** priceDiff doluysa satır fiyat farkıdır: ürün geri gelmez, adet x fark kadar alacak yazılır. */
    public record LineInput(@NotNull Long lineId, @NotNull @Positive @Digits(integer = 12, fraction = 3) BigDecimal qty, @Positive @Digits(integer = 11, fraction = 4) BigDecimal priceDiff) {}
    public record Input(@NotNull @PastOrPresent LocalDate date, @Size(max = 300) String reason, boolean restock, @NotEmpty @Size(max = 300) List<@Valid LineInput> lines) {}
    /** left: bu satırdan hâlâ iade edilebilecek adet. */
    public record Returnable(Long lineId, String description, BigDecimal qty, String unit, BigDecimal unitPrice, int vatRate, BigDecimal left) {}
    public record ReturnLine(String description, BigDecimal qty, String unit, BigDecimal unitPrice, int vatRate, BigDecimal net) {}
    public record Return(Long id, String no, LocalDate date, String reason, boolean restock, BigDecimal net, BigDecimal vat, BigDecimal total, String status, String createdBy, List<ReturnLine> lines) {}
    public record View(List<Returnable> lines, List<Return> returns) {}

    @GetMapping("/{id}/returns")
    @Transactional(readOnly = true)
    View view(@PathVariable Long id) {
        invoices.find(id);
        List<Return> returns = new ArrayList<>();
        jdbc.sql("select id, no, return_date, reason, restock, net, vat, total, status, created_by from invoice_return where invoice_id = :i order by id desc").param("i", id).query((rs, n) ->
                returns.add(new Return(rs.getLong(1), rs.getString(2), rs.getObject(3, LocalDate.class), rs.getString(4), rs.getBoolean(5), rs.getBigDecimal(6), rs.getBigDecimal(7), rs.getBigDecimal(8), rs.getString(9), rs.getString(10),
                        jdbc.sql("select description, qty, unit, unit_price, vat_rate, net from invoice_return_line where return_id = :r order by id").param("r", rs.getLong(1)).query(ReturnLine.class).list()))).list();
        return new View(jdbc.sql("""
                select l.id as line_id, l.description, l.qty, l.unit, l.unit_price, l.vat_rate,
                       l.qty - coalesce((select sum(rl.qty) from invoice_return_line rl join invoice_return r on r.id = rl.return_id where rl.invoice_line_id = l.id and r.status = 'ISSUED' and not rl.price_diff), 0) as left
                from invoice_line l where l.invoice_id = :i order by l.id
                """).param("i", id).query(Returnable.class).list(), returns);
    }

    @PostMapping("/{id}/returns")
    View create(@PathVariable Long id, @Valid @RequestBody Input in) {
        Invoice inv = invoices.find(id);
        if (inv.getStatus() != Invoice.Status.ISSUED) throw ApiException.rule("Yalnızca kesilmiş faturaya iade yazılır");
        if (in.date().isBefore(inv.getIssueDate())) throw ApiException.rule("İade tarihi fatura tarihinden önce olamaz");
        List<Returnable> left = view(id).lines();
        record Ready(InvoiceLine line, BigDecimal qty, BigDecimal price, boolean diff, BigDecimal net) {}
        List<Ready> ready = new ArrayList<>();
        for (LineInput l : in.lines()) {
            InvoiceLine line = inv.getLines().stream().filter(x -> x.getId().equals(l.lineId())).findFirst().orElseThrow(() -> ApiException.rule("Satır bu faturaya ait değil"));
            BigDecimal can = left.stream().filter(x -> x.lineId().equals(l.lineId())).findFirst().orElseThrow().left();
            boolean diff = l.priceDiff() != null;
            if (diff && l.priceDiff().compareTo(line.getUnitPrice()) > 0) throw ApiException.rule(line.getDescription() + " için fiyat farkı birim fiyatı aşamaz");
            if (diff && l.qty().compareTo(line.getQty()) > 0) throw ApiException.rule(line.getDescription() + " için adet faturadakini aşamaz");
            if (!diff && l.qty().compareTo(can) > 0) throw ApiException.rule(line.getDescription() + " için en çok " + can.stripTrailingZeros().toPlainString() + " " + line.getUnit() + " iade edilebilir");
            BigDecimal price = diff ? l.priceDiff() : line.getUnitPrice();
            ready.add(new Ready(line, l.qty(), price, diff, InvoiceTotals.lineNet(l.qty(), price)));
        }
        InvoiceTotals t = InvoiceTotals.of(ready.stream().map(r -> new InvoiceTotals.Line(r.net(), r.line().getVatRate())).toList(), inv.getWithholdingTenths());
        BigDecimal before = jdbc.sql("select coalesce(sum(total), 0) from invoice_return where invoice_id = :i and status = 'ISSUED'").param("i", id).query(BigDecimal.class).single();
        if (before.add(t.payable()).compareTo(inv.getPayable()) > 0) throw ApiException.rule("İadelerin toplamı faturanın tutarını aşamaz");
        String no = numbers.next("IAD");
        Long rid = jdbc.sql("""
                insert into invoice_return (no, invoice_id, customer_id, return_date, reason, restock, net, vat, total, created_by) values (:no, :i, :c, :d, :r, :s, :net, :vat, :total, :by) returning id
                """).param("no", no).param("i", id).param("c", inv.getCustomer().getId()).param("d", in.date()).param("r", in.reason() == null || in.reason().isBlank() ? null : in.reason().trim(), java.sql.Types.VARCHAR)
                .param("s", in.restock()).param("net", t.net()).param("vat", t.vat()).param("total", t.payable()).param("by", currentUser.get().getFullName()).query(Long.class).single();
        for (Ready r : ready) {
            jdbc.sql("insert into invoice_return_line (return_id, invoice_line_id, description, qty, unit, unit_price, vat_rate, net, price_diff) values (:r, :l, :d, :q, :u, :p, :v, :n, :pd)").param("r", rid).param("l", r.line().getId())
                    .param("d", (r.diff() ? "Fiyat farkı: " : "") + r.line().getDescription()).param("q", r.qty()).param("u", r.line().getUnit()).param("p", r.price()).param("pd", r.diff()).param("v", r.line().getVatRate()).param("n", r.net()).update();
            // Ürün çıktığı maliyetle stoğa döner (maliyeti bilinmiyorsa bugünkü ortalamasıyla)
            if (in.restock() && !r.diff() && r.line().getProduct() != null)
                stock.giveBack(r.line().getProduct().getId(), r.qty(), r.line().getUnitCost() != null ? r.line().getUnitCost() : r.line().getProduct().getAvgCost(), no);
        }
        ledger.credit(inv.getCustomer(), LedgerEntry.Type.INVOICE_RETURN, in.date(), t.payable(), no, "İade faturası (" + inv.getNo() + ")", "INVOICE", id);
        activity.flow("INVOICE", id, "İade faturası yazıldı: " + no + ", " + t.payable().toPlainString() + " ₺" + (in.restock() ? ", ürünler stoğa döndü" : ""));
        return view(id);
    }

    /** Yanlış yazılan iade: cariye ters kayıt atılır, stoğa dönen ürün yeniden çıkar. */
    @PostMapping("/returns/{returnId}/cancel")
    View cancel(@PathVariable Long returnId) {
        var r = jdbc.sql("select invoice_id, no, total, restock from invoice_return where id = :r and status = 'ISSUED'").param("r", returnId)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getBigDecimal(3), rs.getBoolean(4)}).optional().orElseThrow(() -> ApiException.rule("İade bulunamadı ya da zaten iptal edilmiş"));
        Invoice inv = invoices.find((Long) r[0]);
        jdbc.sql("update invoice_return set status = 'CANCELLED' where id = :r").param("r", returnId).update();
        if ((Boolean) r[3])
            jdbc.sql("select l.product_id, rl.qty from invoice_return_line rl join invoice_line l on l.id = rl.invoice_line_id where rl.return_id = :r and l.product_id is not null and not rl.price_diff").param("r", returnId)
                    .query((rs, n) -> stock.issue(rs.getLong(1), rs.getBigDecimal(2), StockMove.Type.RETURN, (String) r[1])).list();
        ledger.debit(inv.getCustomer(), LedgerEntry.Type.INVOICE_RETURN_CANCEL, LocalDate.now(), (BigDecimal) r[2], (String) r[1], "İade faturası iptal edildi", "INVOICE", inv.getId());
        activity.flow("INVOICE", inv.getId(), "İade faturası iptal edildi: " + r[1]);
        return view(inv.getId());
    }
}
