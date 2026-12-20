package com.derli.device;

import com.derli.common.Paging;
import java.time.LocalDate;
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

/** Müşteri cihazlarının sayfalı listesi. */
@RestController
@RequestMapping("/api/devices")
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DeviceLists {
    private static final String FROM = " from device d join customer c on c.id = d.customer_id left join customer_site cs on cs.id = d.site_id left join sale_order so on so.id = d.sale_id";
    /** Cihaz nereden: SOLD, OTHER, RENTED, RETURNED ya da boş (belirtilmemiş). */
    private static final String WHERE = "case when d.ownership = 'CUSTOMER' then coalesce(d.origin, '') else d.ownership end";
    private static final String NAME = "tr_norm(d.brand || ' ' || d.model)";
    private static final Map<String, String> SORT = Map.of("device", NAME, "serial", "d.serial_no", "customer", "tr_norm(c.title)", "site", "tr_norm(cs.name)", "where", WHERE,
            "maintenance", "d.next_maintenance_on", "warranty", "d.warranty_until");
    private static final Map<String, String[]> GROUP = Map.of("nereden", new String[] {WHERE, WHERE}, "musteri", new String[] {"d.customer_id", "tr_norm(c.title)"}, "marka", new String[] {"d.brand", "tr_norm(d.brand)"},
            "satici", new String[] {"d.bought_from", "tr_norm(d.bought_from)"});

    private final JdbcClient jdbc;

    @GetMapping("/page")
    Paging.Page<DeviceController.DeviceDto> page(@RequestParam Map<String, String> p, @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        Paging.Where w = new Paging.Where();
        if (has(p, "q")) w.and(Paging.search("d.search", "c.search", "cs.search"), "q", p.get("q").trim());
        if (has(p, "customerId")) w.and("d.customer_id = :customer", "customer", Long.parseLong(p.get("customerId")));
        if (has(p, "firmGroupId")) w.and("c.firm_group_id = :firm", "firm", Long.parseLong(p.get("firmGroupId")));
        // Stoktaki bir ürünün kirada olan cihazları (ürün sayfası)
        if (has(p, "productId")) w.and("d.product_id = :product", "product", Long.parseLong(p.get("productId")));
        String f = p.getOrDefault("f", "");
        w.and(f.equals("pasif") ? "not d.active" : "d.active");
        if (f.equals("garanti")) w.and("d.warranty_until >= current_date");
        if (f.equals("bakim")) w.and("d.next_maintenance_on <= current_date");
        // "NONE": nereden olduğu belirtilmemiş cihazlar
        if (has(p, "where")) w.and(WHERE + " = :where", "where", p.get("where").equals("NONE") ? "" : p.get("where"));
        Paging.extra(w, p, "d.id");
        String groupKey = p.get("group");
        String[] group = groupKey == null ? null : GROUP.get(groupKey);
        String extraGroup = Paging.extraExpr(groupKey, "d.id");
        String order = (group != null ? group[1] + " nulls last, " : extraGroup != null ? extraGroup + " nulls last, " : "") + Paging.order(SORT, p.get("sort"), "true".equals(p.get("desc")), "tr_norm(c.title), d.id");
        List<DeviceController.DeviceDto> rows = w.bind(jdbc.sql("""
                select d.id, c.id, c.title, d.brand, d.model, d.serial_no, d.color, d.location, d.warranty_until, d.maintenance_months, d.next_maintenance_on, d.active, d.ownership, d.product_id,
                       d.site_id, cs.name, d.origin, d.bought_from, d.sale_id, so.no
                """ + FROM + w.sql() + " order by " + order + " limit :limit offset :offset")).param("limit", Paging.size(size)).param("offset", Paging.offset(page, size))
                .query((rs, n) -> new DeviceController.DeviceDto(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getBoolean(7), rs.getString(8), rs.getObject(9, LocalDate.class),
                        rs.getObject(10, Integer.class), rs.getObject(11, LocalDate.class), rs.getBoolean(12), rs.getString(13), rs.getObject(14, Long.class), rs.getObject(15, Long.class), rs.getString(16), rs.getString(17),
                        rs.getString(18), rs.getObject(19, Long.class), rs.getString(20))).list();
        long total = w.bind(jdbc.sql("select count(*)" + FROM + w.sql())).query(Long.class).single();
        Map<String, Object> facets = new LinkedHashMap<>();
        facets.put("extra", Paging.extraValues(jdbc, "DEVICE", rows.stream().map(DeviceController.DeviceDto::id).toList()));
        if (!Paging.first(page)) return new Paging.Page<>(rows, total, facets);
        if (group != null) facets.put("groups", Paging.groups(jdbc, FROM, w, group[0]));
        else if (extraGroup != null) facets.put("groups", Paging.groups(jdbc, FROM, w, extraGroup));
        return new Paging.Page<>(rows, total, facets);
    }

    private static boolean has(Map<String, String> p, String key) {
        return p.get(key) != null && !p.get(key).isBlank();
    }
}
