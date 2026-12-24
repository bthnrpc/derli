package com.derli.stock;

import com.derli.common.BranchScope;
import com.derli.common.Paging;
import com.derli.settings.SettingsController;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Ürünlerin sayfalı listesi; azalan ve biten sayıları ile stok değeri sunucuda hesaplanır. */
@RestController
@RequestMapping("/api/products")
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ProductLists {
    private static final String FROM = " from product p";
    /** Uyarı sınırı: ürünün kendi sınırı, yoksa genel ayar. */
    private static final String WARN = "coalesce(p.min_stock, :warn)";
    private static final String LOW = "(p.tracked and " + WARN + " > 0 and p.stock_qty <= " + WARN + ")";
    private static final Map<String, String> SORT = Map.of("name", "tr_norm(p.name)", "sku", "p.sku", "type", "p.type_id", "cost", "p.avg_cost", "price", "p.sale_price", "stock", "p.stock_qty");

    private final JdbcClient jdbc;

    private final com.derli.security.Access access;
    private final SettingsController settings;

    @GetMapping("/page")
    Paging.Page<ProductController.ProductDto> page(@RequestParam Map<String, String> p, @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        Paging.Where base = new Paging.Where().param("warn", settings.get().lowStockDefault());
        if (has(p, "q")) base.and(Paging.search("p.search"), "q", p.get("q").trim());
        if (has(p, "type")) base.and("p.type_id = :type", "type", Long.parseLong(p.get("type")));
        Paging.Where full = base.copy();
        switch (p.getOrDefault("f", "aktif")) {
            case "azalan" -> full.and("p.active and " + LOW);
            case "biten" -> full.and("p.active and p.stock_qty = 0");
            case "pasif" -> full.and("not p.active");
            default -> full.and("p.active");
        }
        boolean byType = "tur".equals(p.get("group"));
        boolean cost = access.has("stok.maliyet");
        // Şube seçiliyken seçili şubelerdeki miktar da döner; stok_qty her zaman şirket toplamıdır
        String here = BranchScope.all() ? "cast(null as numeric)" : "coalesce((select sum(b.qty) from branch_stock b where b.product_id = p.id and b.branch_id in (:branches)), 0)";
        if (!BranchScope.all()) full.param("branches", BranchScope.ids());
        String order = (byType ? "(select d.name from definition d where d.id = p.type_id) nulls last, " : "") + Paging.order(SORT, p.get("sort"), "true".equals(p.get("desc")), "tr_norm(p.name), p.id");
        List<ProductController.ProductDto> rows = full.bind(jdbc.sql("select p.id, p.sku, p.name, p.type_id, p.unit, p.sale_price, p.vat_rate, p.stock_qty, p.avg_cost, p.min_stock, p.max_stock, p.active, " + WARN + ", " + LOW
                + ", p.accounting_code, " + here + ", p.tracked" + FROM + full.sql() + " order by " + order + " limit :limit offset :offset")).param("limit", Paging.size(size)).param("offset", Paging.offset(page, size))
                .query((rs, n) -> new ProductController.ProductDto(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getObject(4, Long.class), rs.getString(5), rs.getBigDecimal(6), rs.getInt(7), rs.getBigDecimal(8),
                        rs.getBigDecimal(9), rs.getBigDecimal(10), rs.getBigDecimal(11), rs.getBoolean(12), rs.getBigDecimal(13), rs.getBoolean(14), rs.getString(15), rs.getBigDecimal(16), rs.getBoolean(17)).costFor(cost)).list();
        Paging.Where count = full.copy();
        long total = count.bind(jdbc.sql("select count(*)" + FROM + full.sql())).query(Long.class).single();
        Map<String, Object> facets = new LinkedHashMap<>();
        if (!Paging.first(page)) return new Paging.Page<>(rows, total, facets);
        // Üstteki özet bütün ürünler üzerinden, süzgeç sayıları arama ve tür uygulanmış ürünler üzerindendir
        facets.put("stats", jdbc.sql("select coalesce(sum(p.stock_qty * p.avg_cost), 0), count(*) filter (where p.active), count(*) filter (where p.active and " + LOW + "), count(*) filter (where p.active and p.stock_qty = 0)" + FROM)
                .param("warn", settings.get().lowStockDefault()).query((rs, n) -> Map.of("value", cost ? rs.getBigDecimal(1) : java.math.BigDecimal.ZERO, "active", rs.getLong(2), "low", rs.getLong(3), "out", rs.getLong(4))).single());
        facets.put("counts", base.bind(jdbc.sql("select count(*) filter (where p.active and " + LOW + "), count(*) filter (where p.active and p.stock_qty = 0)" + FROM + base.sql()))
                .query((rs, n) -> Map.of("azalan", rs.getLong(1), "biten", rs.getLong(2))).single());
        if (byType) facets.put("groups", Paging.groups(jdbc, FROM, full, "p.type_id"));
        return new Paging.Page<>(rows, total, facets);
    }

    private static boolean has(Map<String, String> p, String key) {
        return p.get(key) != null && !p.get(key).isBlank();
    }
}
