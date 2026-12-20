package com.derli.purchase;

import com.derli.billing.InvoiceTotals;
import com.derli.common.ApiException;
import com.derli.security.CurrentUser;
import com.derli.settings.Definitions;
import com.derli.stock.Product;
import com.derli.stock.ProductRepository;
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

/** Alış faturası: ürünlü satırlar stoğa girer, gider satırları kazanç raporunda gider olur. */
@RestController
@RequestMapping("/api/purchases")
@RequiredArgsConstructor
@Transactional
public class PurchaseController {
    private final com.derli.collab.Activity activity;
    private final JdbcClient jdbc;
    private final SupplierController suppliers;
    private final ProductRepository products;
    private final StockService stock;
    private final Definitions definitions;
    private final CurrentUser currentUser;

    public record LineInput(Long productId, Long expenseTypeId, @Size(max = 300) String description, @NotNull @Positive @Digits(integer = 12, fraction = 3) BigDecimal qty,
                            @NotNull @PositiveOrZero @Digits(integer = 11, fraction = 4) BigDecimal unitPrice, @Min(0) @Max(100) int vatRate) {}
    public record Input(@NotNull Long supplierId, @NotBlank @Size(max = 60) String no, @NotNull @PastOrPresent LocalDate docDate, LocalDate dueDate, @Size(max = 500) String note,
                        @NotEmpty @Size(max = 300) List<@Valid LineInput> lines) {}
    public record Line(Long id, Long productId, Long expenseTypeId, String description, BigDecimal qty, String unit, BigDecimal unitPrice, int vatRate, BigDecimal net) {}
    /** openAmount: ödemeler en eski faturadan düşüldükten sonra kalan. */
    public record Purchase(Long id, String no, Long supplierId, String supplierTitle, String status, LocalDate docDate, LocalDate dueDate, BigDecimal net, BigDecimal vat, BigDecimal total,
                           BigDecimal openAmount, String note, String createdBy, Long branchId) {}
    public record Detail(Purchase purchase, List<Line> lines) {}

    private static final String SELECT = """
            with b as (select supplier_id, sum(credit - debit) as balance from supplier_entry group by supplier_id),
                 o as (select id, sum(total) over (partition by supplier_id order by doc_date desc, id desc) - total as newer from purchase where status = 'POSTED')
            select p.id, p.no, p.supplier_id, s.title as supplier_title, p.status, p.doc_date, p.due_date, p.net, p.vat, p.total,
                   case when p.status = 'POSTED' then greatest(0, least(p.total, coalesce(b.balance, 0) - o.newer)) else 0 end as open_amount, p.note, p.created_by, p.branch_id
            from purchase p join supplier s on s.id = p.supplier_id left join b on b.supplier_id = p.supplier_id left join o on o.id = p.id
            """;

    @GetMapping
    List<Purchase> list(@RequestParam(defaultValue = "0") long supplierId) {
        return jdbc.sql(SELECT + " where (:s = 0 or p.supplier_id = :s) and (:allBranches or p.branch_id in (:branches)) order by p.doc_date desc, p.id desc limit 2000").param("s", supplierId)
                .param("allBranches", com.derli.common.BranchScope.all()).param("branches", com.derli.common.BranchScope.ids()).query(Purchase.class).list();
    }

    @GetMapping("/{id}")
    Detail get(@PathVariable Long id) {
        Purchase found = jdbc.sql(SELECT + " where p.id = :id").param("id", id).query(Purchase.class).optional().orElseThrow(() -> ApiException.notFound("Alış faturası"));
        com.derli.common.BranchScope.guard(found.branchId());
        return new Detail(found,
                jdbc.sql("select id, product_id, expense_type_id, description, qty, unit, unit_price, vat_rate, net from purchase_line where purchase_id = :id order by id").param("id", id).query(Line.class).list());
    }

    @PostMapping
    Detail create(@Valid @RequestBody Input in) {
        SupplierController.Supplier s = suppliers.get(in.supplierId());
        LocalDate due = in.dueDate() != null ? in.dueDate() : in.docDate().plusDays(s.paymentDays());
        if (due.isBefore(in.docDate())) throw ApiException.rule("Vade, fatura tarihinden önce olamaz");
        record Ready(LineInput in, Product product, String description, String unit, BigDecimal net) {}
        List<Ready> lines = new ArrayList<>();
        for (LineInput l : in.lines()) {
            if ((l.productId() == null) == (l.expenseTypeId() == null)) throw ApiException.rule("Her satırda ürün veya gider türü seçilmeli");
            Product p = l.productId() == null ? null : products.findById(l.productId()).orElseThrow(() -> ApiException.notFound("Ürün"));
            String name = p != null ? p.getName() : definitions.require(Definitions.Kind.EXPENSE_TYPE, l.expenseTypeId(), "Gider türü").name();
            String text = l.description() == null || l.description().isBlank() ? name : p == null ? name + ": " + l.description().trim() : l.description().trim();
            lines.add(new Ready(l, p, text.length() > 300 ? text.substring(0, 300) : text, p != null ? p.getUnit() : "Adet", InvoiceTotals.lineNet(l.qty(), l.unitPrice())));
        }
        InvoiceTotals t = InvoiceTotals.of(lines.stream().map(l -> new InvoiceTotals.Line(l.net(), l.in().vatRate())).toList(), 0);
        Long id = jdbc.sql("""
                insert into purchase (no, supplier_id, doc_date, due_date, net, vat, total, note, created_by, branch_id) values (:no, :s, :d, :due, :net, :vat, :total, :note, :u, :branch) returning id
                """).param("branch", com.derli.common.BranchScope.active(), Types.BIGINT).param("no", in.no().trim()).param("s", s.id()).param("d", in.docDate()).param("due", due).param("net", t.net()).param("vat", t.vat()).param("total", t.payable())
                .param("note", in.note(), Types.VARCHAR).param("u", currentUser.get().getFullName()).query(Long.class).single();
        activity.flow("PURCHASE", id, "Alış kaydedildi: " + in.no().trim());
        for (Ready l : lines) {
            jdbc.sql("""
                    insert into purchase_line (purchase_id, product_id, expense_type_id, description, qty, unit, unit_price, vat_rate, net) values (:p, :pr, :e, :t, :q, :un, :up, :v, :n)
                    """).param("p", id).param("pr", l.in().productId(), Types.BIGINT).param("e", l.in().expenseTypeId(), Types.BIGINT).param("t", l.description()).param("q", l.in().qty())
                    .param("un", l.unit()).param("up", l.in().unitPrice()).param("v", l.in().vatRate()).param("n", l.net()).update();
            if (l.product() != null) stock.receive(l.product().getId(), l.in().qty(), l.in().unitPrice(), in.no().trim(), s.title());
        }
        suppliers.post(s.id(), in.docDate(), "PURCHASE", null, BigDecimal.ZERO, t.payable(), in.no().trim(), in.note());
        return get(id);
    }

    /** Stok ve borç ters kayıtla geri alınır. Gelen ürün satılmışsa iptal edilemez. */
    @PostMapping("/{id}/cancel")
    Detail cancel(@PathVariable Long id) {
        Detail d = get(id);
        if (jdbc.sql("update purchase set status = 'CANCELLED' where id = :id and status = 'POSTED'").param("id", id).update() == 0) throw ApiException.rule("Alış faturası zaten iptal edilmiş");
        for (Line l : d.lines()) if (l.productId() != null) stock.undoReceive(l.productId(), l.qty(), l.unitPrice(), d.purchase().no());
        suppliers.post(d.purchase().supplierId(), LocalDate.now(), "PURCHASE_CANCEL", null, d.purchase().total(), BigDecimal.ZERO, d.purchase().no(), null);
        return get(id);
    }
}
