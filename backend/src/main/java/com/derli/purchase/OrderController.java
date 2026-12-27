package com.derli.purchase;

import com.derli.billing.InvoiceTotals;
import com.derli.collab.Activity;
import com.derli.collab.RecordAccess;
import com.derli.collab.SimpleRecords;
import com.derli.common.ApiException;
import com.derli.common.BranchScope;
import com.derli.common.DocumentNumbers;
import com.derli.common.Paging;
import com.derli.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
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
 * Satınalma siparişi (Odoo'daki purchase.order'ın sade hali): tedarikçiye ne istendiği, ne kadarının geldiği. Sipariş para ve stok tutmaz:
 * mal gelince "Alış gir" siparişten açılır; stoğa girişi ve tedarikçiye borcu alış faturası yazar, sipariş yalnızca karşılanan miktarı izler.
 * Akış: taslak, verildi, kısmen geldi, tamamı geldi (ya da kalanı beklenmiyor diye kapatıldı), iptal.
 * Sipariş önerisi: uyarı sınırına inen ürünler, hedef stoğa tamamlayacak kadar ve yoldaki siparişler düşülerek; tedarikçiye göre taslak siparişe çevrilir.
 */
@RestController
@RequestMapping("/api/purchase-orders")
@RequiredArgsConstructor
@Transactional
public class OrderController {
    private static final String FROM = " from purchase_order o join supplier s on s.id = o.supplier_id";
    private static final String COLS = "select o.id, o.no, o.supplier_id, s.title as supplier_title, o.status, o.order_date, o.expected_on, o.net, o.note, o.created_by, o.branch_id, o.auto";
    private static final Map<String, String> SORT = Map.of("no", "o.id", "supplier", "tr_norm(s.title)", "date", "o.order_date", "expected", "o.expected_on", "net", "o.net", "status", "o.status");
    /** Uyarı sınırına inen, stoğu tutulan ürünler; yolda: verilmiş siparişlerin gelmeyen kısmı; taslakta: henüz verilmemiş siparişlerdeki miktar. */
    private static final String LOW = """
            with w as (select p.id, p.name, p.sku, p.unit, p.vat_rate, p.stock_qty, coalesce(p.min_stock, :warn) as min_stock, p.max_stock from product p where p.active and p.tracked),
                 way as (select l.product_id, sum(l.qty - l.received_qty) filter (where o.status in ('SENT','PARTIAL') and not o.closed) as coming, sum(l.qty) filter (where o.status = 'DRAFT') as drafted
                         from purchase_order_line l join purchase_order o on o.id = l.order_id where l.product_id is not null and o.status in ('DRAFT','SENT','PARTIAL') group by l.product_id),
                 last as (select distinct on (pl.product_id) pl.product_id, pu.supplier_id, pl.unit_price from purchase_line pl join purchase pu on pu.id = pl.purchase_id
                          where pl.product_id is not null and pu.status = 'POSTED' order by pl.product_id, pu.doc_date desc, pu.id desc)
            select w.id as product_id, w.name, w.sku, w.unit, w.vat_rate, w.stock_qty, w.min_stock, coalesce(way.coming, 0) as coming, coalesce(way.drafted, 0) as drafted,
                   greatest(greatest(w.max_stock, w.min_stock) - w.stock_qty - coalesce(way.coming, 0) - coalesce(way.drafted, 0), 0) as suggested,
                   coalesce(ps.supplier_id, last.supplier_id) as supplier_id, su.title as supplier_title, coalesce(last.unit_price, 0) as unit_price
            from w left join way on way.product_id = w.id left join last on last.product_id = w.id left join product_supplier ps on ps.product_id = w.id
                 left join supplier su on su.id = coalesce(ps.supplier_id, last.supplier_id)
            where w.min_stock > 0 and w.stock_qty <= w.min_stock
            """;

    private final JdbcClient jdbc;
    private final DocumentNumbers numbers;
    private final CurrentUser currentUser;
    private final Activity activity;
    private final com.derli.settings.SettingsController settings;

    public record Row(Long id, String no, Long supplierId, String supplierTitle, String status, LocalDate orderDate, LocalDate expectedOn, BigDecimal net, String note, String createdBy, Long branchId, boolean auto) {}
    public record Line(Long id, Long productId, String description, BigDecimal qty, String unit, BigDecimal unitPrice, int vatRate, BigDecimal receivedQty) {}
    public record Received(Long purchaseId, String no, LocalDate docDate, String status, BigDecimal total) {}
    public record Detail(Row order, List<Line> lines, List<Received> purchases, BigDecimal vat, BigDecimal total, String supplierEmail, String supplierAddress, String supplierTaxNo, String supplierTaxOffice) {}
    public record LineInput(Long productId, @Size(max = 300) String description, @NotNull @Positive @Digits(integer = 11, fraction = 3) BigDecimal qty, @NotNull @PositiveOrZero @Digits(integer = 10, fraction = 4) BigDecimal unitPrice,
                            @Min(0) @Max(100) int vatRate) {}
    public record Input(@NotNull Long supplierId, LocalDate expectedOn, @Size(max = 500) String note, @NotEmpty @Size(max = 300) List<@Valid LineInput> lines) {}
    public record Suggestion(Long productId, String name, String sku, String unit, int vatRate, BigDecimal stockQty, BigDecimal minStock, BigDecimal coming, BigDecimal drafted, BigDecimal suggested,
                             Long supplierId, String supplierTitle, BigDecimal unitPrice) {}
    public record Want(@NotNull Long productId, @NotNull @Positive @Digits(integer = 11, fraction = 3) BigDecimal qty, Long supplierId) {}
    public record Wants(@NotEmpty @Size(max = 300) List<@Valid Want> lines) {}
    public record Supply(Long supplierId, String supplierTitle, BigDecimal lastPrice, BigDecimal coming, BigDecimal drafted) {}
    public record SupplierPick(Long supplierId) {}

    /** f: acik (varsayılan: taslak, verildi, kısmen), taslak, bekleyen (verildi ve kısmen), gelen, iptal, hepsi. */
    @GetMapping("/page")
    @Transactional(readOnly = true)
    Paging.Page<Row> page(@RequestParam Map<String, String> p, @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        Paging.Where base = new Paging.Where();
        if (!BranchScope.all()) base.and("o.branch_id in (:branches)", "branches", BranchScope.ids());
        if (has(p, "q")) base.and(Paging.search("o.search", "s.search"), "q", p.get("q").trim());
        if (has(p, "supplierId")) base.and("o.supplier_id = :supplier", "supplier", Long.parseLong(p.get("supplierId")));
        Paging.Where full = base.copy();
        switch (p.getOrDefault("f", "acik")) {
            case "acik" -> full.and("o.status in ('DRAFT','SENT','PARTIAL')");
            case "taslak" -> full.and("o.status = 'DRAFT'");
            case "bekleyen" -> full.and("o.status in ('SENT','PARTIAL')");
            case "gelen" -> full.and("o.status = 'RECEIVED'");
            case "iptal" -> full.and("o.status = 'CANCELLED'");
            default -> { }
        }
        List<Row> rows = full.bind(jdbc.sql(COLS + FROM + full.sql() + " order by " + Paging.order(SORT, p.get("sort"), "true".equals(p.get("desc")), "o.id desc") + " limit :limit offset :offset"))
                .param("limit", Paging.size(size)).param("offset", Paging.offset(page, size)).query(Row.class).list();
        long total = full.bind(jdbc.sql("select count(*)" + FROM + full.sql())).query(Long.class).single();
        Map<String, Object> facets = new LinkedHashMap<>();
        if (!Paging.first(page)) return new Paging.Page<>(rows, total, facets);
        facets.put("counts", base.bind(jdbc.sql("select count(*) filter (where o.status = 'DRAFT'), count(*) filter (where o.status in ('SENT','PARTIAL')), count(*) filter (where o.status = 'RECEIVED')" + FROM + base.sql()))
                .query((rs, n) -> Map.of("taslak", rs.getLong(1), "bekleyen", rs.getLong(2), "gelen", rs.getLong(3))).single());
        facets.put("sum", full.bind(jdbc.sql("select coalesce(sum(o.net), 0)" + FROM + full.sql())).query(BigDecimal.class).single());
        facets.put("suggestions", suggestions().stream().filter(s -> s.suggested().signum() > 0).count());
        return new Paging.Page<>(rows, total, facets);
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public Detail get(@PathVariable Long id) {
        Row o = jdbc.sql(COLS + FROM + " where o.id = :id").param("id", id).query(Row.class).optional().orElseThrow(() -> ApiException.notFound("Sipariş"));
        BranchScope.guard(o.branchId());
        List<Line> lines = jdbc.sql("select id, product_id, description, qty, unit, unit_price, vat_rate, received_qty from purchase_order_line where order_id = :id order by id").param("id", id).query(Line.class).list();
        InvoiceTotals t = InvoiceTotals.of(lines.stream().map(l -> new InvoiceTotals.Line(InvoiceTotals.lineNet(l.qty(), l.unitPrice()), l.vatRate())).toList(), 0);
        var s = jdbc.sql("select email, address, tax_no, tax_office from supplier where id = :s").param("s", o.supplierId()).query((rs, n) -> new String[] {rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)}).single();
        return new Detail(o, lines, jdbc.sql("select id as purchase_id, no, doc_date, status, total from purchase where order_id = :id order by id").param("id", id).query(Received.class).list(), t.vat(), t.payable(), s[0], s[1], s[2], s[3]);
    }

    @PostMapping
    Detail create(@Valid @RequestBody Input in) {
        Long id = insert(in.supplierId(), in.expectedOn(), in.note(), false);
        lines(id, in.lines());
        activity.flow("PORDER", id, "Sipariş taslağı açıldı");
        return get(id);
    }

    /** Yalnızca taslak değişir; verilmiş sipariş tedarikçiyle konuşulmuş demektir, değişecekse iptal edilip yenisi açılır. */
    @PutMapping("/{id}")
    Detail update(@PathVariable Long id, @Valid @RequestBody Input in) {
        Detail d = get(id);
        if (!d.order().status().equals("DRAFT")) throw ApiException.rule("Verilmiş sipariş değiştirilemez. İptal edip yenisini açın");
        supplier(in.supplierId());
        jdbc.sql("update purchase_order set supplier_id = :s, expected_on = :e, note = :n where id = :id").param("s", in.supplierId()).param("e", in.expectedOn(), Types.DATE).param("n", blank(in.note()), Types.VARCHAR).param("id", id).update();
        jdbc.sql("delete from purchase_order_line where order_id = :id").param("id", id).update();
        lines(id, in.lines());
        activity.log("PORDER", id, "Sipariş güncellendi");
        return get(id);
    }

    private Long insert(Long supplierId, LocalDate expected, String note, boolean auto) {
        supplier(supplierId);
        return jdbc.sql("insert into purchase_order (no, supplier_id, expected_on, note, created_by, branch_id, auto) values (:no, :s, :e, :n, :u, :b, :auto) returning id").param("no", numbers.next("SIP")).param("s", supplierId)
                .param("e", expected, Types.DATE).param("n", blank(note), Types.VARCHAR).param("u", currentUser.get().getFullName()).param("b", BranchScope.active(), Types.BIGINT).param("auto", auto).query(Long.class).single();
    }

    private void supplier(Long id) {
        if (jdbc.sql("select count(*) from supplier where id = :s and active").param("s", id).query(Long.class).single() == 0) throw ApiException.notFound("Tedarikçi");
    }

    private void lines(Long id, List<LineInput> lines) {
        for (LineInput l : lines) {
            String name = null, unit = "Adet";
            if (l.productId() != null) {
                var p = jdbc.sql("select name, unit from product where id = :p").param("p", l.productId()).query((rs, n) -> new String[] {rs.getString(1), rs.getString(2)}).optional().orElseThrow(() -> ApiException.notFound("Ürün"));
                name = p[0];
                unit = p[1];
            }
            String text = blank(l.description()) != null ? l.description().trim() : name;
            if (text == null) throw ApiException.rule("Ürün seçilmeyen satırda ne istendiği yazılmalı");
            jdbc.sql("insert into purchase_order_line (order_id, product_id, description, qty, unit, unit_price, vat_rate) values (:o, :p, :d, :q, :u, :up, :v)").param("o", id).param("p", l.productId(), Types.BIGINT)
                    .param("d", text.length() > 300 ? text.substring(0, 300) : text).param("q", l.qty()).param("u", unit).param("up", l.unitPrice()).param("v", l.vatRate()).update();
        }
        jdbc.sql("update purchase_order set net = (select coalesce(sum(round(qty * unit_price, 2)), 0) from purchase_order_line where order_id = :id) where id = :id").param("id", id).update();
    }

    /** Sipariş tedarikçiye verildi: bundan sonra gelen mal bu siparişe sayılır, ürün "yolda" görünür. */
    @PostMapping("/{id}/send")
    Detail send(@PathVariable Long id) {
        if (!get(id).order().status().equals("DRAFT")) throw ApiException.rule("Yalnızca taslak sipariş verilir");
        jdbc.sql("update purchase_order set status = 'SENT', order_date = current_date where id = :id").param("id", id).update();
        activity.flow("PORDER", id, "Sipariş verildi");
        return get(id);
    }

    /** Kalanı beklenmiyor: sipariş tamamlanmış sayılır, gelmeyen miktar "yolda" görünmez. */
    @PostMapping("/{id}/close")
    Detail close(@PathVariable Long id) {
        String st = get(id).order().status();
        if (!st.equals("SENT") && !st.equals("PARTIAL")) throw ApiException.rule("Yalnızca verilmiş sipariş kapatılır");
        jdbc.sql("update purchase_order set closed = true, status = 'RECEIVED' where id = :id").param("id", id).update();
        activity.flow("PORDER", id, "Kalanı beklenmiyor, sipariş kapatıldı");
        return get(id);
    }

    @PostMapping("/{id}/reopen")
    Detail reopen(@PathVariable Long id) {
        Detail d = get(id);
        if (!d.order().status().equals("RECEIVED") && !d.order().status().equals("CANCELLED")) throw ApiException.rule("Sipariş zaten açık");
        boolean cancelled = d.order().status().equals("CANCELLED");
        jdbc.sql("update purchase_order set closed = false, status = :s where id = :id").param("s", cancelled ? "DRAFT" : "SENT").param("id", id).update();
        if (!cancelled) settle(id);
        activity.flow("PORDER", id, "Yeniden açıldı");
        return get(id);
    }

    @PostMapping("/{id}/cancel")
    Detail cancel(@PathVariable Long id) {
        Detail d = get(id);
        if (d.order().status().equals("CANCELLED")) throw ApiException.rule("Sipariş zaten iptal edilmiş");
        if (d.lines().stream().anyMatch(l -> l.receivedQty().signum() > 0)) throw ApiException.rule("Bu siparişten mal gelmiş. Kalanı beklemiyorsanız siparişi kapatın");
        jdbc.sql("update purchase_order set status = 'CANCELLED' where id = :id").param("id", id).update();
        activity.flow("PORDER", id, "İptal edildi");
        return get(id);
    }

    /**
     * Alış faturası siparişten açıldıysa çağrılır: alışın satırları siparişin aynı ürünlü (ürünsüzse aynı açıklamalı) satırlarına, kalan miktar kadar sayılır.
     * Siparişten fazla gelen miktar siparişe yazılmaz (alışın kendisinde durur).
     */
    void received(Long orderId, Long purchaseId, String purchaseNo, List<PurchaseController.LineInput> got) {
        Detail d = get(orderId);
        String st = d.order().status();
        if (st.equals("DRAFT")) throw ApiException.rule("Sipariş henüz verilmemiş. Önce siparişi verin");
        if (st.equals("CANCELLED")) throw ApiException.rule("İptal edilmiş siparişe mal girilemez");
        Map<Long, BigDecimal> left = new HashMap<>();
        d.lines().forEach(l -> left.put(l.id(), l.qty().subtract(l.receivedQty())));
        for (PurchaseController.LineInput g : got) {
            BigDecimal rest = g.qty();
            for (Line l : d.lines()) {
                if (rest.signum() <= 0) break;
                boolean same = g.productId() != null ? g.productId().equals(l.productId()) : l.productId() == null && g.description() != null && l.description().equalsIgnoreCase(g.description().trim());
                BigDecimal take = same ? rest.min(left.get(l.id())) : BigDecimal.ZERO;
                if (take.signum() <= 0) continue;
                jdbc.sql("insert into purchase_order_receipt (order_line_id, purchase_id, qty) values (:l, :p, :q)").param("l", l.id()).param("p", purchaseId).param("q", take).update();
                jdbc.sql("update purchase_order_line set received_qty = received_qty + :q where id = :l").param("q", take).param("l", l.id()).update();
                left.merge(l.id(), take.negate(), BigDecimal::add);
                rest = rest.subtract(take);
            }
        }
        jdbc.sql("update purchase set order_id = :o where id = :p").param("o", orderId).param("p", purchaseId).update();
        settle(orderId);
        activity.flow("PORDER", orderId, "Mal geldi, alış girildi: " + purchaseNo);
    }

    /** Alış iptal edilince siparişe saydığı miktar geri alınır; sipariş yeniden "bekliyor" olur. */
    void unreceived(Long purchaseId, String purchaseNo) {
        Long orderId = jdbc.sql("select order_id from purchase where id = :p").param("p", purchaseId).query((rs, n) -> (Long) rs.getObject(1)).optional().orElse(null);
        if (orderId == null) return;
        jdbc.sql("update purchase_order_line l set received_qty = l.received_qty - r.qty from (select order_line_id, sum(qty) as qty from purchase_order_receipt where purchase_id = :p group by order_line_id) r where r.order_line_id = l.id")
                .param("p", purchaseId).update();
        jdbc.sql("delete from purchase_order_receipt where purchase_id = :p").param("p", purchaseId).update();
        jdbc.sql("update purchase_order set closed = false where id = :o and status <> 'CANCELLED'").param("o", orderId).update();
        settle(orderId);
        activity.flow("PORDER", orderId, "Alış iptal edildi, miktar geri alındı: " + purchaseNo);
    }

    /** Durumu gelen miktardan hesaplar: hiçbiri gelmediyse verildi, hepsi geldiyse tamam, arası kısmen. */
    private void settle(Long id) {
        jdbc.sql("""
                update purchase_order o set status = case when o.closed or not exists (select 1 from purchase_order_line l where l.order_id = o.id and l.received_qty < l.qty) then 'RECEIVED'
                       when exists (select 1 from purchase_order_line l where l.order_id = o.id and l.received_qty > 0) then 'PARTIAL' else 'SENT' end
                where o.id = :id and o.status in ('SENT','PARTIAL','RECEIVED')
                """).param("id", id).update();
    }

    /** Sipariş önerisi: uyarı sınırına inen ürünler. */
    @GetMapping("/suggestions")
    @Transactional(readOnly = true)
    public List<Suggestion> suggestions() {
        return jdbc.sql(LOW + " order by su.title nulls last, w.name limit 500").param("warn", settings.get().lowStockDefault()).query(Suggestion.class).list();
    }

    /** Seçilen önerileri tedarikçiye göre taslak siparişlere çevirir; her tedarikçiye bir sipariş. */
    @PostMapping("/suggestions")
    List<Row> order(@Valid @RequestBody Wants in) {
        Map<Long, List<LineInput>> bySupplier = new LinkedHashMap<>();
        Map<Long, Suggestion> known = new HashMap<>();
        suggestions().forEach(s -> known.put(s.productId(), s));
        for (Want w : in.lines()) {
            Suggestion s = known.get(w.productId());
            Supply sup = supply(w.productId());
            Long supplier = w.supplierId() != null ? w.supplierId() : sup.supplierId();
            String name = jdbc.sql("select name from product where id = :p").param("p", w.productId()).query(String.class).optional().orElseThrow(() -> ApiException.notFound("Ürün"));
            if (supplier == null) throw ApiException.rule(name + " için tedarikçi seçin");
            int vat = s != null ? s.vatRate() : jdbc.sql("select vat_rate from product where id = :p").param("p", w.productId()).query(Integer.class).single();
            bySupplier.computeIfAbsent(supplier, k -> new ArrayList<>()).add(new LineInput(w.productId(), null, w.qty(), sup.lastPrice() == null ? BigDecimal.ZERO : sup.lastPrice(), vat));
        }
        List<Row> out = new ArrayList<>();
        bySupplier.forEach((supplier, lines) -> {
            Long id = insert(supplier, null, "Sipariş önerisinden", false);
            lines(id, lines);
            activity.flow("PORDER", id, "Sipariş önerisinden açıldı");
            out.add(get(id).order());
        });
        return out;
    }

    /** Ürünün tedariki: her zamanki tedarikçisi (seçilmemişse son alınan), son alış fiyatı, yoldaki ve taslaktaki miktar. Ürün sayfasındaki "Tedarik" kutusu okur. */
    @GetMapping("/product/{productId}")
    @Transactional(readOnly = true)
    public Supply supply(@PathVariable Long productId) {
        var last = jdbc.sql("select pu.supplier_id, pl.unit_price from purchase_line pl join purchase pu on pu.id = pl.purchase_id where pl.product_id = :p and pu.status = 'POSTED' order by pu.doc_date desc, pu.id desc limit 1")
                .param("p", productId).query((rs, n) -> new Object[] {rs.getLong(1), rs.getBigDecimal(2)}).optional();
        Long chosen = jdbc.sql("select supplier_id from product_supplier where product_id = :p").param("p", productId).query(Long.class).optional().orElse(null);
        Long supplier = chosen != null ? chosen : last.map(x -> (Long) x[0]).orElse(null);
        var way = jdbc.sql("""
                select coalesce(sum(l.qty - l.received_qty) filter (where o.status in ('SENT','PARTIAL') and not o.closed), 0), coalesce(sum(l.qty) filter (where o.status = 'DRAFT'), 0)
                from purchase_order_line l join purchase_order o on o.id = l.order_id where l.product_id = :p and o.status in ('DRAFT','SENT','PARTIAL')
                """).param("p", productId).query((rs, n) -> new BigDecimal[] {rs.getBigDecimal(1), rs.getBigDecimal(2)}).single();
        return new Supply(supplier, supplier == null ? null : jdbc.sql("select title from supplier where id = :s").param("s", supplier).query(String.class).optional().orElse(null),
                last.map(x -> (BigDecimal) x[1]).orElse(null), way[0], way[1]);
    }

    @PutMapping("/product/{productId}")
    Supply choose(@PathVariable Long productId, @RequestBody SupplierPick in) {
        if (in.supplierId() == null) jdbc.sql("delete from product_supplier where product_id = :p").param("p", productId).update();
        else {
            supplier(in.supplierId());
            jdbc.sql("insert into product_supplier (product_id, supplier_id) values (:p, :s) on conflict (product_id) do update set supplier_id = excluded.supplier_id").param("p", productId).param("s", in.supplierId()).update();
        }
        return supply(productId);
    }

    /**
     * Otomasyon kuralının eylemi: azalan ürünü tedarikçisinin kendiliğinden açılmış taslak siparişine ekler (yoksa taslak açar). Sipariş verilmez;
     * taslağı insan gözden geçirip verir. Zaten yolda ya da taslakta yeterince varsa bir şey yapmaz. Sonucu tek cümleyle döner.
     */
    public String draftFor(Long productId) {
        Suggestion s = suggestions().stream().filter(x -> x.productId().equals(productId)).findFirst().orElse(null);
        if (s == null || s.suggested().signum() <= 0) return "Sipariş gerekmiyor (yolda ya da taslakta var)";
        if (s.supplierId() == null) return "Tedarikçisi bilinmiyor, sipariş taslağı açılamadı";
        Long order = jdbc.sql("select id from purchase_order where supplier_id = :s and status = 'DRAFT' and auto order by id desc limit 1").param("s", s.supplierId()).query(Long.class).optional().orElse(null);
        if (order == null) {
            order = insert(s.supplierId(), null, "Stok azalınca kendiliğinden açıldı", true);
            activity.flow("PORDER", order, "Stok azalınca kendiliğinden açıldı");
        }
        Long id = order;
        jdbc.sql("insert into purchase_order_line (order_id, product_id, description, qty, unit, unit_price, vat_rate) values (:o, :p, :d, :q, :u, :up, :v)").param("o", id).param("p", productId).param("d", s.name())
                .param("q", s.suggested()).param("u", s.unit()).param("up", s.unitPrice()).param("v", s.vatRate()).update();
        jdbc.sql("update purchase_order set net = (select coalesce(sum(round(qty * unit_price, 2)), 0) from purchase_order_line where order_id = :id) where id = :id").param("id", id).update();
        return "Sipariş taslağına eklendi: " + get(id).order().no();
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
        RecordAccess purchaseOrderRecord(JdbcClient jdbc) {
            return SimpleRecords.of(jdbc, "PORDER", "purchase_order", "no", "/siparisler/");
        }
    }
}
