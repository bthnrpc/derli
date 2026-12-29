package com.derli.pos;

import com.derli.billing.Invoice;
import com.derli.billing.InvoiceService;
import com.derli.common.ApiException;
import com.derli.common.BranchScope;
import com.derli.customer.Customer;
import com.derli.customer.CustomerRepository;
import com.derli.customer.LedgerService;
import com.derli.finance.MoneyService;
import com.derli.sale.SaleService;
import com.derli.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * Satış noktası (Odoo'daki satış noktasının sade hali): tezgâhta hızlı satış ve anında tahsilat, tek adımda.
 * Kendi parası ve stoğu yoktur: satışı SaleService yazar (stok oradan düşer), tahsilat LedgerService ve MoneyService ile girer ve satışın belgesine
 * bağlanır; yani satış noktasından geçen her şey Satışlar, cari ve kasa ekranlarında normal kayıt olarak görünür.
 * Fatura istenirse fatura kesilir ve tahsilat KDV'li tutardır; istenmezse cari satış olur ve KDV yazılmaz (cari satışta KDV olmaz kuralı).
 * Müşteri seçilmezse satış "Perakende müşteri" kartına yazılır (ilk satışta kendiliğinden açılır). Burada yalnızca kimin, hangi yöntemle,
 * ne zaman sattığı saklanır; gün sonu özeti buradan çıkar.
 */
@RestController
@RequestMapping("/api/pos")
@RequiredArgsConstructor
@Transactional
public class PosController {
    private final JdbcClient jdbc;
    private final com.derli.security.Access access;
    private final SaleService sales;
    private final InvoiceService invoices;
    private final LedgerService ledger;
    private final MoneyService money;
    private final CustomerRepository customers;
    private final CurrentUser currentUser;

    public record LineInput(@NotNull Long productId, @NotNull @Positive @Digits(integer = 9, fraction = 3) BigDecimal qty, @NotNull @PositiveOrZero @Digits(integer = 11, fraction = 4) BigDecimal unitPrice, @Min(0) @Max(100) Integer vatRate) {}
    /** Parçalı ödemede yöntem başına tutar; toplamı satışın tutarına eşit olmalıdır. */
    public record Pay(@NotNull Long methodId, @NotNull @Positive @Digits(integer = 12, fraction = 2) BigDecimal amount) {}
    /** payments boşsa satışın tamamı methodId ile tahsil edilir. */
    /**
     * clientKey: satışı yapan cihazın ürettiği anahtar. Bağlantı yokken cihazda bekleyen satış sonradan gönderilir; aynı anahtar ikinci kez gelirse
     * (cevap yolda kaybolduysa) yeni satış açılmaz, ilk satışın sonucu döner. soldAt: satışın cihazda yapıldığı an (yalnızca bekleyen satışta).
     */
    public record Input(Long customerId, Long methodId, boolean invoice, @NotEmpty @Size(max = 200) List<@Valid LineInput> lines, @Size(max = 6) List<@Valid Pay> payments,
                        @Size(max = 40) @Pattern(regexp = "^[A-Za-z0-9-]*$") String clientKey, Instant soldAt) {}
    /** Kasa sayımı: açılışta kasadaki nakit, o ana kadarki nakit satış, beklenen (ikisinin toplamı); kapanışta sayılan ve fark. */
    public record Session(Long id, Instant openedAt, String openedBy, BigDecimal openingCash, BigDecimal cashSales, BigDecimal expectedCash, Instant closedAt, BigDecimal countedCash, BigDecimal difference, String note, long sales) {}
    public record OpenInput(@NotNull @PositiveOrZero @Digits(integer = 12, fraction = 2) BigDecimal openingCash) {}
    public record CloseInput(@NotNull @PositiveOrZero @Digits(integer = 12, fraction = 2) BigDecimal countedCash, @Size(max = 500) String note) {}
    public record Done(Long saleId, String saleNo, Long invoiceId, String invoiceNo, BigDecimal amount, String customerTitle, String method) {}
    public record Row(Long id, Instant soldAt, Long saleId, String saleNo, String saleStatus, Long invoiceId, String invoiceNo, String customerTitle, String method, BigDecimal amount, String soldBy) {}
    public record Total(String method, long count, BigDecimal amount) {}
    public record Day(LocalDate date, List<Row> rows, List<Total> totals, BigDecimal total, long count, List<Session> sessions) {}
    public record Walkin(Long id, String title) {}

    /** Müşteri seçilmeyen satışların yazıldığı kart; henüz açılmadıysa boş döner. */
    @GetMapping("/walkin")
    @Transactional(readOnly = true)
    Walkin walkin() {
        return jdbc.sql("select c.id, c.title from customer c join app_settings s on s.pos_customer_id = c.id").query(Walkin.class).optional().orElse(new Walkin(null, "Perakende müşteri"));
    }

    private Customer retail() {
        Long id = jdbc.sql("select pos_customer_id from app_settings").query(Long.class).optional().orElse(null);
        if (id != null) return customers.findById(id).orElseThrow();
        Customer c = new Customer();
        c.setTitle("Perakende müşteri");
        c.setPaymentDays(0);
        c = customers.save(c);
        jdbc.sql("update app_settings set pos_customer_id = :c").param("c", c.getId()).update();
        return c;
    }

    @PostMapping("/sales")
    Done sell(@Valid @RequestBody Input in) {
        String key = in.clientKey() == null || in.clientKey().isBlank() ? null : in.clientKey();
        if (key != null) {
            var before = jdbc.sql("""
                    select o.id, o.no, i.id, i.no, ps.amount, c.title, (select string_agg(pm.name, ' + ' order by pp.id) from pos_payment pp join definition pm on pm.id = pp.method_id where pp.pos_sale_id = ps.id)
                    from pos_sale ps join sale_order o on o.id = ps.sale_id join customer c on c.id = o.customer_id left join invoice i on i.id = ps.invoice_id where ps.client_key = :k
                    """).param("k", key).query((rs, n) -> new Done(rs.getLong(1), rs.getString(2), (Long) rs.getObject(3), rs.getString(4), rs.getBigDecimal(5), rs.getString(6), rs.getString(7))).optional();
            if (before.isPresent()) return before.get();
        }
        Customer c = in.customerId() == null ? retail() : customers.findById(in.customerId()).orElseThrow(() -> ApiException.notFound("Müşteri"));
        // Bekleyen satış kendi gününe yazılır; saat ileri ya da 30 günden eskiyse bugüne
        Instant at = in.soldAt() != null && key != null && in.soldAt().isBefore(Instant.now().plusSeconds(300)) && in.soldAt().isAfter(Instant.now().minus(java.time.Duration.ofDays(30))) ? in.soldAt() : null;
        LocalDate today = at == null ? LocalDate.now() : at.atZone(java.time.ZoneId.of("Europe/Istanbul")).toLocalDate();
        List<SaleService.LineInput> lines = in.lines().stream().map(l -> new SaleService.LineInput(l.productId(), null, l.qty(), l.unitPrice(), l.vatRate())).toList();
        // Faturalı: satış onaylanır, fatura kesilir. Faturasız: cari satış olarak tamamlanır, borç KDV'siz yazılır. İkisinde de stok satışta düşer.
        // Fatura kesmek Satış'ın özel iznidir; izni olmayan kasiyer cari satış olarak tamamlar
        if (in.invoice()) access.require("satis.fatura");
        SaleService.Sale sale = sales.create(c.getId(), today, null, "Satış noktası", false, true, !in.invoice(), lines).sale();
        Invoice inv = in.invoice() ? invoices.issue(sales.invoice(sale.id())) : null;
        BigDecimal amount = inv != null ? inv.getPayable() : sale.net();
        // Ödeme: tek yöntem ya da parçalı (yarısı nakit, yarısı kart gibi). Her parça kendi kasasına ya da bankasına yazılır, hepsi aynı belgeye bağlanır
        List<Pay> pays = in.payments() == null || in.payments().isEmpty() ? (in.methodId() == null ? List.<Pay>of() : List.of(new Pay(in.methodId(), amount))) : in.payments();
        if (pays.isEmpty()) throw ApiException.rule("Ödeme yöntemi seçin");
        if (amount.signum() > 0 && pays.stream().map(Pay::amount).reduce(BigDecimal.ZERO, BigDecimal::add).compareTo(amount) != 0)
            throw ApiException.rule("Ödemelerin toplamı satışın tutarına eşit olmalı: " + amount.toPlainString() + " ₺");
        List<String> names = new java.util.ArrayList<>();
        for (Pay p : pays) {
            String name = jdbc.sql("select name from definition where id = :i and kind = 'PAYMENT_METHOD' and active").param("i", p.methodId()).query(String.class).optional().orElseThrow(() -> ApiException.notFound("Ödeme yöntemi"));
            names.add(name);
            if (amount.signum() <= 0) continue;
            Long moneyId = money.post(money.accountOf(p.methodId()), today, p.amount(), "CUSTOMER", c.getTitle(), null);
            ledger.payment(c, name, today, p.amount(), inv != null ? inv.getNo() : sale.no(), "Satış noktası", inv != null ? "INVOICE" : "SALE", inv != null ? inv.getId() : sale.id(), null, moneyId);
        }
        String method = String.join(" + ", names);
        Long posId = jdbc.sql("insert into pos_sale (sale_id, invoice_id, method_id, amount, user_id, branch_id, session_id, client_key, sold_at) values (:s, :i, :m, :a, :u, :b, :ses, :ck, coalesce(cast(:at as timestamptz), now())) returning id").param("s", sale.id())
                .param("ck", key, Types.VARCHAR).param("at", at == null ? null : at.toString(), Types.VARCHAR).param("i", inv == null ? null : inv.getId(), Types.BIGINT)
                .param("m", pays.get(0).methodId()).param("a", amount).param("u", currentUser.get().getId()).param("b", BranchScope.active(), Types.BIGINT)
                .param("ses", jdbc.sql("select id from pos_session where user_id = :u and closed_at is null").param("u", currentUser.get().getId()).query(Long.class).optional().orElse(null), Types.BIGINT).query(Long.class).single();
        for (Pay p : pays) jdbc.sql("insert into pos_payment (pos_sale_id, method_id, amount) values (:s, :m, :a)").param("s", posId).param("m", p.methodId()).param("a", amount.signum() > 0 ? p.amount() : BigDecimal.ZERO).update();
        return new Done(sale.id(), sale.no(), inv == null ? null : inv.getId(), inv == null ? null : inv.getNo(), amount, c.getTitle(), method);
    }

    /** Gün sonu: o günün satış noktası satışları ve ödeme yöntemine göre toplamları. İptal edilen satış listede görünür, toplama girmez. */
    @GetMapping("/day")
    @Transactional(readOnly = true)
    Day day(@RequestParam(required = false) LocalDate date) {
        LocalDate d = date == null ? LocalDate.now() : date;
        boolean all = BranchScope.all();
        List<Row> rows = jdbc.sql("""
                select ps.id, ps.sold_at, o.id as sale_id, o.no as sale_no, o.status as sale_status, i.id as invoice_id, i.no as invoice_no, c.title as customer_title,
                       (select string_agg(pm.name, ' + ' order by pp.id) from pos_payment pp join definition pm on pm.id = pp.method_id where pp.pos_sale_id = ps.id) as method, ps.amount, u.full_name as sold_by
                from pos_sale ps join sale_order o on o.id = ps.sale_id join customer c on c.id = o.customer_id join app_user u on u.id = ps.user_id
                     left join invoice i on i.id = ps.invoice_id
                where cast(ps.sold_at at time zone 'Europe/Istanbul' as date) = :d and (:all or ps.branch_id in (:branches)) order by ps.id desc limit 1000
                """).param("d", d).param("all", all).param("branches", all ? List.of(-1L) : BranchScope.ids()).query(Row.class).list();
        List<Row> live = rows.stream().filter(r -> !r.saleStatus().equals("CANCELLED")).toList();
        List<Total> totals = jdbc.sql("""
                select m.name as method, count(distinct ps.id) as count, coalesce(sum(pp.amount), 0) as amount
                from pos_payment pp join pos_sale ps on ps.id = pp.pos_sale_id join sale_order o on o.id = ps.sale_id join definition m on m.id = pp.method_id
                where cast(ps.sold_at at time zone 'Europe/Istanbul' as date) = :d and o.status <> 'CANCELLED' and (:all or ps.branch_id in (:branches)) group by m.name, m.sort order by m.sort, m.name
                """).param("d", d).param("all", all).param("branches", all ? List.of(-1L) : BranchScope.ids()).query(Total.class).list();
        List<Session> sessions = jdbc.sql(SESSION + " where cast(s.opened_at at time zone 'Europe/Istanbul' as date) = :d and (:all or s.branch_id in (:branches)) order by s.id")
                .param("d", d).param("all", all).param("branches", all ? List.of(-1L) : BranchScope.ids()).query(Session.class).list();
        return new Day(d, rows, totals, live.stream().map(Row::amount).reduce(BigDecimal.ZERO, BigDecimal::add), live.size(), sessions);
    }

    /** Nakit: kasaya bağlı ödeme yöntemiyle alınan tutar. İptal edilen satış sayılmaz. */
    private static final String CASH = """
            (select coalesce(sum(pp.amount), 0) from pos_payment pp join pos_sale ps on ps.id = pp.pos_sale_id join sale_order o on o.id = ps.sale_id
             join definition m on m.id = pp.method_id join money_account a on a.id = m.account_id
             where ps.session_id = s.id and o.status <> 'CANCELLED' and a.kind = 'CASH')""";
    private static final String SESSION = "select s.id, s.opened_at, u.full_name as opened_by, s.opening_cash, " + CASH + " as cash_sales, coalesce(s.expected_cash, s.opening_cash + " + CASH + ") as expected_cash,"
            + " s.closed_at, s.counted_cash, s.counted_cash - s.expected_cash as difference, s.note, (select count(*) from pos_sale ps where ps.session_id = s.id) as sales"
            + " from pos_session s join app_user u on u.id = s.user_id";

    /** Kullanıcının açık kasası; yoksa boş döner. Kasa açmak zorunlu değildir: açılmadan da satış yapılır, yalnızca sayım tutulmaz. */
    @GetMapping("/session")
    @Transactional(readOnly = true)
    public java.util.Optional<Session> session() {
        return jdbc.sql(SESSION + " where s.user_id = :u and s.closed_at is null").param("u", currentUser.get().getId()).query(Session.class).optional();
    }

    @PostMapping("/session/open")
    Session open(@Valid @RequestBody OpenInput in) {
        if (session().isPresent()) throw ApiException.rule("Açık bir kasanız var. Önce onu sayıp kapatın");
        jdbc.sql("insert into pos_session (user_id, branch_id, opening_cash) values (:u, :b, :o)").param("u", currentUser.get().getId()).param("b", BranchScope.active(), Types.BIGINT).param("o", in.openingCash()).update();
        return session().orElseThrow();
    }

    /** Kasayı sayıp kapatır. Fark yalnızca kaydedilir: kasa hesabına kendiliğinden hareket yazılmaz, eksik ya da fazla Finans'tan elle işlenir. */
    @PostMapping("/session/close")
    Session close(@Valid @RequestBody CloseInput in) {
        Session open = session().orElseThrow(() -> ApiException.rule("Açık kasanız yok"));
        jdbc.sql("update pos_session set closed_at = now(), expected_cash = :e, counted_cash = :c, note = :n where id = :id").param("e", open.expectedCash()).param("c", in.countedCash())
                .param("n", in.note() == null || in.note().isBlank() ? null : in.note().trim(), Types.VARCHAR).param("id", open.id()).update();
        return jdbc.sql(SESSION + " where s.id = :id").param("id", open.id()).query(Session.class).single();
    }
}
