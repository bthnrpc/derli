package com.derli.billing;

import com.derli.common.BranchScope;
import com.derli.common.Paging;
import com.derli.customer.Balances;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Faturaların sayfalı listesi. Kalan borç cariden hesaplandığı için (Balances) önce açık tutarlar çıkarılır, sorguya geçici tablo olarak verilir;
 * böylece "ödeme bekleyen", "geciken" süzgeçleri, kalan tutara göre sıralama ve özet toplamları da sunucuda yapılır.
 */
@RestController
@RequestMapping("/api/invoices")
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class InvoiceLists {
    /** o: açık tutarı olan faturalar (kimlik, kalan). */
    private static final String WITH = "with o as (select cast(x.id as bigint) as id, cast(x.amount as numeric) as open from unnest(string_to_array(:openIds, ','), string_to_array(:openAmounts, ',')) as x(id, amount))";
    private static final String FROM = " from invoice i join customer c on c.id = i.customer_id left join o on o.id = i.id and i.status = 'ISSUED'";
    private static final String OPEN = "coalesce(o.open, 0)";
    private static final Map<String, String> SORT = Map.of("no", "i.no", "customer", "tr_norm(c.title)", "source", "i.source", "date", "i.issue_date", "due", "i.due_date", "payable", "i.payable", "open", OPEN, "status", "i.status");
    private static final Map<String, String[]> GROUP = Map.of("musteri", new String[] {"i.customer_id", "tr_norm(c.title)"}, "kaynak", new String[] {"i.source", "i.source"});

    private final JdbcClient jdbc;
    private final Balances balances;

    @GetMapping("/page")
    Paging.Page<InvoiceController.InvoiceDto> page(@RequestParam Map<String, String> p, @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        long customerId = has(p, "customerId") ? Long.parseLong(p.get("customerId")) : 0;
        Map<Long, BigDecimal> open = balances.openByInvoice(customerId).entrySet().stream().filter(e -> e.getValue().signum() > 0).collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        Paging.Where base = new Paging.Where().param("openIds", open.keySet().stream().map(String::valueOf).collect(Collectors.joining(",")))
                .param("openAmounts", open.values().stream().map(BigDecimal::toPlainString).collect(Collectors.joining(",")));
        if (!BranchScope.all()) base.and("i.branch_id in (:branches)", "branches", BranchScope.ids());
        if (customerId != 0) base.and("i.customer_id = :customer", "customer", customerId);
        if (has(p, "firmGroupId")) base.and("c.firm_group_id = :firm", "firm", Long.parseLong(p.get("firmGroupId")));
        if (has(p, "q")) base.and(Paging.search("i.search", "c.search"), "q", p.get("q").trim());
        if (has(p, "source")) base.and("i.source = :source", "source", p.get("source"));
        // Taslakların tarihi yoktur; tarih süzgecinde de görünür kalırlar
        if (has(p, "from")) base.and("i.status = 'DRAFT' or i.issue_date >= :from", "from", LocalDate.parse(p.get("from")));
        if (has(p, "to")) base.and("i.status = 'DRAFT' or i.issue_date <= :to", "to", LocalDate.parse(p.get("to")));
        Paging.Where full = base.copy();
        switch (p.getOrDefault("f", "hepsi")) {
            case "acik" -> full.and(OPEN + " > 0");
            case "geciken" -> full.and(OPEN + " > 0 and i.due_date < current_date");
            case "odenen" -> full.and("i.status = 'ISSUED' and " + OPEN + " <= 0");
            case "taslak" -> full.and("i.status = 'DRAFT'");
            case "iptal" -> full.and("i.status = 'CANCELLED'");
            case "tum" -> { } // iptal edilenler dahil hepsi (müşteri sayfasındaki sekme)
            default -> full.and("i.status <> 'CANCELLED'");
        }
        String[] group = p.get("group") == null ? null : GROUP.get(p.get("group"));
        String order = (group == null ? "" : group[1] + " nulls last, ") + Paging.order(SORT, p.get("sort"), "true".equals(p.get("desc")), "i.id desc");
        List<InvoiceController.InvoiceDto> rows = full.bind(jdbc.sql(WITH + """
                 select i.id, i.no, c.id, c.title, c.tax_no, c.tax_office, c.address, i.status, i.source, i.source_ref, i.issue_date, i.due_date, i.withholding_code, i.withholding_tenths,
                        i.net, i.vat, i.withheld, i.payable, %s, i.branch_id
                """.formatted(OPEN) + FROM + full.sql() + " order by " + order + " limit :limit offset :offset")).param("limit", Paging.size(size)).param("offset", Paging.offset(page, size))
                .query((rs, n) -> new InvoiceController.InvoiceDto(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7), Invoice.Status.valueOf(rs.getString(8)),
                        Invoice.Source.valueOf(rs.getString(9)), rs.getString(10), rs.getObject(11, LocalDate.class), rs.getObject(12, LocalDate.class), rs.getString(13), rs.getInt(14), rs.getBigDecimal(15), rs.getBigDecimal(16),
                        rs.getBigDecimal(17), rs.getBigDecimal(18), rs.getBigDecimal(19), List.of(), rs.getObject(20, Long.class), null)).list();
        long total = full.bind(jdbc.sql(WITH + " select count(*)" + FROM + full.sql())).query(Long.class).single();

        Map<String, Object> facets = new LinkedHashMap<>();
        if (!Paging.first(page)) return new Paging.Page<>(rows, total, facets);
        // Özet kutuları ve süzgeç sayıları: arama, kaynak ve tarih uygulanmış, durum süzgeci uygulanmamış faturalar üzerinden
        facets.put("stats", base.bind(jdbc.sql(WITH + """
                 select coalesce(sum(i.payable) filter (where i.status = 'ISSUED'), 0) as issued, count(*) filter (where i.status = 'ISSUED') as issued_count, coalesce(sum(%1$s), 0) as open,
                        coalesce(sum(%1$s) filter (where i.due_date < current_date), 0) as overdue, count(*) filter (where %1$s > 0) as open_count,
                        count(*) filter (where %1$s > 0 and i.due_date < current_date) as overdue_count, count(*) filter (where i.status = 'DRAFT') as draft_count
                """.formatted(OPEN) + FROM + base.sql())).query((rs, n) -> Map.of("issued", rs.getBigDecimal(1), "issuedCount", rs.getLong(2), "open", rs.getBigDecimal(3), "overdue", rs.getBigDecimal(4),
                "openCount", rs.getLong(5), "overdueCount", rs.getLong(6), "draftCount", rs.getLong(7))).single());
        // Aylara ve kaynağa göre kesilen tutar (KDV hariç), son 24 ay
        List<Map<String, Object>> months = new ArrayList<>();
        base.bind(jdbc.sql(WITH + " select to_char(i.issue_date, 'YYYY-MM'), i.source, sum(i.net)" + FROM + base.copy().and("i.status = 'ISSUED' and i.issue_date >= current_date - interval '24 months'").sql() + " group by 1, 2 order by 1"))
                .query((rs, n) -> months.add(Map.of("month", rs.getString(1), "source", rs.getString(2), "net", rs.getBigDecimal(3)))).list();
        facets.put("months", months);
        if (group != null) facets.put("groups", Paging.groups(jdbc, WITH_PREFIX_FROM, full, group[0]));
        return new Paging.Page<>(rows, total, facets);
    }

    /** Grup sayımı "select ... from" kalıbını kendi kurar; geçici tablo tanımı bunun önüne geçemediği için alt sorgu olarak yazılır. */
    private static final String WITH_PREFIX_FROM = " from invoice i join customer c on c.id = i.customer_id left join (select cast(x.id as bigint) as id, cast(x.amount as numeric) as open "
            + "from unnest(string_to_array(:openIds, ','), string_to_array(:openAmounts, ',')) as x(id, amount)) o on o.id = i.id and i.status = 'ISSUED'";

    private static boolean has(Map<String, String> p, String key) {
        return p.get(key) != null && !p.get(key).isBlank();
    }
}
