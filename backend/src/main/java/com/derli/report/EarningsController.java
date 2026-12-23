package com.derli.report;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;

/**
 * Kazanç: kesilen faturaların KDV hariç tutarı - satılan ve serviste kullanılan ürünün maliyeti - giderler.
 * Ücretsiz (garanti/sözleşme) takılan parçanın maliyeti de düşülür. Maaşlar gider olarak girilmedikçe hesaba katılmaz.
 */
@RestController
@RequestMapping("/api/reports")
@RequiredArgsConstructor
public class EarningsController {
    private final JdbcClient jdbc;

    public record Month(String month, BigDecimal income, BigDecimal cost, BigDecimal expense, BigDecimal profit) {}
    public record Share(String name, BigDecimal income, BigDecimal cost, BigDecimal profit) {}
    public record Earnings(List<Month> months, List<Share> sources, List<Share> customers, List<Share> products, List<Share> expenses) {}

    /** Her satır: tarih, kaynak, müşteri, ürün, gelir, maliyet. Gelir: kesilmiş faturalar ve faturasız tamamlanan satışlar (KDV hariç). */
    private static final String MOVES = """
            with m as (
              select i.issue_date as day, i.source, i.customer_id, l.product_id, l.net as income, case when l.moves_stock then l.qty * coalesce(l.unit_cost, 0) else 0 end as cost
              from invoice_line l join invoice i on i.id = l.invoice_id where i.status = 'ISSUED'
              union all
              -- Cari satış olarak tamamlanan satış da gelirdir (KDV'siz tutarıyla); servis kaydından gelen faturasız iş "servis" kaynağında sayılır.
              -- Parça maliyeti servis kaydından ayrıca geldiği için kaynaklı satışta maliyet yeniden yazılmaz
              select o.order_date, coalesce(o.source_kind, 'SALE'), o.customer_id, l.product_id, l.net,
                     case when o.moved_stock and o.source_kind is null then l.qty * coalesce(l.unit_cost, 0) else 0 end
              from sale_order_line l join sale_order o on o.id = l.order_id where o.status = 'DONE'
              union all
              select cast(t.completed_at as date), 'SERVICE', t.customer_id, tp.product_id, 0, tp.qty * tp.unit_cost from ticket_part tp join ticket t on t.id = tp.ticket_id where t.status = 'COMPLETED'
            )
            """;

    @GetMapping("/earnings")
    Earnings earnings(@RequestParam @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) LocalDate from,
                      @RequestParam @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) LocalDate to) {
        if (to.isBefore(from) || from.plusYears(6).isBefore(to)) throw com.derli.common.ApiException.rule("Tarih aralığı en fazla 6 yıl olabilir");
        List<Month> months = jdbc.sql(MOVES + """
                , e as (select p.doc_date as day, l.net from purchase_line l join purchase p on p.id = l.purchase_id where p.status = 'POSTED' and l.use_kind in ('CONSUME','JOB')),
                g as (select date_trunc('month', x) as mo from generate_series(date_trunc('month', cast(:from as date)), cast(:to as date), interval '1 month') x)
                select to_char(g.mo, 'YYYY-MM') as month, x.income, x.cost, y.expense, x.income - x.cost - y.expense as profit
                from g, lateral (select coalesce(round(sum(income), 2), 0) as income, coalesce(round(sum(cost), 2), 0) as cost from m where date_trunc('month', day) = g.mo and day between :from and :to) x,
                     lateral (select coalesce(sum(net), 0) as expense from e where date_trunc('month', day) = g.mo and day between :from and :to) y order by g.mo
                """).param("from", from).param("to", to).query(Month.class).list();
        return new Earnings(months, share(from, to, "source", ""), share(from, to, "c.title", "join customer c on c.id = m.customer_id"),
                share(from, to, "coalesce(p.name, 'İşçilik ve sözleşme')", "left join product p on p.id = m.product_id"),
                jdbc.sql("""
                        select coalesce(d.name, case when l.use_kind = 'JOB' then 'İş için alınanlar' else 'Birim kullanımı' end) as name, 0 as income, sum(l.net) as cost, -sum(l.net) as profit
                        from purchase_line l join purchase p on p.id = l.purchase_id left join definition d on d.id = l.expense_type_id
                        where p.status = 'POSTED' and l.use_kind in ('CONSUME','JOB') and p.doc_date between :from and :to group by 1 order by 3 desc
                        """).param("from", from).param("to", to).query(Share.class).list());
    }

    private List<Share> share(LocalDate from, LocalDate to, String by, String join) {
        return jdbc.sql(MOVES + " select " + by + " as name, round(sum(income), 2) as income, round(sum(cost), 2) as cost, round(sum(income - cost), 2) as profit from m " + join
                + " where day between :from and :to group by 1 order by 4 desc limit 12").param("from", from).param("to", to).query(Share.class).list();
    }
}
