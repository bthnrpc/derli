package com.derli.production;

import com.derli.collab.Activity;
import com.derli.collab.RecordAccess;
import com.derli.collab.SimpleRecords;
import com.derli.common.ApiException;
import com.derli.common.BranchScope;
import com.derli.common.DocumentNumbers;
import com.derli.common.Paging;
import com.derli.security.Access;
import com.derli.security.CurrentUser;
import com.derli.stock.StockMove;
import com.derli.stock.StockService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Types;
import java.time.LocalDate;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * Üretim (Odoo'daki mrp'nin sade hali): reçete bir ürünün hangi malzemelerden, ne kadarla yapıldığını söyler; üretim emri o reçeteden belli bir adet üretir.
 * Emir stok ve maliyet tutmaz: tamamlanınca malzemeler StockService ile stoktan çıkar (çıktıkları ortalama maliyetle), bitmiş ürün
 * (malzeme maliyeti + birim ek maliyet) ile stoğa girer. Geri alınırsa bitmiş ürün çıkar, malzemeler çıktıkları maliyetle döner.
 * İş istasyonu, rota, süre ve fire takibi yoktur; yarı mamul ayrı reçete ve ayrı emirle üretilir.
 */
@RestController
@RequestMapping("/api/production")
@RequiredArgsConstructor
@Transactional
public class ProductionController {
    private static final String FROM = " from production_order o join product p on p.id = o.product_id join bom b on b.id = o.bom_id";
    private static final String COLS = "select o.id, o.no, o.bom_id, b.name as bom_name, o.product_id, p.name as product_name, p.unit, o.qty, o.done_qty, o.status, o.planned_on, o.done_on, o.unit_cost, o.note, o.created_by, o.branch_id";
    private static final Map<String, String> SORT = Map.of("no", "o.id", "product", "tr_norm(p.name)", "qty", "o.qty", "planned", "o.planned_on", "status", "o.status");

    private final JdbcClient jdbc;
    private final DocumentNumbers numbers;
    private final CurrentUser currentUser;
    private final Activity activity;
    private final StockService stock;
    private final Access access;

    public record BomLine(Long productId, String name, String unit, BigDecimal qty, BigDecimal stockQty, BigDecimal avgCost, boolean tracked) {}
    public record Bom(Long id, Long productId, String productName, String unit, String name, BigDecimal outputQty, BigDecimal extraCost, String note, boolean active, BigDecimal unitCost, long orders, List<BomLine> lines) {}
    public record BomLineInput(@NotNull Long productId, @NotNull @Positive @Digits(integer = 10, fraction = 4) BigDecimal qty) {}
    public record BomInput(@NotNull Long productId, @Size(max = 160) String name, @NotNull @Positive @Digits(integer = 11, fraction = 3) BigDecimal outputQty, @PositiveOrZero @Digits(integer = 10, fraction = 4) BigDecimal extraCost,
                           @Size(max = 500) String note, Boolean active, @NotEmpty @Size(max = 200) List<@Valid BomLineInput> lines) {}
    public record Row(Long id, String no, Long bomId, String bomName, Long productId, String productName, String unit, BigDecimal qty, BigDecimal doneQty, String status, LocalDate plannedOn, LocalDate doneOn, BigDecimal unitCost,
                      String note, String createdBy, Long branchId) {}
    /** need: bu emir için gereken; available: stoktaki; kısa kalıyorsa missing > 0. Tamamlanmış emirde used ve cost gerçekte kullanılandır. */
    public record Need(Long productId, String name, String unit, BigDecimal need, BigDecimal available, BigDecimal missing, boolean tracked, BigDecimal used, BigDecimal cost) {}
    public record Detail(Row order, List<Need> needs, BigDecimal estimate) {}
    public record Input(@NotNull Long bomId, @NotNull @Positive @Digits(integer = 11, fraction = 3) BigDecimal qty, LocalDate plannedOn, @Size(max = 500) String note) {}
    public record Done(@Positive @Digits(integer = 11, fraction = 3) BigDecimal qty) {}

    // ---- Reçeteler

    @GetMapping("/boms")
    @Transactional(readOnly = true)
    List<Bom> boms() {
        return jdbc.sql("select id from bom order by active desc, name").query(Long.class).list().stream().map(this::bom).toList();
    }

    @GetMapping("/boms/{id}")
    @Transactional(readOnly = true)
    public Bom bom(@PathVariable Long id) {
        List<BomLine> lines = jdbc.sql("select l.product_id, p.name, p.unit, l.qty, p.stock_qty, p.avg_cost, p.tracked from bom_line l join product p on p.id = l.product_id where l.bom_id = :id order by l.id").param("id", id).query(BomLine.class).list();
        boolean cost = access.has("stok.maliyet");
        return jdbc.sql("select b.id, b.product_id, p.name, p.unit, b.name, b.output_qty, b.extra_cost, b.note, b.active, (select count(*) from production_order o where o.bom_id = b.id) from bom b join product p on p.id = b.product_id where b.id = :id")
                .param("id", id).query((rs, n) -> {
                    BigDecimal out = rs.getBigDecimal(6), extra = rs.getBigDecimal(7);
                    BigDecimal material = lines.stream().map(l -> l.qty().multiply(l.avgCost())).reduce(BigDecimal.ZERO, BigDecimal::add);
                    return new Bom(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5), out, cost ? extra : null, rs.getString(8), rs.getBoolean(9),
                            cost ? material.divide(out, 4, RoundingMode.HALF_UP).add(extra) : null, rs.getLong(10), cost ? lines : lines.stream().map(l -> new BomLine(l.productId(), l.name(), l.unit(), l.qty(), l.stockQty(), null, l.tracked())).toList());
                }).optional().orElseThrow(() -> ApiException.notFound("Reçete"));
    }

    @PostMapping("/boms")
    Bom createBom(@Valid @RequestBody BomInput in) {
        check(in);
        Long id = jdbc.sql("insert into bom (product_id, name, output_qty, extra_cost, note, active) values (:p, :n, :o, :x, :note, :a) returning id").param("p", in.productId()).param("n", name(in)).param("o", in.outputQty())
                .param("x", in.extraCost() == null ? BigDecimal.ZERO : in.extraCost()).param("note", blank(in.note()), Types.VARCHAR).param("a", in.active() == null || in.active()).query(Long.class).single();
        lines(id, in);
        return bom(id);
    }

    /** Reçete değişince açık emirler yeni reçeteyi kullanır; tamamlanmış emirlerin kullandığı malzeme kendi kaydındadır, değişmez. */
    @PutMapping("/boms/{id}")
    Bom updateBom(@PathVariable Long id, @Valid @RequestBody BomInput in) {
        bom(id);
        check(in);
        jdbc.sql("update bom set product_id = :p, name = :n, output_qty = :o, extra_cost = :x, note = :note, active = :a where id = :id").param("p", in.productId()).param("n", name(in)).param("o", in.outputQty())
                .param("x", in.extraCost() == null ? BigDecimal.ZERO : in.extraCost()).param("note", blank(in.note()), Types.VARCHAR).param("a", in.active() == null || in.active()).param("id", id).update();
        jdbc.sql("delete from bom_line where bom_id = :id").param("id", id).update();
        lines(id, in);
        return bom(id);
    }

    @DeleteMapping("/boms/{id}")
    void deleteBom(@PathVariable Long id) {
        if (bom(id).orders() > 0) throw ApiException.rule("Bu reçeteyle üretim yapılmış, silinemez. Kullanımdan kaldırabilirsiniz");
        jdbc.sql("delete from bom where id = :id").param("id", id).update();
    }

    private String name(BomInput in) {
        return blank(in.name()) != null ? in.name().trim() : jdbc.sql("select name from product where id = :p").param("p", in.productId()).query(String.class).single();
    }

    private void check(BomInput in) {
        if (jdbc.sql("select count(*) from product where id = :p and tracked").param("p", in.productId()).query(Long.class).single() == 0) throw ApiException.rule("Üretilecek ürün, stoğu tutulan bir ürün olmalı");
        Set<Long> seen = new HashSet<>();
        for (BomLineInput l : in.lines()) {
            if (l.productId().equals(in.productId())) throw ApiException.rule("Ürün kendi reçetesinde malzeme olamaz");
            if (!seen.add(l.productId())) throw ApiException.rule("Aynı malzeme reçetede iki kez yazılmış");
            if (jdbc.sql("select count(*) from product where id = :p").param("p", l.productId()).query(Long.class).single() == 0) throw ApiException.notFound("Malzeme");
        }
    }

    private void lines(Long id, BomInput in) {
        for (BomLineInput l : in.lines()) jdbc.sql("insert into bom_line (bom_id, product_id, qty) values (:b, :p, :q)").param("b", id).param("p", l.productId()).param("q", l.qty()).update();
    }

    // ---- Üretim emirleri

    /** f: acik (taslak ve başlamış, varsayılan), tamam, iptal, hepsi. */
    @GetMapping("/page")
    @Transactional(readOnly = true)
    Paging.Page<Row> page(@RequestParam Map<String, String> p, @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        Paging.Where base = new Paging.Where();
        if (!BranchScope.all()) base.and("o.branch_id in (:branches)", "branches", BranchScope.ids());
        if (has(p, "q")) base.and(Paging.search("o.search", "p.search"), "q", p.get("q").trim());
        if (has(p, "productId")) base.and("o.product_id = :product", "product", Long.parseLong(p.get("productId")));
        Paging.Where full = base.copy();
        switch (p.getOrDefault("f", "acik")) {
            case "acik" -> full.and("o.status in ('DRAFT','STARTED')");
            case "tamam" -> full.and("o.status = 'DONE'");
            case "iptal" -> full.and("o.status = 'CANCELLED'");
            default -> { }
        }
        List<Row> rows = full.bind(jdbc.sql(COLS + FROM + full.sql() + " order by " + Paging.order(SORT, p.get("sort"), "true".equals(p.get("desc")), "o.id desc") + " limit :limit offset :offset"))
                .param("limit", Paging.size(size)).param("offset", Paging.offset(page, size)).query(Row.class).list();
        if (!access.has("stok.maliyet")) rows = rows.stream().map(ProductionController::noCost).toList();
        long total = full.bind(jdbc.sql("select count(*)" + FROM + full.sql())).query(Long.class).single();
        Map<String, Object> facets = new LinkedHashMap<>();
        if (Paging.first(page))
            facets.put("counts", base.bind(jdbc.sql("select count(*) filter (where o.status in ('DRAFT','STARTED')), count(*) filter (where o.status = 'DONE')" + FROM + base.sql()))
                    .query((rs, n) -> Map.of("acik", rs.getLong(1), "tamam", rs.getLong(2))).single());
        return new Paging.Page<>(rows, total, facets);
    }

    private static Row noCost(Row r) {
        return new Row(r.id(), r.no(), r.bomId(), r.bomName(), r.productId(), r.productName(), r.unit(), r.qty(), r.doneQty(), r.status(), r.plannedOn(), r.doneOn(), null, r.note(), r.createdBy(), r.branchId());
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public Detail get(@PathVariable Long id) {
        Row o = jdbc.sql(COLS + FROM + " where o.id = :id").param("id", id).query(Row.class).optional().orElseThrow(() -> ApiException.notFound("Üretim emri"));
        BranchScope.guard(o.branchId());
        boolean cost = access.has("stok.maliyet");
        Bom b = bom(o.bomId());
        Map<Long, BigDecimal[]> used = new HashMap<>();
        jdbc.sql("select product_id, qty, unit_cost from production_use where order_id = :id").param("id", id).query((rs, n) -> used.put(rs.getLong(1), new BigDecimal[] {rs.getBigDecimal(2), rs.getBigDecimal(3)})).list();
        List<Need> needs = new ArrayList<>();
        BigDecimal factor = o.qty().divide(b.outputQty(), 8, RoundingMode.HALF_UP);
        BigDecimal estimate = BigDecimal.ZERO;
        // Malzemenin stoğu ve maliyeti doğrudan ürün kartından okunur (maliyeti göremeyen kullanıcıda reçetedeki maliyet boştur)
        for (BomLine l : b.lines()) {
            BigDecimal need = l.qty().multiply(factor).setScale(4, RoundingMode.HALF_UP);
            BigDecimal avg = jdbc.sql("select avg_cost from product where id = :p").param("p", l.productId()).query(BigDecimal.class).single();
            estimate = estimate.add(need.multiply(avg));
            BigDecimal[] u = used.get(l.productId());
            needs.add(new Need(l.productId(), l.name(), l.unit(), need, l.stockQty(), l.tracked() ? need.subtract(l.stockQty()).max(BigDecimal.ZERO) : BigDecimal.ZERO, l.tracked(), u == null ? null : u[0], u == null || !cost ? null : u[1]));
        }
        BigDecimal extra = jdbc.sql("select extra_cost from bom where id = :b").param("b", o.bomId()).query(BigDecimal.class).single();
        return new Detail(cost ? o : noCost(o), needs, cost ? estimate.divide(o.qty(), 4, RoundingMode.HALF_UP).add(extra) : null);
    }

    @PostMapping
    Detail create(@Valid @RequestBody Input in) {
        Bom b = bom(in.bomId());
        if (!b.active()) throw ApiException.rule("Bu reçete kullanımdan kaldırılmış");
        Long id = jdbc.sql("insert into production_order (no, bom_id, product_id, qty, planned_on, note, created_by, branch_id) values (:no, :b, :p, :q, :d, :n, :u, :br) returning id").param("no", numbers.next("URE")).param("b", b.id())
                .param("p", b.productId()).param("q", in.qty()).param("d", in.plannedOn(), Types.DATE).param("n", blank(in.note()), Types.VARCHAR).param("u", currentUser.get().getFullName()).param("br", BranchScope.active(), Types.BIGINT)
                .query(Long.class).single();
        activity.flow("MO", id, "Üretim emri açıldı");
        return get(id);
    }

    @PutMapping("/{id}")
    Detail update(@PathVariable Long id, @Valid @RequestBody Input in) {
        Row o = get(id).order();
        if (o.status().equals("DONE") || o.status().equals("CANCELLED")) throw ApiException.rule("Tamamlanmış ya da iptal edilmiş emir değişmez");
        jdbc.sql("update production_order set qty = :q, planned_on = :d, note = :n where id = :id").param("q", in.qty()).param("d", in.plannedOn(), Types.DATE).param("n", blank(in.note()), Types.VARCHAR).param("id", id).update();
        activity.log("MO", id, "Emir güncellendi");
        return get(id);
    }

    @PostMapping("/{id}/start")
    Detail start(@PathVariable Long id) {
        if (!get(id).order().status().equals("DRAFT")) throw ApiException.rule("Yalnızca taslak emir başlatılır");
        jdbc.sql("update production_order set status = 'STARTED' where id = :id").param("id", id).update();
        activity.flow("MO", id, "Üretim başladı");
        return get(id);
    }

    /** Üretimi tamamlar: üretilen adet kadar malzeme stoktan çıkar, bitmiş ürün hesaplanan birim maliyetle stoğa girer. Malzeme yetmezse hiçbir şey değişmez. */
    @PostMapping("/{id}/done")
    Detail done(@PathVariable Long id, @Valid @RequestBody Done in) {
        Detail d = get(id);
        Row o = d.order();
        if (o.status().equals("DONE")) throw ApiException.rule("Emir zaten tamamlanmış");
        if (o.status().equals("CANCELLED")) throw ApiException.rule("İptal edilmiş emir tamamlanamaz");
        BigDecimal made = in.qty() == null ? o.qty() : in.qty();
        Bom b = bom(o.bomId());
        BigDecimal factor = made.divide(b.outputQty(), 8, RoundingMode.HALF_UP);
        BigDecimal total = BigDecimal.ZERO;
        for (BomLine l : b.lines()) {
            BigDecimal qty = l.qty().multiply(factor).setScale(3, RoundingMode.HALF_UP);
            if (qty.signum() <= 0) continue;
            BigDecimal cost = stock.issue(l.productId(), qty, StockMove.Type.PRODUCTION, o.no());
            jdbc.sql("insert into production_use (order_id, product_id, qty, unit_cost) values (:o, :p, :q, :c)").param("o", id).param("p", l.productId()).param("q", qty).param("c", cost).update();
            total = total.add(qty.multiply(cost));
        }
        BigDecimal extra = jdbc.sql("select extra_cost from bom where id = :b").param("b", o.bomId()).query(BigDecimal.class).single();
        BigDecimal unit = total.divide(made, 4, RoundingMode.HALF_UP).add(extra);
        stock.produce(o.productId(), made, unit, o.no());
        jdbc.sql("update production_order set status = 'DONE', done_qty = :q, done_on = current_date, unit_cost = :c where id = :id").param("q", made).param("c", unit).param("id", id).update();
        activity.flow("MO", id, "Tamamlandı: " + made.stripTrailingZeros().toPlainString() + " " + o.unit() + " üretildi");
        return get(id);
    }

    /** Tamamlanan üretimi geri alır: bitmiş ürün stoktan çıkar, malzemeler çıktıkları maliyetle geri döner; emir yeniden başlamış olur. */
    @PostMapping("/{id}/undo")
    Detail undo(@PathVariable Long id) {
        Row o = jdbc.sql(COLS + FROM + " where o.id = :id").param("id", id).query(Row.class).optional().orElseThrow(() -> ApiException.notFound("Üretim emri"));
        if (!o.status().equals("DONE")) throw ApiException.rule("Yalnızca tamamlanmış üretim geri alınır");
        stock.undoProduce(o.productId(), o.doneQty(), o.unitCost(), o.no());
        jdbc.sql("select product_id, qty, unit_cost from production_use where order_id = :id").param("id", id).query((rs, n) -> new Object[] {rs.getLong(1), rs.getBigDecimal(2), rs.getBigDecimal(3)}).list()
                .forEach(u -> stock.giveBack((Long) u[0], (BigDecimal) u[1], (BigDecimal) u[2], o.no()));
        jdbc.sql("delete from production_use where order_id = :id").param("id", id).update();
        jdbc.sql("update production_order set status = 'STARTED', done_qty = null, done_on = null, unit_cost = null where id = :id").param("id", id).update();
        activity.flow("MO", id, "Üretim geri alındı");
        return get(id);
    }

    @PostMapping("/{id}/cancel")
    Detail cancel(@PathVariable Long id) {
        String st = get(id).order().status();
        if (st.equals("DONE")) throw ApiException.rule("Tamamlanmış üretim iptal edilmez; önce üretimi geri alın");
        if (st.equals("CANCELLED")) throw ApiException.rule("Emir zaten iptal edilmiş");
        jdbc.sql("update production_order set status = 'CANCELLED' where id = :id").param("id", id).update();
        activity.flow("MO", id, "İptal edildi");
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
        RecordAccess productionRecord(JdbcClient jdbc) {
            return SimpleRecords.of(jdbc, "MO", "production_order", "no", "/uretim/");
        }
    }
}
