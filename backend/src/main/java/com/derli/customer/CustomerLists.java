package com.derli.customer;

import com.derli.common.Paging;
import java.math.BigDecimal;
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
 * Müşterilerin sayfalı listesi. Bakiye ve vadesi geçen borç cariden hesaplanıp sorguya geçici tablo olarak verilir;
 * "borçlu" ve "vadesi geçen" süzgeçleri ile bakiyeye göre sıralama da böylece sunucuda yapılır.
 */
@RestController
@RequestMapping("/api/customers")
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CustomerLists {
    private static final String FROM = " from customer c left join (select cast(x.id as bigint) as id, cast(x.balance as numeric) as balance, cast(x.overdue as numeric) as overdue "
            + "from unnest(string_to_array(:bIds, ','), string_to_array(:bBalances, ','), string_to_array(:bOverdues, ',')) as x(id, balance, overdue)) b on b.id = c.id "
            + "left join firm_group fg on fg.id = c.firm_group_id left join customer ref on ref.id = c.referrer_id left join person wp on wp.id = c.won_by_id "
            // Son hareket: müşterinin carisindeki en yeni borç ya da tahsilat; borcun ne kadar zamandır durduğunu gösterir
            + "left join (select customer_id, max(entry_date) as last_move from ledger_entry group by customer_id) lm on lm.customer_id = c.id";
    /**
     * Borcun yaşı: borçlu müşterinin son hareketinden (carideki en yeni borç ya da tahsilat) bugüne geçen süre. Dilimler sabit değildir:
     * sınırları firma Ayarlar > Müşteriler'den yazar (app_settings.aging_months, varsayılan 3, 12, 36 ay). Hazır dilimlerin dışında
     * son hareketin tarih aralığıyla da süzülür (sonFrom, sonTo).
     */
    public record Bucket(String key, String label, String sql) {}

    private List<Bucket> buckets() {
        List<Integer> m = java.util.Arrays.stream(settings.get().agingMonths().split(",")).map(x -> Integer.parseInt(x.trim())).toList();
        List<Bucket> out = new java.util.ArrayList<>();
        java.util.function.IntFunction<String> since = n -> "lm.last_move >= current_date - interval '" + n + " months'";
        out.add(new Bucket("y" + m.get(0), "Son " + span(m.get(0)) + " içinde hareketi var", since.apply(m.get(0))));
        for (int i = 1; i < m.size(); i++)
            out.add(new Bucket("y" + m.get(i), span(m.get(i - 1)) + " - " + span(m.get(i)) + " arası hareketsiz", "not (" + since.apply(m.get(i - 1)) + ") and " + since.apply(m.get(i))));
        int last = m.get(m.size() - 1);
        out.add(new Bucket("y" + last + "+", span(last) + "dan uzun süredir hareketsiz", "not (" + since.apply(last) + ")"));
        return out;
    }

    /** 3 → "3 ay", 12 → "1 yıl", 18 → "18 ay". */
    private static String span(int months) {
        return months % 12 == 0 ? months / 12 + " yıl" : months + " ay";
    }
    private static final String REFERRER = "coalesce(ref.title, c.referrer_name)";
    private static final Map<String, String> SORT = Map.of("title", "tr_norm(c.title)", "city", "tr_norm(c.city)", "firm", "tr_norm(fg.name)", "type", "c.group_id", "source", "c.source_id",
            "overdue", "coalesce(b.overdue, 0)", "balance", "coalesce(b.balance, 0)", "last", "lm.last_move");
    private static final Map<String, String[]> GROUP = Map.of("sehir", new String[] {"c.city", "tr_norm(c.city)"}, "tur", new String[] {"c.group_id", "(select d.name from definition d where d.id = c.group_id)"},
            "firma", new String[] {"c.firm_group_id", "tr_norm(fg.name)"}, "edinme", new String[] {"c.source_id", "(select d.sort from definition d where d.id = c.source_id)"},
            "referans", new String[] {REFERRER, "tr_norm(" + REFERRER + ")"}, "personel", new String[] {"c.won_by_id", "wp.name"});

    private final JdbcClient jdbc;
    private final Balances balances;
    private final com.derli.security.Access access;
    private final com.derli.settings.SettingsController settings;

    @GetMapping("/page")
    Paging.Page<CustomerController.CustomerDto> page(@RequestParam Map<String, String> p, @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        // "Hesap hareketlerini görür" izni olmayan bakiyeyi görmez: liste bakiyesiz kurulur, borca göre süzgeç ve toplam sıfır gelir
        java.util.Collection<Balances.Balance> all = access.has("musteri.cari") ? balances.all().values() : java.util.List.of();
        Paging.Where base = new Paging.Where().param("bIds", all.stream().map(b -> String.valueOf(b.customerId())).collect(Collectors.joining(",")))
                .param("bBalances", all.stream().map(b -> b.balance().toPlainString()).collect(Collectors.joining(","))).param("bOverdues", all.stream().map(b -> b.overdue().toPlainString()).collect(Collectors.joining(",")));
        if (has(p, "q")) base.and(Paging.search("c.search", "fg.search"), "q", p.get("q").trim());
        if (has(p, "type")) base.and("c.group_id = :type", "type", Long.parseLong(p.get("type")));
        if (has(p, "firm")) base.and("c.firm_group_id = :firm", "firm", Long.parseLong(p.get("firm")));
        if (has(p, "source")) base.and("c.source_id = :source", "source", Long.parseLong(p.get("source")));
        Paging.extra(base, p, "c.id");
        Paging.Where full = base.copy();
        // Borcun yaşı yalnızca borçlu müşterilerde anlamlıdır
        List<Bucket> buckets = buckets();
        buckets.stream().filter(x -> x.key().equals(p.get("yas"))).findFirst().ifPresent(x -> full.and("coalesce(b.balance, 0) > 0 and " + x.sql()));
        if (has(p, "sonFrom")) full.and("lm.last_move >= :sonFrom", "sonFrom", java.time.LocalDate.parse(p.get("sonFrom")));
        if (has(p, "sonTo")) full.and("lm.last_move <= :sonTo", "sonTo", java.time.LocalDate.parse(p.get("sonTo")));
        if (has(p, "minBorc")) full.and("coalesce(b.balance, 0) >= :minBorc", "minBorc", new BigDecimal(p.get("minBorc")));
        switch (p.getOrDefault("f", "tumu")) {
            case "borclu" -> full.and("coalesce(b.balance, 0) > 0");
            case "gecikmis" -> full.and("coalesce(b.overdue, 0) > 0");
            case "pasif" -> full.and("not c.active");
            case "hepsi" -> { } // pasifler dahil (firma grubunun sayfası)
            default -> full.and("c.active");
        }
        String groupKey = p.get("group");
        String[] group = groupKey == null ? null : GROUP.get(groupKey);
        String extraGroup = Paging.extraExpr(groupKey, "c.id");
        String order = (group != null ? group[1] + " nulls last, " : extraGroup != null ? extraGroup + " nulls last, " : "") + Paging.order(SORT, p.get("sort"), "true".equals(p.get("desc")), "tr_norm(c.title), c.id");
        List<CustomerController.CustomerDto> rows = full.bind(jdbc.sql("""
                select c.id, c.title, c.tax_no, c.tax_office, c.phone, c.email, c.city, c.address, c.note, c.withholding_code, c.payment_days, c.credit_limit, c.group_id, c.district, c.accounting_code, c.active,
                       coalesce(b.balance, 0), coalesce(b.overdue, 0), c.firm_group_id, fg.name, c.source_id, c.referrer_id, %s, c.won_by_id, wp.name, c.alias, lm.last_move
                """.formatted(REFERRER) + FROM + full.sql() + " order by " + order + " limit :limit offset :offset")).param("limit", Paging.size(size)).param("offset", Paging.offset(page, size))
                .query((rs, n) -> new CustomerController.CustomerDto(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9), rs.getString(10),
                        rs.getInt(11), rs.getBigDecimal(12), rs.getObject(13, Long.class), rs.getString(14), rs.getString(15), rs.getBoolean(16), rs.getBigDecimal(17), rs.getBigDecimal(18), rs.getObject(19, Long.class), rs.getString(20),
                        rs.getObject(21, Long.class), rs.getObject(22, Long.class), rs.getString(23), rs.getObject(24, Long.class), rs.getString(25), rs.getString(26), rs.getObject(27, java.time.LocalDate.class))).list();
        long total = full.bind(jdbc.sql("select count(*)" + FROM + full.sql())).query(Long.class).single();
        Map<String, Object> facets = new LinkedHashMap<>();
        facets.put("extra", Paging.extraValues(jdbc, "CUSTOMER", rows.stream().map(CustomerController.CustomerDto::id).toList()));
        if (!Paging.first(page)) return new Paging.Page<>(rows, total, facets);
        facets.put("counts", base.bind(jdbc.sql("select count(*) filter (where coalesce(b.balance, 0) > 0), count(*) filter (where coalesce(b.overdue, 0) > 0)" + FROM + base.sql()))
                .query((rs, n) -> Map.of("borclu", rs.getLong(1), "gecikmis", rs.getLong(2))).single());
        facets.put("ages", ages(base, buckets));
        // Şeridin sağındaki toplamlar: süzülmüş listenin bakiye ve vadesi geçen toplamı
        facets.put("sums", full.bind(jdbc.sql("select coalesce(sum(b.balance), 0), coalesce(sum(b.overdue), 0)" + FROM + full.sql())).query((rs, n) -> Map.of("balance", rs.getBigDecimal(1), "overdue", rs.getBigDecimal(2))).single());
        if (group != null) facets.put("groups", Paging.groups(jdbc, FROM, full, group[0]));
        else if (extraGroup != null) facets.put("groups", Paging.groups(jdbc, FROM, full, extraGroup));
        return new Paging.Page<>(rows, total, facets);
    }

    /** Borcun yaşına göre borçlu müşteri sayısı ve borç toplamı. */
    public record Age(String key, String label, long count, BigDecimal amount) {}

    private List<Age> ages(Paging.Where where, List<Bucket> buckets) {
        String cols = buckets.stream().map(k -> "count(*) filter (where " + k.sql() + "), coalesce(sum(b.balance) filter (where " + k.sql() + "), 0)").collect(Collectors.joining(", "));
        Paging.Where owing = where.copy().and("coalesce(b.balance, 0) > 0");
        return owing.bind(jdbc.sql("select " + cols + FROM + owing.sql())).query((rs, n) -> {
            List<Age> out = new java.util.ArrayList<>();
            for (int i = 0; i < buckets.size(); i++) out.add(new Age(buckets.get(i).key(), buckets.get(i).label(), rs.getLong(i * 2 + 1), rs.getBigDecimal(i * 2 + 2)));
            return out;
        }).single();
    }

    /** Alacakların yaşı: bütün borçlu müşteriler, son hareketlerine göre dört dilimde. Finans ekranındaki özet kutusu bunu kullanır. */
    @GetMapping("/aging")
    List<Age> aging() {
        // "Hesap hareketlerini görür" izni olmayan bakiyeyi görmez: liste bakiyesiz kurulur, borca göre süzgeç ve toplam sıfır gelir
        java.util.Collection<Balances.Balance> all = access.has("musteri.cari") ? balances.all().values() : java.util.List.of();
        return ages(new Paging.Where().param("bIds", all.stream().map(b -> String.valueOf(b.customerId())).collect(Collectors.joining(",")))
                .param("bBalances", all.stream().map(b -> b.balance().toPlainString()).collect(Collectors.joining(","))).param("bOverdues", all.stream().map(b -> b.overdue().toPlainString()).collect(Collectors.joining(","))), buckets());
    }

    public record Month(String month, BigDecimal given, BigDecimal paid) {}
    public record Top(String name, BigDecimal qty, String unit, BigDecimal amount, java.time.LocalDate last) {}
    /** counts: sekme başlıklarındaki sayılar. */
    public record Summary(BigDecimal boughtThisYear, long openTickets, List<Month> flow, List<Top> top, Map<String, Long> counts) {}

    /**
     * Müşteri sayfasının özeti: yılın alışverişi, açık servis sayısı, son 12 ayın borç ve ödeme grafiği, en çok aldıkları ve sekme sayıları.
     * Sayfa açılırken hareketlerin, faturaların, servislerin ve cihazların tamamı indirilmez; o listeler sekmesi açılınca istenir.
     */
    @GetMapping("/{id}/summary")
    Summary summary(@org.springframework.web.bind.annotation.PathVariable Long id) {
        // Verilenler: kesilmiş fatura satırları ve faturasız tamamlanan satışların kalemleri (servis kaydından gelen faturasız iş dahil), KDV hariç
        String given = """
                (select i.issue_date as day, i.source, l.description, l.qty, l.unit, l.net from invoice_line l join invoice i on i.id = l.invoice_id where i.customer_id = :c and i.status = 'ISSUED'
                 union all
                 select o.order_date, coalesce(o.source_kind, 'SALE'), l.description, l.qty, l.unit, l.net from sale_order_line l join sale_order o on o.id = l.order_id where o.customer_id = :c and o.status = 'DONE') g
                """;
        BigDecimal bought = jdbc.sql("select coalesce(sum(g.net), 0) from " + given + " where extract(year from g.day) = extract(year from current_date)").param("c", id).query(BigDecimal.class).single();
        // Borç ve ödeme akışı cari bilgisidir
        List<Month> flow = !access.has("musteri.cari") ? List.of() : jdbc.sql("""
                select to_char(m, 'YYYY-MM') as month,
                       greatest(0, coalesce(sum(l.debit) filter (where l.type in ('INVOICE','SALE','SERVICE','CARRY')), 0) - coalesce(sum(l.credit) filter (where l.type in ('INVOICE_CANCEL','SALE_CANCEL','SERVICE_CANCEL')), 0)) as given,
                       greatest(0, coalesce(sum(l.credit) filter (where l.type in ('PAYMENT','CHEQUE','CARRY')), 0) - coalesce(sum(l.debit) filter (where l.type in ('CHEQUE_RETURN','PAYMENT_CANCEL','REFUND')), 0)) as paid
                from generate_series(date_trunc('month', current_date) - interval '11 months', date_trunc('month', current_date), interval '1 month') m
                left join ledger_entry l on l.customer_id = :c and date_trunc('month', l.entry_date) = m group by m order by m
                """).param("c", id).query(Month.class).list();
        List<Top> top = jdbc.sql("select case when g.description like 'Servis işçiliği%' then 'Servis işçiliği' else g.description end as name, sum(g.qty) as qty, max(g.unit) as unit, sum(g.net) as amount, max(g.day) as last from "
                + given + " where g.source <> 'CONTRACT' group by 1 order by 4 desc limit 6").param("c", id).query(Top.class).list();
        Map<String, Long> counts = jdbc.sql("""
                select (select count(*) from invoice_line l join invoice i on i.id = l.invoice_id where i.customer_id = :c and i.status = 'ISSUED')
                     + (select count(*) from sale_order_line l join sale_order o on o.id = l.order_id where o.customer_id = :c and o.status = 'DONE' and o.source_kind is null)
                     + (select count(*) from ticket_part tp join ticket t on t.id = tp.ticket_id where t.customer_id = :c and t.status = 'COMPLETED' and t.parts_covered),
                       (select count(*) from ledger_entry where customer_id = :c and type in ('PAYMENT','CHEQUE')), (select count(*) from invoice where customer_id = :c),
                       (select count(*) from ticket where customer_id = :c), (select count(*) from device where customer_id = :c),
                       (select count(*) from ticket where customer_id = :c and status not in ('COMPLETED','CANCELLED'))
                """).param("c", id).query((rs, n) -> Map.of("given", rs.getLong(1), "received", rs.getLong(2), "invoices", rs.getLong(3), "tickets", rs.getLong(4), "devices", rs.getLong(5), "openTickets", rs.getLong(6))).single();
        return new Summary(bought, counts.get("openTickets"), flow, top, counts);
    }

    public record SourceCount(Long sourceId, long count) {}

    /** Ana ekrandaki pasta: etkin müşterilerin edinme şekline göre sayısı. */
    @GetMapping("/by-source")
    List<SourceCount> bySource() {
        return jdbc.sql("select source_id, count(*) as count from customer where active group by source_id").query(SourceCount.class).list();
    }

    private static boolean has(Map<String, String> p, String key) {
        return p.get(key) != null && !p.get(key).isBlank();
    }
}
