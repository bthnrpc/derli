package com.derli.purchase;

import com.derli.common.BranchScope;
import com.derli.common.Paging;
import java.time.LocalDate;
import java.util.ArrayList;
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

/** Alış faturalarının sayfalı listesi. Kalan borç tedarikçi bakiyesinden hesaplanır: ödemeler en eski faturadan düşer. */
@RestController
@RequestMapping("/api/purchases")
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PurchaseLists {
    /** x: her faturanın kalan borcuyla birlikte satırı (PurchaseController.SELECT ile aynı hesap). */
    private static final String WITH = """
            with b as (select supplier_id, sum(credit - debit) as balance from supplier_entry group by supplier_id),
                 o as (select id, sum(total) over (partition by supplier_id order by doc_date desc, id desc) - total as newer from purchase where status = 'POSTED'),
                 x as (select p.id, p.no, p.supplier_id, s.title as supplier_title, p.status, p.doc_date, p.due_date, p.net, p.vat, p.total,
                              case when p.status = 'POSTED' then greatest(0, least(p.total, coalesce(b.balance, 0) - o.newer)) else 0 end as open_amount, p.note, p.created_by, p.branch_id,
                              p.search as p_search, s.search as s_search
                       from purchase p join supplier s on s.id = p.supplier_id left join b on b.supplier_id = p.supplier_id left join o on o.id = p.id)
            """;
    private static final Map<String, String> SORT = Map.of("no", "x.no", "supplier", "tr_norm(x.supplier_title)", "date", "x.doc_date", "due", "x.due_date", "total", "x.total", "open", "x.open_amount");

    private final JdbcClient jdbc;

    @GetMapping("/page")
    Paging.Page<PurchaseController.Purchase> page(@RequestParam Map<String, String> p, @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        Paging.Where base = new Paging.Where();
        if (!BranchScope.all()) base.and("x.branch_id in (:branches)", "branches", BranchScope.ids());
        if (has(p, "supplierId")) base.and("x.supplier_id = :supplier", "supplier", Long.parseLong(p.get("supplierId")));
        if (has(p, "q")) base.and(Paging.search("x.p_search", "x.s_search"), "q", p.get("q").trim());
        if (has(p, "from")) base.and("x.doc_date >= :from", "from", LocalDate.parse(p.get("from")));
        if (has(p, "to")) base.and("x.doc_date <= :to", "to", LocalDate.parse(p.get("to")));
        Paging.Where full = base.copy();
        switch (p.getOrDefault("f", "hepsi")) {
            case "odenecek" -> full.and("x.open_amount > 0");
            case "geciken" -> full.and("x.open_amount > 0 and x.due_date < current_date");
            case "iptal" -> full.and("x.status = 'CANCELLED'");
            case "tum" -> { } // iptal edilenler dahil (tedarikçi sayfası)
            default -> full.and("x.status = 'POSTED'");
        }
        List<PurchaseController.Purchase> rows = full.bind(jdbc.sql(WITH + " select x.id, x.no, x.supplier_id, x.supplier_title, x.status, x.doc_date, x.due_date, x.net, x.vat, x.total, x.open_amount, x.note, x.created_by, x.branch_id from x" + full.sql() + " order by " + Paging.order(SORT, p.get("sort"), "true".equals(p.get("desc")), "x.doc_date desc, x.id desc") + " limit :limit offset :offset"))
                .param("limit", Paging.size(size)).param("offset", Paging.offset(page, size)).query(PurchaseController.Purchase.class).list();
        long total = full.bind(jdbc.sql(WITH + " select count(*) from x" + full.sql())).query(Long.class).single();
        Map<String, Object> facets = new LinkedHashMap<>();
        if (!Paging.first(page)) return new Paging.Page<>(rows, total, facets);
        facets.put("stats", base.bind(jdbc.sql(WITH + """
                 select coalesce(sum(x.total) filter (where x.status = 'POSTED'), 0), count(*) filter (where x.status = 'POSTED'), coalesce(sum(x.open_amount), 0),
                        coalesce(sum(x.open_amount) filter (where x.due_date < current_date), 0), count(*) filter (where x.open_amount > 0), count(*) filter (where x.open_amount > 0 and x.due_date < current_date) from x
                """ + base.sql())).query((rs, n) -> Map.of("total", rs.getBigDecimal(1), "count", rs.getLong(2), "open", rs.getBigDecimal(3), "overdue", rs.getBigDecimal(4), "openCount", rs.getLong(5), "overdueCount", rs.getLong(6))).single());
        List<Map<String, Object>> months = new ArrayList<>();
        Paging.Where posted = base.copy().and("x.status = 'POSTED' and x.doc_date >= current_date - interval '18 months'");
        posted.bind(jdbc.sql(WITH + " select to_char(x.doc_date, 'YYYY-MM'), sum(x.net) from x" + posted.sql() + " group by 1 order by 1")).query((rs, n) -> months.add(Map.of("month", rs.getString(1), "net", rs.getBigDecimal(2)))).list();
        facets.put("months", months);
        return new Paging.Page<>(rows, total, facets);
    }

    private static boolean has(Map<String, String> p, String key) {
        return p.get(key) != null && !p.get(key).isBlank();
    }
}
