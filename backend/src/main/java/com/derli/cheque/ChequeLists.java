package com.derli.cheque;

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

/** Çek ve senetlerin sayfalı listesi; bekleyen, vadesi geçmiş ve karşılıksız toplamları sunucuda hesaplanır. */
@RestController
@RequestMapping("/api/cheques")
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ChequeLists {
    private static final String FROM = " from cheque q join customer c on c.id = q.customer_id";
    private static final String WAITING = "q.status in ('PORTFOLIO','DEPOSITED')";
    private static final Map<String, String> SORT = Map.of("customer", "tr_norm(c.title)", "due", "q.due_on", "amount", "q.amount", "status", "q.status");

    private final JdbcClient jdbc;

    @GetMapping("/page")
    Paging.Page<ChequeController.ChequeDto> page(@RequestParam Map<String, String> p, @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        Paging.Where base = new Paging.Where();
        if (!BranchScope.all()) base.and("q.branch_id in (:branches)", "branches", BranchScope.ids());
        if (has(p, "customerId")) base.and("q.customer_id = :customer", "customer", Long.parseLong(p.get("customerId")));
        if (has(p, "kind")) base.and("q.kind = :kind", "kind", p.get("kind"));
        if (has(p, "q")) base.and(Paging.search("c.search", "q.search"), "q", p.get("q").trim());
        Paging.Where full = base.copy();
        String f = p.getOrDefault("f", "hepsi");
        if (f.equals("bekleyen")) full.and(WAITING);
        else if (!f.equals("hepsi")) full.and("q.status = :status", "status", f);
        List<ChequeController.ChequeDto> rows = full.bind(jdbc.sql("select q.id, c.id, c.title, q.kind, q.serial_no, q.bank, q.drawer, q.amount, q.received_on, q.due_on, q.status, q.endorsed_to, q.note, q.branch_id" + FROM + full.sql()
                + " order by " + Paging.order(SORT, p.get("sort"), "true".equals(p.get("desc")), "q.due_on, q.id") + " limit :limit offset :offset")).param("limit", Paging.size(size)).param("offset", Paging.offset(page, size))
                .query((rs, n) -> { Cheque.Status status = Cheque.Status.valueOf(rs.getString(11)); return new ChequeController.ChequeDto(rs.getLong(1), rs.getLong(2), rs.getString(3), Cheque.Kind.valueOf(rs.getString(4)), rs.getString(5),
                        rs.getString(6), rs.getString(7), rs.getBigDecimal(8), rs.getObject(9, LocalDate.class), rs.getObject(10, LocalDate.class), status, rs.getString(12), rs.getString(13), status.next(), rs.getObject(14, Long.class)); }).list();
        long total = full.bind(jdbc.sql("select count(*)" + FROM + full.sql())).query(Long.class).single();
        Map<String, Object> facets = new LinkedHashMap<>();
        if (!Paging.first(page)) return new Paging.Page<>(rows, total, facets);
        facets.put("stats", base.bind(jdbc.sql("select coalesce(sum(q.amount) filter (where " + WAITING + "), 0), count(*) filter (where " + WAITING + "), coalesce(sum(q.amount) filter (where " + WAITING
                + " and q.due_on < current_date), 0), coalesce(sum(q.amount) filter (where q.status = 'BOUNCED'), 0)" + FROM + base.sql()))
                .query((rs, n) -> Map.of("waiting", rs.getBigDecimal(1), "waitingCount", rs.getLong(2), "overdue", rs.getBigDecimal(3), "bounced", rs.getBigDecimal(4))).single());
        List<Map<String, Object>> months = new ArrayList<>();
        Paging.Where waiting = base.copy().and(WAITING);
        waiting.bind(jdbc.sql("select to_char(q.due_on, 'YYYY-MM'), sum(q.amount)" + FROM + waiting.sql() + " group by 1 order by 1 limit 18")).query((rs, n) -> months.add(Map.of("month", rs.getString(1), "amount", rs.getBigDecimal(2)))).list();
        facets.put("months", months);
        return new Paging.Page<>(rows, total, facets);
    }

    private static boolean has(Map<String, String> p, String key) {
        return p.get(key) != null && !p.get(key).isBlank();
    }
}
