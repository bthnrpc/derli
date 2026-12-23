package com.derli.sale;

import com.derli.common.BranchScope;
import com.derli.common.Paging;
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

/** Teklif ve satışların sayfalı listesi; aşama sayıları ve tutar özetleri sunucuda hesaplanır. */
@RestController
@RequestMapping("/api/sales")
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class SaleLists {
    private static final String FROM = " from sale_order o join customer c on c.id = o.customer_id left join invoice i on i.id = o.invoice_id left join customer_site cs on cs.id = o.site_id";
    /** Aşama: teklif, fatura bekliyor (satis), faturalandı, tamamlandı (fatura kesilmeyecek), iptal. */
    private static final String STAGE = "case when o.status = 'CANCELLED' then 'iptal' when o.status = 'DONE' then 'tamam' when o.status = 'QUOTE' then 'teklif' when o.invoice_id is not null and i.status <> 'CANCELLED' then 'faturali' else 'satis' end";
    /** Cari satış olarak tamamlanan satışta KDV olmaz: tutarı KDV'siz toplamdır. */
    private static final String AMOUNT = "case when o.status = 'DONE' then o.net else o.total end";
    private static final Map<String, String> SORT = Map.of("no", "o.no", "customer", "tr_norm(c.title)", "date", "o.order_date", "status", STAGE, "total", AMOUNT);

    private final JdbcClient jdbc;

    public record Stage(String key, long count, java.math.BigDecimal amount) {}

    @GetMapping("/page")
    Paging.Page<SaleService.Sale> page(@RequestParam Map<String, String> p, @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        Paging.Where base = new Paging.Where();
        if (!BranchScope.all()) base.and("o.branch_id in (:branches)", "branches", BranchScope.ids());
        if (has(p, "customerId")) base.and("o.customer_id = :customer", "customer", Long.parseLong(p.get("customerId")));
        if (has(p, "firmGroupId")) base.and("c.firm_group_id = :firm", "firm", Long.parseLong(p.get("firmGroupId")));
        if (has(p, "q")) base.and(Paging.search("o.search", "c.search", "i.search"), "q", p.get("q").trim());
        Paging.Where full = base.copy();
        String f = p.getOrDefault("f", "hepsi");
        if (f.equals("acik")) full.and("o.status <> 'CANCELLED'");
        else if (!f.equals("hepsi")) full.and(STAGE + " = :stage", "stage", f);
        List<SaleService.Sale> rows = full.bind(jdbc.sql("""
                select o.id, o.no, o.customer_id, c.title as customer_title, o.status, o.order_date, o.valid_until, o.note, o.moved_stock, o.net, o.vat, o.total,
                       o.invoice_id, i.no as invoice_no, i.status as invoice_status, o.created_by, o.branch_id, o.contract_id, o.site_id, cs.name as site_name, o.source_kind, o.source_id, o.source_no
                """ + FROM + full.sql() + " order by " + Paging.order(SORT, p.get("sort"), "true".equals(p.get("desc")), "o.order_date desc, o.id desc") + " limit :limit offset :offset"))
                .param("limit", Paging.size(size)).param("offset", Paging.offset(page, size)).query(SaleService.Sale.class).list();
        long total = full.bind(jdbc.sql("select count(*)" + FROM + full.sql())).query(Long.class).single();
        Map<String, Object> facets = new LinkedHashMap<>();
        if (!Paging.first(page)) return new Paging.Page<>(rows, total, facets);
        facets.put("stages", base.bind(jdbc.sql("select " + STAGE + " as key, count(*) as count, coalesce(sum(" + AMOUNT + "), 0) as amount" + FROM + base.sql() + " group by 1")).query(Stage.class).list());
        return new Paging.Page<>(rows, total, facets);
    }

    public record SaleOption(Long id, String no, Long customerId, java.time.LocalDate orderDate) {}

    /** Cihaz formunda "hangi satışla" seçimi için hafif liste: yalnızca numara, müşteri ve tarih; en yeni 5.000 satış. */
    @GetMapping("/options")
    List<SaleOption> options() {
        return jdbc.sql("select id, no, customer_id, order_date from sale_order where status in ('CONFIRMED','DONE') order by id desc limit 5000").query(SaleOption.class).list();
    }

    private static boolean has(Map<String, String> p, String key) {
        return p.get(key) != null && !p.get(key).isBlank();
    }
}
