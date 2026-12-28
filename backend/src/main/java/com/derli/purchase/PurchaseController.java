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

/**
 * Alış faturası. Her satır alınan şeyin nereye gittiğini söyler (`use_kind`): STOCK stoğa girer; CONSUME birimin kullanımıdır (sarf, gider yazılır);
 * ASSET demirbaştır (demirbaş kaydı açılır); JOB belli bir proje ya da servis kaydı içindir (o işin maliyeti). Yalnızca STOCK stoğa dokunur.
 * Satır bir bütçeye yazılabilir; bütçeden KDV hariç tutar düşer.
 */
@RestController
@RequestMapping("/api/purchases")
@RequiredArgsConstructor
@Transactional
public class PurchaseController {
    private final OrderController orders;
    private final com.derli.collab.Activity activity;
    private final JdbcClient jdbc;
    private final SupplierController suppliers;
    private final ProductRepository products;
    private final StockService stock;
    private final Definitions definitions;
    private final CurrentUser currentUser;
    private final com.derli.settings.Modules modules;
    private final com.derli.work.Notifier notifier;

    public record LineInput(Long productId, Long expenseTypeId, @Size(max = 300) String description, @NotNull @Positive @Digits(integer = 12, fraction = 3) BigDecimal qty,
                            @NotNull @PositiveOrZero @Digits(integer = 11, fraction = 4) BigDecimal unitPrice, @Min(0) @Max(100) int vatRate,
                            @Pattern(regexp = "STOCK|CONSUME|ASSET|JOB") String useKind, Long departmentId, Long projectId, Long ticketId, Long budgetId) {}
    public record Input(@NotNull Long supplierId, @NotBlank @Size(max = 60) String no, @NotNull @PastOrPresent LocalDate docDate, LocalDate dueDate, @Size(max = 500) String note,
                        @NotEmpty @Size(max = 300) List<@Valid LineInput> lines, Long requestId, Long orderId) {}
    public record Line(Long id, Long productId, Long expenseTypeId, String description, BigDecimal qty, String unit, BigDecimal unitPrice, int vatRate, BigDecimal net,
                       String useKind, Long departmentId, String departmentName, Long projectId, String projectName, Long ticketId, String ticketNo, Long budgetId, String budgetName) {}
    public record AssetRef(Long id, String name, String serialNo, String personName, String status) {}
    /** openAmount: ödemeler en eski faturadan düşüldükten sonra kalan. */
    public record Purchase(Long id, String no, Long supplierId, String supplierTitle, String status, LocalDate docDate, LocalDate dueDate, BigDecimal net, BigDecimal vat, BigDecimal total,
                           BigDecimal openAmount, String note, String createdBy, Long branchId) {}
    public record Detail(Purchase purchase, List<Line> lines, Long requestId, String requestNo, List<AssetRef> assets, Long orderId, String orderNo) {}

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

    public record Option(Long id, String name) {}
    /** Alış formundaki "nereye gidiyor" seçimleri: birimler, açık bütçeler ve (proje modülü açıksa) projeler. */
    public record Options(List<Option> departments, List<Option> budgets, List<Option> projects) {}

    @GetMapping("/options")
    Options options() {
        return new Options(jdbc.sql("select id, name from department order by name").query(Option.class).list(),
                jdbc.sql("select id, name from budget where active order by name").query(Option.class).list(),
                !modules.has(com.derli.settings.Modules.PROJE) ? List.of() : jdbc.sql("select id, name from project order by name limit 500").query(Option.class).list());
    }

    @GetMapping("/{id}")
    Detail get(@PathVariable Long id) {
        Purchase found = jdbc.sql(SELECT + " where p.id = :id").param("id", id).query(Purchase.class).optional().orElseThrow(() -> ApiException.notFound("Alış faturası"));
        com.derli.common.BranchScope.guard(found.branchId());
        var request = jdbc.sql("select r.id, r.no from request r join purchase p on p.request_id = r.id where p.id = :id").param("id", id).query((rs, i) -> new Object[] {rs.getLong(1), rs.getString(2)}).optional();
        var order = jdbc.sql("select o.id, o.no from purchase_order o join purchase p on p.order_id = o.id where p.id = :id").param("id", id).query((rs, i) -> new Object[] {rs.getLong(1), rs.getString(2)}).optional();
        return new Detail(found,
                jdbc.sql("""
                        select l.id, l.product_id, l.expense_type_id, l.description, l.qty, l.unit, l.unit_price, l.vat_rate, l.net, l.use_kind, l.department_id, d.name as department_name,
                               l.project_id, pr.name as project_name, l.ticket_id, t.no as ticket_no, l.budget_id, b.name as budget_name
                        from purchase_line l left join department d on d.id = l.department_id left join project pr on pr.id = l.project_id left join ticket t on t.id = l.ticket_id left join budget b on b.id = l.budget_id
                        where l.purchase_id = :id order by l.id
                        """).param("id", id).query(Line.class).list(),
                request.map(r -> (Long) r[0]).orElse(null), request.map(r -> (String) r[1]).orElse(null),
                jdbc.sql("select a.id, a.name, a.serial_no, p.name as person_name, a.status from asset a left join person p on p.id = a.person_id where a.purchase_id = :id order by a.id").param("id", id).query(AssetRef.class).list(),
                order.map(r -> (Long) r[0]).orElse(null), order.map(r -> (String) r[1]).orElse(null));
    }

    @PostMapping
    Detail create(@Valid @RequestBody Input in) {
        SupplierController.Supplier s = suppliers.get(in.supplierId());
        LocalDate due = in.dueDate() != null ? in.dueDate() : in.docDate().plusDays(s.paymentDays());
        if (due.isBefore(in.docDate())) throw ApiException.rule("Vade, fatura tarihinden önce olamaz");
        record Ready(LineInput in, Product product, String description, String unit, BigDecimal net, String use) {}
        List<Ready> lines = new ArrayList<>();
        for (LineInput l : in.lines()) {
            String use = l.useKind() != null ? l.useKind() : l.productId() != null ? "STOCK" : "CONSUME";
            boolean free = l.productId() == null && l.expenseTypeId() == null, blank = l.description() == null || l.description().isBlank();
            if (l.productId() != null && l.expenseTypeId() != null) throw ApiException.rule("Satırda ürün ve gider türü birlikte seçilemez");
            if (free && blank) throw ApiException.rule("Ürün seçilmeyen satırda ne alındığı yazılmalı");
            if (use.equals("STOCK") && l.productId() == null) throw ApiException.rule("Stoğa girecek satırda ürün seçilmeli");
            target(use, l);
            Product p = l.productId() == null ? null : products.findById(l.productId()).orElseThrow(() -> ApiException.notFound("Ürün"));
            String name = p != null ? p.getName() : free ? null : definitions.require(Definitions.Kind.EXPENSE_TYPE, l.expenseTypeId(), "Gider türü").name();
            String text = blank ? name : name == null || p != null ? l.description().trim() : name + ": " + l.description().trim();
            lines.add(new Ready(l, p, text.length() > 300 ? text.substring(0, 300) : text, p != null ? p.getUnit() : "Adet", InvoiceTotals.lineNet(l.qty(), l.unitPrice()), use));
        }
        InvoiceTotals t = InvoiceTotals.of(lines.stream().map(l -> new InvoiceTotals.Line(l.net(), l.in().vatRate())).toList(), 0);
        Long id = jdbc.sql("""
                insert into purchase (no, supplier_id, doc_date, due_date, net, vat, total, note, created_by, branch_id) values (:no, :s, :d, :due, :net, :vat, :total, :note, :u, :branch) returning id
                """).param("branch", com.derli.common.BranchScope.active(), Types.BIGINT).param("no", in.no().trim()).param("s", s.id()).param("d", in.docDate()).param("due", due).param("net", t.net()).param("vat", t.vat()).param("total", t.payable())
                .param("note", in.note(), Types.VARCHAR).param("u", currentUser.get().getFullName()).query(Long.class).single();
        activity.flow("PURCHASE", id, "Alış kaydedildi: " + in.no().trim());
        for (Ready l : lines) {
            jdbc.sql("""
                    insert into purchase_line (purchase_id, product_id, expense_type_id, description, qty, unit, unit_price, vat_rate, net, use_kind, department_id, project_id, ticket_id, budget_id)
                    values (:p, :pr, :e, :t, :q, :un, :up, :v, :n, :use, :dep, :prj, :tk, :bud)
                    """).param("use", l.use()).param("dep", l.in().departmentId(), Types.BIGINT).param("prj", l.in().projectId(), Types.BIGINT).param("tk", l.in().ticketId(), Types.BIGINT)
                    .param("bud", l.in().budgetId(), Types.BIGINT).param("p", id).param("pr", l.in().productId(), Types.BIGINT).param("e", l.in().expenseTypeId(), Types.BIGINT).param("t", l.description()).param("q", l.in().qty())
                    .param("un", l.unit()).param("up", l.in().unitPrice()).param("v", l.in().vatRate()).param("n", l.net()).update();
            // Yalnızca stoğa alınan satır stoğa girer; sarf, demirbaş ve iş için alınan doğrudan kullanılır
            if (l.use().equals("STOCK")) stock.receive(l.product().getId(), l.in().qty(), l.in().unitPrice(), in.no().trim(), s.title());
            if (l.use().equals("ASSET")) assets(id, in.docDate(), l.description(), l.in(), l.net());
        }
        if (in.requestId() != null) fulfil(in.requestId(), id, in.no().trim());
        // Siparişten açılan alış: gelen miktar siparişe sayılır
        if (in.orderId() != null) {
            if (!orders.get(in.orderId()).order().supplierId().equals(s.id())) throw ApiException.rule("Sipariş başka bir tedarikçiye verilmiş");
            orders.received(in.orderId(), id, in.no().trim(), in.lines());
        }
        suppliers.post(s.id(), in.docDate(), "PURCHASE", null, BigDecimal.ZERO, t.payable(), in.no().trim(), in.note());
        return get(id);
    }

    /** Stok ve borç ters kayıtla geri alınır. Gelen ürün satılmışsa iptal edilemez. */
    @PostMapping("/{id}/cancel")
    Detail cancel(@PathVariable Long id) {
        Detail d = get(id);
        if (jdbc.sql("update purchase set status = 'CANCELLED' where id = :id and status = 'POSTED'").param("id", id).update() == 0) throw ApiException.rule("Alış faturası zaten iptal edilmiş");
        // Gelen e-Faturadan açıldıysa fatura yeniden bekleyenlere döner: doğrusu yeniden girilebilsin
        jdbc.sql("update incoming_invoice set status = 'NEW', purchase_id = null where purchase_id = :id").param("id", id).update();
        if (jdbc.sql("select count(*) from asset where purchase_id = :id and person_id is not null").param("id", id).query(Long.class).single() > 0)
            throw ApiException.rule("Bu alıştan gelen demirbaş birine zimmetli. Önce zimmeti geri alın");
        for (Line l : d.lines()) if ("STOCK".equals(l.useKind())) stock.undoReceive(l.productId(), l.qty(), l.unitPrice(), d.purchase().no());
        jdbc.sql("update asset set status = 'DISPOSED', disposed_on = current_date, note = left(coalesce(note || ' ', '') || 'Alış iptal edildi', 500) where purchase_id = :id and status = 'ACTIVE'").param("id", id).update();
        // Talepten doğan alış iptal edilirse talep yeniden "onaylandı, alınacak" olur
        jdbc.sql("update request set status = 'APPROVED', purchase_id = null where purchase_id = :id").param("id", id).update();
        orders.unreceived(id, d.purchase().no());
        suppliers.post(d.purchase().supplierId(), LocalDate.now(), "PURCHASE_CANCEL", null, d.purchase().total(), BigDecimal.ZERO, d.purchase().no(), null);
        return get(id);
    }

    /** Satırın gittiği yerin tutarlı olduğunu denetler: iş için alınan tek bir işe bağlanır, birim ve bütçe gerçekten vardır. */
    private void target(String use, LineInput l) {
        if (use.equals("JOB")) {
            if ((l.projectId() == null) == (l.ticketId() == null)) throw ApiException.rule("İş için alınan satırda bir proje ya da bir servis kaydı seçilmeli");
            // Modüller arası alan: proje ve servis kaydı yalnızca o modül açıkken kabul edilir
            if (l.projectId() != null && (!modules.has(com.derli.settings.Modules.PROJE) || count("project", l.projectId()) == 0)) throw ApiException.notFound("Proje");
            if (l.ticketId() != null && (!modules.has(com.derli.settings.Modules.SERVIS) || count("ticket", l.ticketId()) == 0)) throw ApiException.notFound("Servis kaydı");
        } else if (l.projectId() != null || l.ticketId() != null) throw ApiException.rule("Proje ya da servis kaydı yalnızca iş için alınan satırda seçilir");
        if (l.departmentId() != null && count("department", l.departmentId()) == 0) throw ApiException.notFound("Birim");
        if (l.budgetId() != null && jdbc.sql("select count(*) from budget where id = :i and active").param("i", l.budgetId()).query(Long.class).single() == 0) throw ApiException.rule("Seçilen bütçe yok ya da kapatılmış");
    }

    private long count(String table, Long id) {
        return jdbc.sql("select count(*) from " + table + " where id = :i").param("i", id).query(Long.class).single();
    }

    /** Demirbaş satırı: tam sayılı ve makul adetlerde her biri ayrı demirbaş olur (seri no ve zimmet tek tek tutulur), değilse tek kayıt. */
    private void assets(Long purchaseId, LocalDate day, String name, LineInput l, BigDecimal net) {
        boolean each = l.qty().stripTrailingZeros().scale() <= 0 && l.qty().compareTo(BigDecimal.valueOf(100)) <= 0;
        int n = each ? l.qty().intValueExact() : 1;
        for (int i = 0; i < n; i++)
            jdbc.sql("insert into asset (name, acquired_on, cost, purchase_id, department_id) values (:n, :d, :c, :p, :dep)").param("n", name.length() > 200 ? name.substring(0, 200) : name).param("d", day)
                    .param("c", each ? l.unitPrice().setScale(2, java.math.RoundingMode.HALF_UP) : net).param("p", purchaseId).param("dep", l.departmentId(), Types.BIGINT).update();
    }

    /** Onaylanmış satınalma talebi bu alışla karşılanır: talep kapanır, isteyen kişiye haber gider. */
    private void fulfil(Long requestId, Long purchaseId, String no) {
        if (jdbc.sql("update request set status = 'DONE', purchase_id = :p where id = :r and status = 'APPROVED' and purchase_id is null").param("p", purchaseId).param("r", requestId).update() == 0)
            throw ApiException.rule("Talep onaylanmış ve henüz alınmamış olmalı");
        jdbc.sql("update purchase set request_id = :r where id = :p").param("r", requestId).param("p", purchaseId).update();
        activity.flow("REQUEST", requestId, "Alındı: " + no);
        var r = jdbc.sql("select user_id, no from request where id = :r").param("r", requestId).query((rs, i) -> new Object[] {rs.getLong(1), rs.getString(2)}).single();
        notifier.send(List.of((Long) r[0]), "Talebiniz alındı: " + r[1], "/talepler/" + requestId);
    }
}
