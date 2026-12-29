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
 * Reçetenin adımları (kesim, montaj, boya gibi) ve iş istasyonları isteğe bağlıdır: emir açılınca adımlar emre kopyalanır, atölye ekranından
 * başlatılıp bitirilir ve süresi tutulur. Süre ve istasyonun saat ücretinden çıkan işçilik tutarı bilgidir; stok maliyetine eklenmez
 * (maliyete girmesi istenen genel gider reçetedeki birim ek maliyete yazılır). Tamamlarken fire (bozuk çıkan adet) ve gerçekte kullanılan malzeme
 * yazılabilir: fire kadar malzeme de tüketilir ve maliyeti sağlam ürünlere dağılır. Yarı mamul ayrı reçete ve ayrı emirle üretilir.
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
    /** minutes: reçetenin ürettiği miktar (outputQty) için bu adımın süresi. */
    public record BomStep(Long id, String name, Long workCenterId, String workCenter, BigDecimal minutes) {}
    public record BomStepInput(@NotBlank @Size(max = 160) String name, Long workCenterId, @PositiveOrZero @Digits(integer = 8, fraction = 2) BigDecimal minutes) {}
    /** makeable: eldeki malzemeyle üretilebilecek adet (stoğu tutulan malzemelere göre). */
    public record Bom(Long id, Long productId, String productName, String unit, String name, BigDecimal outputQty, BigDecimal extraCost, String note, boolean active, BigDecimal unitCost, long orders, List<BomLine> lines,
                      List<BomStep> steps, BigDecimal makeable) {}
    public record Center(Long id, String name, BigDecimal hourlyCost, boolean active, long waiting) {}
    public record CenterInput(@NotBlank @Size(max = 120) String name, @PositiveOrZero @Digits(integer = 12, fraction = 2) BigDecimal hourlyCost, Boolean active) {}
    /** spentMin: çalışan adımda o ana kadarki süre dahildir. ready: önceki adımlar bitti. */
    public record Step(Long id, Long orderId, String orderNo, String productName, BigDecimal qty, String unit, LocalDate plannedOn, int sort, String name, Long workCenterId, String workCenter, BigDecimal plannedMin, String status,
                       java.time.Instant startedAt, BigDecimal spentMin, java.time.Instant doneAt, String worker, boolean ready) {}
    public record Use(@NotNull Long productId, @NotNull @PositiveOrZero @Digits(integer = 10, fraction = 4) BigDecimal qty) {}
    public record Shortage(Long productId, String name, String unit, BigDecimal need, BigDecimal stock, BigDecimal coming, BigDecimal missing, String orders) {}
    /** ready: malzemenin tamamı stokta. stepsDone / steps: adımların ilerlemesi. */
    public record Card(Long id, String no, String productName, BigDecimal qty, String unit, String status, LocalDate plannedOn, LocalDate doneOn, boolean ready, long steps, long stepsDone, boolean late) {}
    public record BomLineInput(@NotNull Long productId, @NotNull @Positive @Digits(integer = 10, fraction = 4) BigDecimal qty) {}
    public record BomInput(@NotNull Long productId, @Size(max = 160) String name, @NotNull @Positive @Digits(integer = 11, fraction = 3) BigDecimal outputQty, @PositiveOrZero @Digits(integer = 10, fraction = 4) BigDecimal extraCost,
                           @Size(max = 500) String note, Boolean active, @NotEmpty @Size(max = 200) List<@Valid BomLineInput> lines, @Size(max = 40) List<@Valid BomStepInput> steps) {}
    public record Row(Long id, String no, Long bomId, String bomName, Long productId, String productName, String unit, BigDecimal qty, BigDecimal doneQty, String status, LocalDate plannedOn, LocalDate doneOn, BigDecimal unitCost,
                      String note, String createdBy, Long branchId) {}
    /** need: bu emir için gereken; available: stoktaki; kısa kalıyorsa missing > 0. Tamamlanmış emirde used ve cost gerçekte kullanılandır. */
    public record Need(Long productId, String name, String unit, BigDecimal need, BigDecimal available, BigDecimal missing, boolean tracked, BigDecimal used, BigDecimal cost) {}
    public record Detail(Row order, List<Need> needs, BigDecimal estimate, List<Step> steps, BigDecimal scrapQty, BigDecimal laborCost, BigDecimal spentMin) {}
    public record Input(@NotNull Long bomId, @NotNull @Positive @Digits(integer = 11, fraction = 3) BigDecimal qty, LocalDate plannedOn, @Size(max = 500) String note) {}
    /** qty: sağlam çıkan adet (boşsa emrin adedi). scrap: bozuk çıkan adet. uses: gerçekte kullanılan malzeme (verilmeyen malzeme reçeteden hesaplanır). */
    public record Done(@Positive @Digits(integer = 11, fraction = 3) BigDecimal qty, @PositiveOrZero @Digits(integer = 11, fraction = 3) BigDecimal scrap, @Size(max = 200) List<@Valid Use> uses) {}
    public record Minutes(@NotNull @PositiveOrZero @Digits(integer = 8, fraction = 2) BigDecimal spentMin) {}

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
        List<BomStep> steps = jdbc.sql("select s.id, s.name, s.work_center_id, w.name as work_center, s.minutes from bom_step s left join work_center w on w.id = s.work_center_id where s.bom_id = :id order by s.sort, s.id").param("id", id).query(BomStep.class).list();
        return jdbc.sql("select b.id, b.product_id, p.name, p.unit, b.name, b.output_qty, b.extra_cost, b.note, b.active, (select count(*) from production_order o where o.bom_id = b.id) from bom b join product p on p.id = b.product_id where b.id = :id")
                .param("id", id).query((rs, n) -> {
                    BigDecimal out = rs.getBigDecimal(6), extra = rs.getBigDecimal(7);
                    BigDecimal material = lines.stream().map(l -> l.qty().multiply(l.avgCost())).reduce(BigDecimal.ZERO, BigDecimal::add);
                    return new Bom(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5), out, cost ? extra : null, rs.getString(8), rs.getBoolean(9),
                            cost ? material.divide(out, 4, RoundingMode.HALF_UP).add(extra) : null, rs.getLong(10), cost ? lines : lines.stream().map(l -> new BomLine(l.productId(), l.name(), l.unit(), l.qty(), l.stockQty(), null, l.tracked())).toList(),
                            steps, lines.stream().filter(BomLine::tracked).map(l -> l.stockQty().max(BigDecimal.ZERO).divide(l.qty(), 0, RoundingMode.DOWN)).min(Comparator.naturalOrder()).map(k -> k.multiply(out)).orElse(null));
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
        jdbc.sql("delete from bom_step where bom_id = :b").param("b", id).update();
        int sort = 0;
        if (in.steps() != null) for (BomStepInput st : in.steps()) {
            if (st.workCenterId() != null && jdbc.sql("select count(*) from work_center where id = :w").param("w", st.workCenterId()).query(Long.class).single() == 0) throw ApiException.notFound("İş istasyonu");
            jdbc.sql("insert into bom_step (bom_id, sort, name, work_center_id, minutes) values (:b, :s, :n, :w, :m)").param("b", id).param("s", ++sort).param("n", st.name().trim()).param("w", st.workCenterId(), Types.BIGINT)
                    .param("m", st.minutes() == null ? BigDecimal.ZERO : st.minutes()).update();
        }
    }

    // ---- İş istasyonları

    @GetMapping("/centers")
    @Transactional(readOnly = true)
    List<Center> centers() {
        return jdbc.sql("""
                select w.id, w.name, w.hourly_cost, w.active, (select count(*) from production_step s join production_order o on o.id = s.order_id where s.work_center_id = w.id and s.status <> 'DONE' and o.status in ('DRAFT','STARTED')) as waiting
                from work_center w order by w.active desc, tr_norm(w.name)
                """).query(Center.class).list().stream().map(c -> access.has("stok.maliyet") ? c : new Center(c.id(), c.name(), null, c.active(), c.waiting())).toList();
    }

    @PostMapping("/centers")
    List<Center> addCenter(@Valid @RequestBody CenterInput in) {
        jdbc.sql("insert into work_center (name, hourly_cost, active) values (:n, :c, :a)").param("n", in.name().trim()).param("c", in.hourlyCost() == null ? BigDecimal.ZERO : in.hourlyCost()).param("a", in.active() == null || in.active()).update();
        return centers();
    }

    @PutMapping("/centers/{id}")
    List<Center> saveCenter(@PathVariable Long id, @Valid @RequestBody CenterInput in) {
        if (jdbc.sql("update work_center set name = :n, hourly_cost = coalesce(:c, hourly_cost), active = :a where id = :id").param("n", in.name().trim()).param("c", in.hourlyCost(), Types.NUMERIC).param("a", in.active() == null || in.active()).param("id", id).update() == 0)
            throw ApiException.notFound("İş istasyonu");
        return centers();
    }

    @DeleteMapping("/centers/{id}")
    void deleteCenter(@PathVariable Long id) {
        if (jdbc.sql("select (select count(*) from bom_step where work_center_id = :i) + (select count(*) from production_step where work_center_id = :i)").param("i", id).query(Long.class).single() > 0)
            throw ApiException.rule("Bu istasyon reçetede ya da üretim emrinde kullanılmış; silmek yerine kullanımdan kaldırın");
        if (jdbc.sql("delete from work_center where id = :i").param("i", id).update() == 0) throw ApiException.notFound("İş istasyonu");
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
        List<Step> steps = steps("s.order_id = :o", id);
        Object[] x = jdbc.sql("select scrap_qty, labor_cost from production_order where id = :id").param("id", id).query((rs, n) -> new Object[] {rs.getBigDecimal(1), rs.getBigDecimal(2)}).single();
        return new Detail(cost ? o : noCost(o), needs, cost ? estimate.divide(o.qty(), 4, RoundingMode.HALF_UP).add(extra) : null, steps, (BigDecimal) x[0], cost ? (o.status().equals("DONE") ? (BigDecimal) x[1] : labor(id)) : null,
                steps.stream().map(Step::spentMin).reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    private static final String STEP = """
            select s.id, s.order_id, o.no, p.name, o.qty, p.unit, o.planned_on, s.sort, s.name, s.work_center_id, w.name, s.planned_min, s.status, s.started_at,
                   round(s.spent_min + case when s.status = 'RUN' and s.started_at is not null then extract(epoch from (now() - s.started_at)) / 60 else 0 end, 2),
                   s.done_at, s.worker, not exists (select 1 from production_step b where b.order_id = s.order_id and b.sort < s.sort and b.status <> 'DONE')
            from production_step s join production_order o on o.id = s.order_id join product p on p.id = o.product_id left join work_center w on w.id = s.work_center_id
            """;

    private List<Step> steps(String where, Long arg) {
        var q = jdbc.sql(STEP + " where " + where + " order by o.planned_on nulls last, s.order_id, s.sort, s.id");
        if (arg != null) q = q.param("o", arg);
        return q.query((rs, n) -> new Step(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getBigDecimal(5), rs.getString(6), rs.getObject(7, LocalDate.class), rs.getInt(8), rs.getString(9), (Long) rs.getObject(10),
                rs.getString(11), rs.getBigDecimal(12), rs.getString(13), rs.getTimestamp(14) == null ? null : rs.getTimestamp(14).toInstant(), rs.getBigDecimal(15), rs.getTimestamp(16) == null ? null : rs.getTimestamp(16).toInstant(),
                rs.getString(17), rs.getBoolean(18))).list();
    }

    /** İşçilik tutarı: adımların süresi x istasyonun saat ücreti. Bilgidir, stok maliyetine girmez. */
    private BigDecimal labor(Long orderId) {
        return jdbc.sql("""
                select coalesce(sum((s.spent_min + case when s.status = 'RUN' and s.started_at is not null then extract(epoch from (now() - s.started_at)) / 60 else 0 end) / 60 * coalesce(w.hourly_cost, 0)), 0)
                from production_step s left join work_center w on w.id = s.work_center_id where s.order_id = :o
                """).param("o", orderId).query(BigDecimal.class).single().setScale(2, RoundingMode.HALF_UP);
    }

    // ---- Atölye: adımı başlat, duraklat, bitir

    /** Atölye ekranı: açık emirlerin bitmemiş adımları, plan gününe göre. İstasyona göre gruplama ekranda yapılır. */
    @GetMapping("/floor")
    @Transactional(readOnly = true)
    List<Step> floor() {
        return steps("s.status <> 'DONE' and o.status in ('DRAFT','STARTED')" + (BranchScope.all() ? "" : " and o.branch_id in (" + String.join(",", BranchScope.ids().stream().map(String::valueOf).toList()) + ")"), null);
    }

    private Step step(Long id) {
        Step s = steps("s.id = :o", id).stream().findFirst().orElseThrow(() -> ApiException.notFound("Adım"));
        String st = get(s.orderId()).order().status();
        if (st.equals("DONE") || st.equals("CANCELLED")) throw ApiException.rule("Tamamlanmış ya da iptal edilmiş emrin adımı değişmez");
        return s;
    }

    @PostMapping("/steps/{id}/start")
    Detail startStep(@PathVariable Long id) {
        Step s = step(id);
        if (s.status().equals("RUN")) throw ApiException.rule("Bu adım zaten çalışıyor");
        if (s.status().equals("DONE")) throw ApiException.rule("Bu adım bitmiş");
        jdbc.sql("update production_step set status = 'RUN', started_at = now(), worker = :w where id = :id").param("w", currentUser.get().getFullName()).param("id", id).update();
        // İlk adım başlayınca emir de başlamış olur
        if (jdbc.sql("update production_order set status = 'STARTED' where id = :o and status = 'DRAFT'").param("o", s.orderId()).update() > 0) activity.flow("MO", s.orderId(), "Üretim başladı");
        activity.log("MO", s.orderId(), "Adım başladı: " + s.name());
        return get(s.orderId());
    }

    @PostMapping("/steps/{id}/pause")
    Detail pauseStep(@PathVariable Long id) {
        Step s = step(id);
        if (!s.status().equals("RUN")) throw ApiException.rule("Yalnızca çalışan adım duraklatılır");
        jdbc.sql("update production_step set status = 'PAUSE', spent_min = round(spent_min + extract(epoch from (now() - started_at)) / 60, 2), started_at = null where id = :id").param("id", id).update();
        return get(s.orderId());
    }

    @PostMapping("/steps/{id}/done")
    Detail doneStep(@PathVariable Long id) {
        Step s = step(id);
        if (s.status().equals("DONE")) throw ApiException.rule("Bu adım zaten bitmiş");
        jdbc.sql("""
                update production_step set status = 'DONE', done_at = now(), worker = coalesce(worker, :w),
                       spent_min = round(spent_min + case when started_at is not null then extract(epoch from (now() - started_at)) / 60 else 0 end, 2), started_at = null where id = :id
                """).param("w", currentUser.get().getFullName()).param("id", id).update();
        if (jdbc.sql("update production_order set status = 'STARTED' where id = :o and status = 'DRAFT'").param("o", s.orderId()).update() > 0) activity.flow("MO", s.orderId(), "Üretim başladı");
        activity.log("MO", s.orderId(), "Adım bitti: " + s.name());
        return get(s.orderId());
    }

    /** Bitmiş adımı geri açar ya da süresini elle düzeltir (saat tutulmadıysa). */
    @PutMapping("/steps/{id}")
    Detail fixStep(@PathVariable Long id, @Valid @RequestBody Minutes in) {
        Step s = step(id);
        if (s.status().equals("RUN")) throw ApiException.rule("Çalışan adımın süresi değişmez; önce duraklatın ya da bitirin");
        jdbc.sql("update production_step set spent_min = :m where id = :id").param("m", in.spentMin()).param("id", id).update();
        return get(s.orderId());
    }

    @PostMapping("/steps/{id}/reopen")
    Detail reopenStep(@PathVariable Long id) {
        Step s = step(id);
        if (!s.status().equals("DONE")) throw ApiException.rule("Yalnızca bitmiş adım geri açılır");
        jdbc.sql("update production_step set status = 'PAUSE', done_at = null where id = :id").param("id", id).update();
        return get(s.orderId());
    }

    // ---- Pano ve eksik malzeme

    /** Pano: açık emirler ve son yedi günde tamamlananlar (en çok 300). ready: malzemenin tamamı stokta. */
    @GetMapping("/board")
    @Transactional(readOnly = true)
    List<Card> board() {
        boolean all = BranchScope.all();
        return jdbc.sql("""
                select o.id, o.no, p.name as product_name, o.qty, p.unit, o.status, o.planned_on, o.done_on,
                       not exists (select 1 from bom_line l join product m on m.id = l.product_id join bom b on b.id = l.bom_id where l.bom_id = o.bom_id and m.tracked and m.stock_qty < l.qty * o.qty / b.output_qty) as ready,
                       (select count(*) from production_step s where s.order_id = o.id) as steps, (select count(*) from production_step s where s.order_id = o.id and s.status = 'DONE') as steps_done,
                       (o.status in ('DRAFT','STARTED') and o.planned_on < current_date) as late
                from production_order o join product p on p.id = o.product_id
                where (o.status in ('DRAFT','STARTED') or (o.status = 'DONE' and o.done_on >= current_date - 7)) and (:all or o.branch_id in (:branches)) order by o.planned_on nulls last, o.id limit 300
                """).param("all", all).param("branches", all ? List.of(-1L) : BranchScope.ids()).query(Card.class).list();
    }

    /** Eksik malzeme: açık emirlerin toplam ihtiyacı stokla karşılaştırılır; yoldaki (verilmiş siparişteki) miktar ayrıca gösterilir. */
    @GetMapping("/shortage")
    @Transactional(readOnly = true)
    List<Shortage> shortage() {
        return jdbc.sql("""
                select x.product_id, m.name, m.unit, x.need, m.stock_qty as stock,
                       coalesce((select sum(l.qty - l.received_qty) from purchase_order_line l join purchase_order po on po.id = l.order_id where l.product_id = x.product_id and po.status in ('SENT','PARTIAL') and l.qty > l.received_qty), 0) as coming,
                       greatest(x.need - m.stock_qty, 0) as missing, x.orders
                from (select l.product_id, round(sum(l.qty * o.qty / b.output_qty), 4) as need, string_agg(distinct o.no, ', ') as orders
                      from production_order o join bom b on b.id = o.bom_id join bom_line l on l.bom_id = b.id where o.status in ('DRAFT','STARTED') group by l.product_id) x
                join product m on m.id = x.product_id where m.tracked and x.need > m.stock_qty order by tr_norm(m.name)
                """).query(Shortage.class).list();
    }

    @PostMapping
    Detail create(@Valid @RequestBody Input in) {
        Bom b = bom(in.bomId());
        if (!b.active()) throw ApiException.rule("Bu reçete kullanımdan kaldırılmış");
        Long id = jdbc.sql("insert into production_order (no, bom_id, product_id, qty, planned_on, note, created_by, branch_id) values (:no, :b, :p, :q, :d, :n, :u, :br) returning id").param("no", numbers.next("URE")).param("b", b.id())
                .param("p", b.productId()).param("q", in.qty()).param("d", in.plannedOn(), Types.DATE).param("n", blank(in.note()), Types.VARCHAR).param("u", currentUser.get().getFullName()).param("br", BranchScope.active(), Types.BIGINT)
                .query(Long.class).single();
        jdbc.sql("insert into production_step (order_id, sort, name, work_center_id, planned_min) select :o, s.sort, s.name, s.work_center_id, round(s.minutes * :q / :out, 2) from bom_step s where s.bom_id = :b order by s.sort, s.id")
                .param("o", id).param("q", in.qty()).param("out", b.outputQty()).param("b", b.id()).update();
        activity.flow("MO", id, "Üretim emri açıldı");
        return get(id);
    }

    @PutMapping("/{id}")
    Detail update(@PathVariable Long id, @Valid @RequestBody Input in) {
        Row o = get(id).order();
        if (o.status().equals("DONE") || o.status().equals("CANCELLED")) throw ApiException.rule("Tamamlanmış ya da iptal edilmiş emir değişmez");
        jdbc.sql("update production_order set qty = :q, planned_on = :d, note = :n where id = :id").param("q", in.qty()).param("d", in.plannedOn(), Types.DATE).param("n", blank(in.note()), Types.VARCHAR).param("id", id).update();
        // Adet değişince bekleyen adımların planlanan süresi de değişir
        if (in.qty().compareTo(o.qty()) != 0) jdbc.sql("update production_step set planned_min = round(planned_min * :q / :old, 2) where order_id = :id and status = 'WAIT'").param("q", in.qty()).param("old", o.qty()).param("id", id).update();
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
        BigDecimal scrap = in.scrap() == null ? BigDecimal.ZERO : in.scrap();
        Bom b = bom(o.bomId());
        // Bozuk çıkan adet için de malzeme harcanmıştır; maliyeti sağlam ürünlere dağılır
        BigDecimal factor = made.add(scrap).divide(b.outputQty(), 8, RoundingMode.HALF_UP);
        Map<Long, BigDecimal> actual = new HashMap<>();
        if (in.uses() != null) for (Use u : in.uses()) {
            if (b.lines().stream().noneMatch(l -> l.productId().equals(u.productId()))) throw ApiException.rule("Reçetede olmayan malzeme yazılmış");
            actual.put(u.productId(), u.qty());
        }
        BigDecimal total = BigDecimal.ZERO;
        for (BomLine l : b.lines()) {
            BigDecimal qty = actual.containsKey(l.productId()) ? actual.get(l.productId()).setScale(3, RoundingMode.HALF_UP) : l.qty().multiply(factor).setScale(3, RoundingMode.HALF_UP);
            if (qty.signum() <= 0) continue;
            BigDecimal cost = stock.issue(l.productId(), qty, StockMove.Type.PRODUCTION, o.no());
            jdbc.sql("insert into production_use (order_id, product_id, qty, unit_cost) values (:o, :p, :q, :c)").param("o", id).param("p", l.productId()).param("q", qty).param("c", cost).update();
            total = total.add(qty.multiply(cost));
        }
        BigDecimal extra = jdbc.sql("select extra_cost from bom where id = :b").param("b", o.bomId()).query(BigDecimal.class).single();
        BigDecimal unit = total.divide(made, 4, RoundingMode.HALF_UP).add(extra);
        stock.produce(o.productId(), made, unit, o.no());
        // Açık kalan adımlar emirle birlikte kapanır; çalışanın süresi o ana kadar sayılır
        jdbc.sql("""
                update production_step set status = 'DONE', done_at = now(), spent_min = round(spent_min + case when started_at is not null then extract(epoch from (now() - started_at)) / 60 else 0 end, 2), started_at = null
                where order_id = :id and status <> 'DONE'
                """).param("id", id).update();
        jdbc.sql("update production_order set status = 'DONE', done_qty = :q, done_on = current_date, unit_cost = :c, scrap_qty = :s, labor_cost = :l where id = :id").param("q", made).param("c", unit).param("s", scrap).param("l", labor(id)).param("id", id).update();
        activity.flow("MO", id, "Tamamlandı: " + made.stripTrailingZeros().toPlainString() + " " + o.unit() + " üretildi" + (scrap.signum() > 0 ? ", " + scrap.stripTrailingZeros().toPlainString() + " " + o.unit() + " fire" : ""));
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
        jdbc.sql("update production_order set status = 'STARTED', done_qty = null, done_on = null, unit_cost = null, scrap_qty = 0, labor_cost = null where id = :id").param("id", id).update();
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
