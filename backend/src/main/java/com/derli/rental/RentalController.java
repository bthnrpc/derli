package com.derli.rental;

import com.derli.collab.Activity;
import com.derli.collab.RecordAccess;
import com.derli.collab.SimpleRecords;
import com.derli.common.ApiException;
import com.derli.common.DocumentNumbers;
import com.derli.common.Paging;
import com.derli.stock.StockMove;
import com.derli.stock.StockService;
import com.derli.subscription.SubscriptionController;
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
 * Kiralama (Odoo'daki kiralamanın sade hali): stoktaki ürün müşteriye kiraya verilir. Ürün bizimdir: satılabilir stoktan çıkar (kira hareketi),
 * geri alınınca aynı maliyetle stoğa döner. Kirası abonelikle faturalanır: kiralama açılınca dönemi ve bedeliyle bir abonelik doğar,
 * ürün dönünce abonelik biter. Depozito bilgidir; tahsilatı müşterinin carisinden normal tahsilatla girilir.
 * Program öncesi kiraya verilmiş ürün "stoktan düş" kapatılarak girilir (stok değişmez).
 */
@RestController
@RequestMapping("/api/rentals")
@RequiredArgsConstructor
@Transactional
public class RentalController {
    private static final String FROM = " from rental r join customer c on c.id = r.customer_id join product p on p.id = r.product_id left join subscription s on s.id = r.subscription_id";
    private static final String LATE = "r.status = 'OUT' and r.due_day is not null and r.due_day < current_date";
    private static final String COLS = """
            select r.id, r.no, r.customer_id, c.title as customer_title, r.product_id, p.name as product_name, r.qty, p.unit, r.serial_no, r.start_day, r.due_day, r.returned_on, r.period_months, r.price, r.vat_rate,
                   r.deposit, r.status, (r.status = 'OUT' and r.due_day is not null and r.due_day < current_date) as late, r.subscription_id, s.no as subscription_no, s.next_day as next_bill
            """;
    private static final Map<String, String> SORT = Map.of("no", "r.id", "customer", "tr_norm(c.title)", "product", "tr_norm(p.name)", "start", "r.start_day", "due", "r.due_day", "price", "r.price");

    private final JdbcClient jdbc;
    private final DocumentNumbers numbers;
    private final StockService stock;
    private final SubscriptionController subscriptions;
    private final Activity activity;

    public record Input(@NotNull Long customerId, @NotNull Long productId, @NotNull @Positive @Digits(integer = 9, fraction = 3) BigDecimal qty, @Size(max = 120) String serialNo, @NotNull @PastOrPresent LocalDate startDay,
                        LocalDate dueDay, @NotNull @Min(1) @Max(60) Integer periodMonths, @NotNull @PositiveOrZero @Digits(integer = 11, fraction = 4) BigDecimal price, @NotNull @Min(0) @Max(100) Integer vatRate,
                        @PositiveOrZero @Digits(integer = 12, fraction = 2) BigDecimal deposit, Boolean moveStock, @Size(max = 2000) String note) {}
    public record Edit(LocalDate dueDay, @Size(max = 120) String serialNo, @PositiveOrZero @Digits(integer = 12, fraction = 2) BigDecimal deposit, @Size(max = 2000) String note) {}
    public record Return(@NotNull @PastOrPresent LocalDate date, @Size(max = 300) String note) {}
    /** price: bir dönemin kira bedeli (KDV hariç). late: dönüş tarihi geçti, ürün hâlâ müşteride. */
    public record Row(Long id, String no, Long customerId, String customerTitle, Long productId, String productName, BigDecimal qty, String unit, String serialNo, LocalDate startDay, LocalDate dueDay, LocalDate returnedOn,
                      int periodMonths, BigDecimal price, int vatRate, BigDecimal deposit, String status, boolean late, Long subscriptionId, String subscriptionNo, LocalDate nextBill) {}
    public record Detail(Row rental, boolean movedStock, String returnNote, String note) {}

    /** f: disarida (varsayılan), geciken, donen, hepsi. */
    @GetMapping("/page")
    @Transactional(readOnly = true)
    Paging.Page<Row> page(@RequestParam Map<String, String> p, @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        Paging.Where base = new Paging.Where();
        if (has(p, "q")) base.and(Paging.search("r.search", "c.search", "p.search"), "q", p.get("q").trim());
        if (has(p, "customerId")) base.and("r.customer_id = :customer", "customer", Long.parseLong(p.get("customerId")));
        if (has(p, "productId")) base.and("r.product_id = :product", "product", Long.parseLong(p.get("productId")));
        Paging.Where full = base.copy();
        switch (p.getOrDefault("f", "disarida")) {
            case "disarida" -> full.and("r.status = 'OUT'");
            case "geciken" -> full.and(LATE);
            case "donen" -> full.and("r.status = 'RETURNED'");
            default -> { }
        }
        List<Row> rows = full.bind(jdbc.sql(COLS + FROM + full.sql() + " order by " + Paging.order(SORT, p.get("sort"), "true".equals(p.get("desc")), "r.status, r.due_day nulls last, r.id desc") + " limit :limit offset :offset"))
                .param("limit", Paging.size(size)).param("offset", Paging.offset(page, size)).query(Row.class).list();
        long total = full.bind(jdbc.sql("select count(*)" + FROM + full.sql())).query(Long.class).single();
        Map<String, Object> facets = new LinkedHashMap<>();
        if (!Paging.first(page)) return new Paging.Page<>(rows, total, facets);
        facets.put("counts", base.bind(jdbc.sql("select count(*) filter (where r.status = 'OUT'), count(*) filter (where " + LATE + "), count(*) filter (where r.status = 'RETURNED')" + FROM + base.sql()))
                .query((rs, n) -> Map.of("disarida", rs.getLong(1), "geciken", rs.getLong(2), "donen", rs.getLong(3))).single());
        // Kiradaki ürünlerin değeri (çıktığı maliyetle) ve aylık kira geliri
        Paging.Where out = base.copy().and("r.status = 'OUT'");
        facets.put("sums", out.bind(jdbc.sql("select coalesce(sum(r.qty * r.unit_cost), 0), coalesce(round(sum(r.price / r.period_months), 2), 0)" + FROM + out.sql()))
                .query((rs, n) -> Map.of("value", rs.getBigDecimal(1).setScale(2, java.math.RoundingMode.HALF_UP), "monthly", rs.getBigDecimal(2))).single());
        return new Paging.Page<>(rows, total, facets);
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public Detail get(@PathVariable Long id) {
        Row r = jdbc.sql(COLS + FROM + " where r.id = :id").param("id", id).query(Row.class).optional().orElseThrow(() -> ApiException.notFound("Kiralama"));
        return jdbc.sql("select moved_stock, return_note, note from rental where id = :id").param("id", id).query((rs, n) -> new Detail(r, rs.getBoolean(1), rs.getString(2), rs.getString(3))).single();
    }

    @PostMapping
    Detail create(@Valid @RequestBody Input in) {
        String product = jdbc.sql("select name from product where id = :p").param("p", in.productId()).query(String.class).optional().orElseThrow(() -> ApiException.notFound("Ürün"));
        if (in.dueDay() != null && in.dueDay().isBefore(in.startDay())) throw ApiException.rule("Dönüş tarihi başlangıçtan önce olamaz");
        String no = numbers.next("KRL");
        boolean move = !Boolean.FALSE.equals(in.moveStock());
        // Stoğu tutulmayan üründe ya da stok takibi kapalıyken hareket yazılmaz; maliyet yine de bilgi olarak saklanır
        BigDecimal cost = move ? stock.issue(in.productId(), in.qty(), StockMove.Type.RENTAL, "Kiraya verildi: " + no)
                : jdbc.sql("select avg_cost from product where id = :p").param("p", in.productId()).query(BigDecimal.class).single();
        String text = "Kira: " + product + (blank(in.serialNo()) == null ? "" : " (" + in.serialNo().trim() + ")");
        long sub = subscriptions.open("RENTAL", new SubscriptionController.Input(in.customerId(), null, no + " " + product, in.periodMonths(), in.startDay(), in.startDay(), null, null,
                List.of(new SubscriptionController.LineInput(null, text.length() > 300 ? text.substring(0, 300) : text, in.qty(), in.price().divide(in.qty(), 4, java.math.RoundingMode.HALF_UP), in.vatRate()))));
        Long id = jdbc.sql("""
                insert into rental (no, customer_id, product_id, qty, serial_no, start_day, due_day, period_months, price, vat_rate, deposit, unit_cost, moved_stock, subscription_id, note)
                values (:no, :c, :p, :q, :serial, :start, :due, :period, :price, :vat, :deposit, :cost, :moved, :sub, :note) returning id
                """).param("no", no).param("c", in.customerId()).param("p", in.productId()).param("q", in.qty()).param("serial", blank(in.serialNo()), Types.VARCHAR).param("start", in.startDay()).param("due", in.dueDay(), Types.DATE)
                .param("period", in.periodMonths()).param("price", in.price()).param("vat", in.vatRate()).param("deposit", in.deposit(), Types.NUMERIC).param("cost", cost).param("moved", move).param("sub", sub)
                .param("note", blank(in.note()), Types.VARCHAR).query(Long.class).single();
        activity.flow("RENTAL", id, "Kiraya verildi" + (move ? "" : " (stok değişmedi)"));
        return get(id);
    }

    @PutMapping("/{id}")
    Detail update(@PathVariable Long id, @Valid @RequestBody Edit in) {
        Detail d = get(id);
        if (in.dueDay() != null && in.dueDay().isBefore(d.rental().startDay())) throw ApiException.rule("Dönüş tarihi başlangıçtan önce olamaz");
        jdbc.sql("update rental set due_day = :due, serial_no = :serial, deposit = :deposit, note = :note where id = :id").param("due", in.dueDay(), Types.DATE).param("serial", blank(in.serialNo()), Types.VARCHAR)
                .param("deposit", in.deposit(), Types.NUMERIC).param("note", blank(in.note()), Types.VARCHAR).param("id", id).update();
        if (!java.util.Objects.equals(in.dueDay(), d.rental().dueDay())) activity.flow("RENTAL", id, in.dueDay() == null ? "Dönüş tarihi kaldırıldı" : "Dönüş tarihi değişti: " + in.dueDay());
        return get(id);
    }

    /** Ürün geri alınır: stoktan düşmüşse çıktığı maliyetle stoğa döner, kira aboneliği biter. Faturalanmış dönemler satışlarda durur. */
    @PostMapping("/{id}/return")
    Detail giveBack(@PathVariable Long id, @Valid @RequestBody Return in) {
        Detail d = get(id);
        Row r = d.rental();
        if (!r.status().equals("OUT")) throw ApiException.rule("Bu ürün zaten geri alınmış");
        if (in.date().isBefore(r.startDay())) throw ApiException.rule("Dönüş tarihi başlangıçtan önce olamaz");
        if (d.movedStock()) stock.giveBack(r.productId(), r.qty(), jdbc.sql("select unit_cost from rental where id = :id").param("id", id).query(BigDecimal.class).single(), "Kiradan döndü: " + r.no());
        jdbc.sql("update rental set status = 'RETURNED', returned_on = :d, return_note = :n where id = :id").param("d", in.date()).param("n", blank(in.note()), Types.VARCHAR).param("id", id).update();
        if (r.subscriptionId() != null) subscriptions.finish(r.subscriptionId(), "Kiralanan ürün geri alındı");
        activity.flow("RENTAL", id, "Geri alındı" + (d.movedStock() ? ", stoğa döndü" : ""));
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
        RecordAccess rentalRecord(JdbcClient jdbc) {
            return SimpleRecords.of(jdbc, "RENTAL", "rental", "no", "/kiralamalar/");
        }
    }
}
