package com.derli.subscription;

import com.derli.collab.Activity;
import com.derli.collab.RecordAccess;
import com.derli.collab.SimpleRecords;
import com.derli.common.ApiException;
import com.derli.common.DocumentNumbers;
import com.derli.common.Paging;
import com.derli.sale.SaleService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * Abonelik (Odoo'daki aboneliğin sade hali): müşteriye düzenli aralıkla kesilen iş (aylık bakım, yazılım kullanım bedeli, kira).
 * Abonelik para tutmaz: her dönem bir SATIŞ üretir (istenirse fatura taslağıyla), borç, KDV, tahsilat ve iptal Satış uygulamasında yürür.
 * Sıradaki dönem next_day'den başlar ve dönem ayı kadar sürer; faturalanınca next_day ilerler. Bitiş tarihi geçince abonelik kendiliğinden biter.
 * Dönemin satışı iptal edilirse o dönem "yeniden faturala" ile yeni satışa bağlanır. Kiralama uygulaması kirayı bu yapıyla faturalar (kind = RENTAL).
 */
@RestController
@RequestMapping("/api/subscriptions")
@RequiredArgsConstructor
@Transactional
public class SubscriptionController {
    private static final String NET = "(select coalesce(sum(round(x.qty * x.unit_price, 2)), 0) from subscription_line x where x.subscription_id = s.id)";
    private static final String FROM = " from subscription s join customer c on c.id = s.customer_id";
    private static final String COLS = "select s.id, s.no, s.kind, s.customer_id, c.title as customer_title, s.title, s.period_months, s.start_day, s.next_day, s.end_day, s.status, " + NET + " as net,"
            + " (s.status = 'ACTIVE' and s.next_day <= current_date) as due";
    private static final Map<String, String> SORT = Map.of("no", "s.id", "customer", "tr_norm(c.title)", "title", "tr_norm(s.title)", "next", "s.next_day", "net", NET, "status", "s.status");

    private final JdbcClient jdbc;
    private final DocumentNumbers numbers;
    private final SaleService sales;
    private final Activity activity;
    private final com.derli.security.CurrentUser currentUser;
    /** Gece işinde her abonelik kendi işleminde faturalansın diye (birinin hatası diğerini geri almasın). */
    @org.springframework.context.annotation.Lazy @org.springframework.beans.factory.annotation.Autowired private SubscriptionController self;

    public record LineInput(Long productId, @Size(max = 300) String description, @NotNull @Positive @Digits(integer = 9, fraction = 3) BigDecimal qty, @NotNull @PositiveOrZero @Digits(integer = 11, fraction = 4) BigDecimal unitPrice,
                            @NotNull @Min(0) @Max(100) Integer vatRate) {}
    public record Input(@NotNull Long customerId, Long siteId, @NotBlank @Size(max = 200) String title, @NotNull @Min(1) @Max(60) Integer periodMonths, @NotNull LocalDate startDay, LocalDate nextDay, LocalDate endDay,
                        @Size(max = 4000) String note, @NotEmpty @Size(max = 100) List<@Valid LineInput> lines) {}
    /** net: bir dönemin KDV hariç tutarı. due: faturalanma günü gelmiş. */
    public record Row(Long id, String no, String kind, Long customerId, String customerTitle, String title, int periodMonths, LocalDate startDay, LocalDate nextDay, LocalDate endDay, String status, BigDecimal net, boolean due) {}
    public record Line(Long id, Long productId, String description, BigDecimal qty, String unit, BigDecimal unitPrice, int vatRate) {}
    /** Dönemin satışı iptal edildiyse redo true olur: dönem yeniden faturalanabilir. */
    public record Period(Long id, LocalDate fromDay, LocalDate toDay, Long saleId, String saleNo, String saleStatus, BigDecimal total, Long invoiceId, String invoiceNo, boolean redo) {}
    public record Detail(Row subscription, Long siteId, String siteName, String endReason, String note, List<Line> lines, List<Period> periods) {}
    public record Bill(Boolean invoice) {}
    public record End(@Size(max = 300) String reason) {}
    public record Billed(int count) {}

    /** f: aktif (varsayılan), vadesi (faturalanma günü gelenler), duran, biten, hepsi. kind: PLAIN (varsayılan) ya da RENTAL. */
    @GetMapping("/page")
    @Transactional(readOnly = true)
    Paging.Page<Row> page(@RequestParam Map<String, String> p, @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        Paging.Where base = new Paging.Where().and("s.kind = :kind", "kind", p.getOrDefault("kind", "PLAIN"));
        if (has(p, "q")) base.and(Paging.search("s.search", "c.search"), "q", p.get("q").trim());
        if (has(p, "customerId")) base.and("s.customer_id = :customer", "customer", Long.parseLong(p.get("customerId")));
        Paging.Where full = base.copy();
        switch (p.getOrDefault("f", "aktif")) {
            case "aktif" -> full.and("s.status = 'ACTIVE'");
            case "vadesi" -> full.and("s.status = 'ACTIVE' and s.next_day <= current_date");
            case "duran" -> full.and("s.status = 'PAUSED'");
            case "biten" -> full.and("s.status = 'ENDED'");
            default -> { }
        }
        List<Row> rows = full.bind(jdbc.sql(COLS + FROM + full.sql() + " order by " + Paging.order(SORT, p.get("sort"), "true".equals(p.get("desc")), "s.next_day, s.id") + " limit :limit offset :offset"))
                .param("limit", Paging.size(size)).param("offset", Paging.offset(page, size)).query(Row.class).list();
        long total = full.bind(jdbc.sql("select count(*)" + FROM + full.sql())).query(Long.class).single();
        Map<String, Object> facets = new LinkedHashMap<>();
        if (!Paging.first(page)) return new Paging.Page<>(rows, total, facets);
        facets.put("counts", base.bind(jdbc.sql("select count(*) filter (where s.status = 'ACTIVE'), count(*) filter (where s.status = 'ACTIVE' and s.next_day <= current_date), count(*) filter (where s.status = 'PAUSED'),"
                + " count(*) filter (where s.status = 'ENDED')" + FROM + base.sql())).query((rs, n) -> Map.of("aktif", rs.getLong(1), "vadesi", rs.getLong(2), "duran", rs.getLong(3), "biten", rs.getLong(4))).single());
        // Aylık düzenli gelir: aktif aboneliklerin dönem tutarının aya bölünmüşü (KDV hariç)
        Paging.Where active = base.copy().and("s.status = 'ACTIVE'");
        facets.put("sums", Map.of("monthly", active.bind(jdbc.sql("select coalesce(round(sum(" + NET + " / s.period_months), 2), 0)" + FROM + active.sql())).query(BigDecimal.class).single()));
        return new Paging.Page<>(rows, total, facets);
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public Detail get(@PathVariable Long id) {
        Row r = jdbc.sql(COLS + FROM + " where s.id = :id").param("id", id).query(Row.class).optional().orElseThrow(() -> ApiException.notFound("Abonelik"));
        Object[] x = jdbc.sql("select s.site_id, cs.name, s.end_reason, s.note from subscription s left join customer_site cs on cs.id = s.site_id where s.id = :id").param("id", id)
                .query((rs, n) -> new Object[] {rs.getObject(1), rs.getString(2), rs.getString(3), rs.getString(4)}).single();
        return new Detail(r, x[0] == null ? null : ((Number) x[0]).longValue(), (String) x[1], (String) x[2], (String) x[3],
                jdbc.sql("select id, product_id, description, qty, unit, unit_price, vat_rate from subscription_line where subscription_id = :id order by id").param("id", id).query(Line.class).list(),
                jdbc.sql("""
                        select p.id, p.from_day, p.to_day, o.id as sale_id, o.no as sale_no, o.status as sale_status, case when o.status = 'DONE' then o.net else o.total end as total, i.id as invoice_id, i.no as invoice_no,
                               (o.status = 'CANCELLED' and p.id = (select max(p2.id) from subscription_period p2 where p2.subscription_id = p.subscription_id and p2.from_day = p.from_day)) as redo
                        from subscription_period p join sale_order o on o.id = p.sale_id left join invoice i on i.id = o.invoice_id where p.subscription_id = :id order by p.from_day desc, p.id desc
                        """).param("id", id).query(Period.class).list());
    }

    @PostMapping
    Detail create(@Valid @RequestBody Input in) {
        return get(open("PLAIN", in));
    }

    /** Abonelik açar ve kimliğini döner. Kiralama uygulaması kirayı faturalamak için kind = RENTAL ile çağırır. */
    public long open(String kind, Input in) {
        check(in);
        Long id = jdbc.sql("""
                insert into subscription (no, kind, customer_id, site_id, title, period_months, start_day, next_day, end_day, note)
                values (:no, :kind, :c, :site, :title, :period, :start, :next, :end, :note) returning id
                """).param("no", numbers.next("ABN")).param("kind", kind).param("c", in.customerId()).param("site", in.siteId(), Types.BIGINT).param("title", in.title().trim()).param("period", in.periodMonths())
                .param("start", in.startDay()).param("next", in.nextDay() != null ? in.nextDay() : in.startDay()).param("end", in.endDay(), Types.DATE).param("note", blank(in.note()), Types.VARCHAR).query(Long.class).single();
        lines(id, in.lines());
        activity.flow("SUB", id, "Abonelik başladı");
        return id;
    }

    @PutMapping("/{id}")
    Detail update(@PathVariable Long id, @Valid @RequestBody Input in) {
        Detail d = get(id);
        check(in);
        if (!d.subscription().customerId().equals(in.customerId()) && !d.periods().isEmpty()) throw ApiException.rule("Faturalanmış aboneliğin müşterisi değişmez");
        jdbc.sql("update subscription set customer_id = :c, site_id = :site, title = :title, period_months = :period, start_day = :start, next_day = :next, end_day = :end, note = :note where id = :id")
                .param("c", in.customerId()).param("site", in.siteId(), Types.BIGINT).param("title", in.title().trim()).param("period", in.periodMonths()).param("start", in.startDay())
                .param("next", in.nextDay() != null ? in.nextDay() : d.subscription().nextDay()).param("end", in.endDay(), Types.DATE).param("note", blank(in.note()), Types.VARCHAR).param("id", id).update();
        jdbc.sql("delete from subscription_line where subscription_id = :id").param("id", id).update();
        lines(id, in.lines());
        activity.log("SUB", id, "Abonelik güncellendi; değişiklik sonraki dönemden geçerlidir");
        return get(id);
    }

    private void check(Input in) {
        if (jdbc.sql("select count(*) from customer where id = :c").param("c", in.customerId()).query(Long.class).single() == 0) throw ApiException.notFound("Müşteri");
        if (in.siteId() != null && jdbc.sql("select count(*) from customer_site where id = :s and customer_id = :c").param("s", in.siteId()).param("c", in.customerId()).query(Long.class).single() == 0)
            throw ApiException.rule("Şube bu müşteriye ait değil");
        if (in.endDay() != null && in.endDay().isBefore(in.startDay())) throw ApiException.rule("Bitiş tarihi başlangıçtan önce olamaz");
    }

    private void lines(Long id, List<LineInput> lines) {
        for (LineInput l : lines) {
            Object[] p = l.productId() == null ? null : jdbc.sql("select name, unit from product where id = :p").param("p", l.productId()).query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2)}).optional()
                    .orElseThrow(() -> ApiException.notFound("Ürün"));
            String text = blank(l.description()) != null ? l.description().trim() : p == null ? null : (String) p[0];
            if (text == null) throw ApiException.rule("Ürünü olmayan kalemde açıklama gerekli");
            jdbc.sql("insert into subscription_line (subscription_id, product_id, description, qty, unit, unit_price, vat_rate) values (:s, :p, :d, :q, :u, :pr, :v)").param("s", id).param("p", l.productId(), Types.BIGINT)
                    .param("d", text).param("q", l.qty()).param("u", p == null ? "Adet" : (String) p[1]).param("pr", l.unitPrice()).param("v", l.vatRate()).update();
        }
    }

    /**
     * Sıradaki dönemi faturalar: dönemin satışını açar (stok düşmez; abonelik hizmettir), invoice true ise fatura taslağını da oluşturur.
     * Taslak fatura sayfasında kesilir; fatura istenmiyorsa satış "Cari satış olarak tamamla" ile kapatılır.
     */
    @PostMapping("/{id}/bill")
    public Detail bill(@PathVariable Long id, @RequestBody(required = false) Bill in) {
        Detail d = get(id);
        Row s = d.subscription();
        if (!s.status().equals("ACTIVE")) throw ApiException.rule("Yalnızca aktif abonelik faturalanır");
        charge(d, s.nextDay(), in == null || !Boolean.FALSE.equals(in.invoice()));
        LocalDate next = s.nextDay().plusMonths(s.periodMonths());
        boolean over = s.endDay() != null && next.isAfter(s.endDay());
        jdbc.sql("update subscription set next_day = :n, status = :st, end_reason = :r where id = :id").param("n", next).param("st", over ? "ENDED" : "ACTIVE").param("r", over ? "Süresi doldu" : null, Types.VARCHAR).param("id", id).update();
        if (over) activity.flow("SUB", id, "Süresi doldu, abonelik bitti");
        return get(id);
    }

    /** Satışı iptal edilmiş dönemi yeniden faturalar; sıradaki dönem değişmez. */
    @PostMapping("/periods/{periodId}/rebill")
    Detail rebill(@PathVariable Long periodId, @RequestBody(required = false) Bill in) {
        Long id = jdbc.sql("select subscription_id from subscription_period where id = :p").param("p", periodId).query(Long.class).optional().orElseThrow(() -> ApiException.notFound("Dönem"));
        Detail d = get(id);
        Period p = d.periods().stream().filter(x -> x.id().equals(periodId)).findFirst().orElseThrow();
        if (!p.redo()) throw ApiException.rule("Yalnızca satışı iptal edilmiş dönem yeniden faturalanır");
        charge(d, p.fromDay(), in == null || !Boolean.FALSE.equals(in.invoice()));
        return get(id);
    }

    private void charge(Detail d, LocalDate from, boolean invoice) {
        Row s = d.subscription();
        LocalDate to = from.plusMonths(s.periodMonths()).minusDays(1);
        String span = "%02d.%02d.%d - %02d.%02d.%d".formatted(from.getDayOfMonth(), from.getMonthValue(), from.getYear(), to.getDayOfMonth(), to.getMonthValue(), to.getYear());
        long saleId = sales.create(s.customerId(), LocalDate.now(), null, s.no() + " " + s.title() + ", dönem " + span, false, false, false,
                d.lines().stream().map(l -> new SaleService.LineInput(l.productId(), l.description(), l.qty(), l.unitPrice(), l.vatRate())).toList()).sale().id();
        sales.setSite(saleId, d.siteId());
        if (invoice) sales.invoice(saleId);
        jdbc.sql("insert into subscription_period (subscription_id, from_day, to_day, sale_id) values (:s, :f, :t, :o)").param("s", s.id()).param("f", from).param("t", to).param("o", saleId).update();
        activity.flow("SUB", s.id(), "Dönem faturalandı: " + span);
    }

    /** auto: vadesi gelen abonelikler her gece kendiliğinden faturalanır (satış ve fatura taslağı; taslağı yine kullanıcı keser). */
    public record Settings(boolean auto) {}

    @GetMapping("/settings")
    @Transactional(readOnly = true)
    public Settings settings() {
        return new Settings(jdbc.sql("select subscription_auto from app_settings").query(Boolean.class).single());
    }

    @PutMapping("/settings")
    Settings saveSettings(@RequestBody Settings in) {
        if (currentUser.get().getRole() != com.derli.security.AppUser.Role.ADMIN) throw ApiException.forbidden();
        jdbc.sql("update app_settings set subscription_auto = :a").param("a", in.auto()).update();
        return settings();
    }

    /** Gece işi: vadesi gelen her aboneliğin (kiralamalar dahil) bir dönemini faturalar. Biri hata verirse diğerleri sürer. Döner: kaç abonelik faturalandı. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public int billAllDue() {
        int done = 0;
        for (Long id : jdbc.sql("select id from subscription where status = 'ACTIVE' and next_day <= current_date order by next_day, id limit 2000").query(Long.class).list()) {
            try {
                self.bill(id, null);
                activity.flow("SUB", id, "Vadesi geldiği için kendiliğinden faturalandı");
                done++;
            } catch (RuntimeException e) {
                activity.flow("SUB", id, "Kendiliğinden faturalanamadı: " + e.getMessage());
            }
        }
        return done;
    }

    /** Faturalanma günü gelmiş bütün aktif abonelikleri faturalar (her birinin bir dönemini). kind verilirse yalnızca o tür. */
    @PostMapping("/bill-due")
    Billed billDue(@RequestParam(defaultValue = "PLAIN") String kind, @RequestBody(required = false) Bill in) {
        List<Long> due = jdbc.sql("select id from subscription where status = 'ACTIVE' and next_day <= current_date and kind = :k order by next_day, id limit 500").param("k", kind).query(Long.class).list();
        due.forEach(id -> bill(id, in));
        return new Billed(due.size());
    }

    @PostMapping("/{id}/pause")
    Detail pause(@PathVariable Long id) {
        return status(id, "ACTIVE", "PAUSED", "Durduruldu", null);
    }

    @PostMapping("/{id}/resume")
    Detail resume(@PathVariable Long id) {
        return status(id, "PAUSED", "ACTIVE", "Yeniden başladı", null);
    }

    @PostMapping("/{id}/end")
    Detail end(@PathVariable Long id, @Valid @RequestBody(required = false) End in) {
        if (get(id).subscription().kind().equals("RENTAL")) throw ApiException.rule("Kiralamanın aboneliği, ürün geri alınınca kendiliğinden biter");
        finish(id, in == null ? null : in.reason());
        return get(id);
    }

    /** Aboneliği bitirir; bitmişse dokunmaz. Kiralama, ürün dönünce bunu çağırır. */
    public void finish(Long id, String reason) {
        if (get(id).subscription().status().equals("ENDED")) return;
        jdbc.sql("update subscription set status = 'ENDED', end_reason = :r where id = :id").param("r", blank(reason), Types.VARCHAR).param("id", id).update();
        activity.flow("SUB", id, "Abonelik bitti" + (blank(reason) == null ? "" : ": " + reason.trim()));
    }

    private Detail status(Long id, String from, String to, String message, String reason) {
        if (!get(id).subscription().status().equals(from)) throw ApiException.rule("Abonelik bu işleme uygun durumda değil");
        jdbc.sql("update subscription set status = :st where id = :id").param("st", to).param("id", id).update();
        activity.flow("SUB", id, message);
        return get(id);
    }

    private static boolean has(Map<String, String> p, String key) {
        return p.get(key) != null && !p.get(key).isBlank();
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    @Configuration
    static class Records {
        @Bean
        RecordAccess subscriptionRecord(JdbcClient jdbc) {
            return SimpleRecords.of(jdbc, "SUB", "subscription", "no || ' ' || title", "/abonelikler/");
        }
    }
}
