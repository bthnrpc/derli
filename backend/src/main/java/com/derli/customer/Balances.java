package com.derli.customer;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Bakiye ve gecikmiş alacak. Tahsilat en eski borçtan düşülür sayılır:
 * gecikmiş = bakiye - vadesi henüz gelmemiş faturalar (eksiye düşmez).
 */
@Component
@RequiredArgsConstructor
public class Balances {
    public static final Balance ZERO = new Balance(0L, BigDecimal.ZERO, BigDecimal.ZERO);
    private static final String SQL_ALL = "select l.customer_id, sum(l.debit - l.credit) as balance, cast(0 as numeric) as overdue from ledger_entry l where :id = 0 group by l.customer_id";
    private static final String SQL_ONE = "select l.customer_id, sum(l.debit - l.credit) as balance, cast(0 as numeric) as overdue from ledger_entry l where l.customer_id = :id group by l.customer_id";
    private final JdbcClient jdbc;

    public record Balance(Long customerId, BigDecimal balance, BigDecimal overdue) {}

    public Map<Long, Balance> all() {
        return query(0L);
    }

    public Balance of(Long customerId) {
        return query(customerId).getOrDefault(customerId, ZERO);
    }

    /**
     * Belge başına kalan borç: faturalar, faturasız tamamlanan satışlar ve faturasız kapatılan servis kayıtları.
     * notDue: müşteri başına, vadesi henüz gelmemiş belgelerin kalan borcu.
     */
    public record Opens(Map<Long, BigDecimal> invoices, Map<Long, BigDecimal> sales, Map<Long, BigDecimal> tickets, Map<Long, BigDecimal> notDue) {}

    public Map<Long, BigDecimal> openByInvoice() {
        return open().invoices();
    }

    /** Tek müşterinin faturalarında kalan borç; customerId 0 ise bütün müşteriler. */
    public Map<Long, BigDecimal> openByInvoice(long customerId) {
        return open(customerId).invoices();
    }

    /**
     * Kalan borcun belgelere dağılımı. Belgeye bağlı tahsilat önce o belgeyi kapatır (satışa bağlıysa ve satış faturalandıysa faturasını,
     * servis kaydına bağlıysa ve kayıt faturalandıysa faturasını). Bağlı olmayan tahsilat en eski belgeden başlayarak düşülür.
     * Dağılımın toplamı her zaman müşterinin bakiyesine eşittir. Faturasız işte KDV olmaz: satışın ve servisin borcu KDV'siz tutardır.
     * Cari servis olarak kapatılan servisin borcu kaynağı servis olan satıştadır; servis kaydına bağlı tahsilat o satışı kapatır. Satışı olmayan eski
     * faturasız servis kayıtları kendi belgesiyle sayılmaya devam eder.
     */
    /** Belgenin numarası; belge bu müşterinin değilse hata. Tahsilat ve çek bir belgeye bağlanırken kullanılır. */
    public String documentNo(long customerId, String kind, long id) {
        String sql = switch (kind) {
            case "INVOICE" -> "select coalesce(no, 'Taslak') from invoice where id = :i and customer_id = :c";
            case "SALE" -> "select no from sale_order where id = :i and customer_id = :c";
            case "TICKET" -> "select no from ticket where id = :i and customer_id = :c";
            default -> throw com.derli.common.ApiException.rule("Belge türü geçersiz");
        };
        return jdbc.sql(sql).param("i", id).param("c", customerId).query(String.class).optional().orElseThrow(() -> com.derli.common.ApiException.rule("Seçilen belge bu müşteriye ait değil"));
    }

    public Opens open() {
        return open(0);
    }

    /**
     * customerId verilirse yalnızca o müşterinin belgeleri ve hareketleri okunur. Tek müşterinin sayfası, faturası ya da satışı açılırken
     * bütün müşterilerin bütün belgelerini taramak veri büyüdükçe her ekranı yavaşlatıyordu; 0 yalnızca liste ve özet ekranları içindir.
     */
    public Opens open(long customerId) {
        record Doc(String kind, Long id, Long customerId, BigDecimal amount, LocalDate day, LocalDate due) {}
        record Paid(String kind, Long id, BigDecimal amount) {}
        // Koşul sorguya yazıyla eklenir (sayı olduğu için güvenli): "(:c = 0 or ...)" biçimi dizini kullandırmaz
        // Bütün müşteriler sorulduğunda borcu kalmamış müşterilerin belgeleri hiç okunmaz: bakiyesi sıfır ya da alacaklı olanın bütün belgeleri kapalıdır
        String only = customerId == 0 ? " and customer_id in (select customer_id from ledger_entry group by customer_id having sum(debit - credit) > 0)" : " and customer_id = " + customerId;
        String onlyL = customerId == 0 ? "" : " and l.customer_id = " + customerId;
        List<Doc> docs = jdbc.sql("""
                select 'INVOICE' as kind, id, customer_id, payable as amount, issue_date as day, due_date as due from invoice where status = 'ISSUED'%1$s
                union all
                select 'SALE', id, customer_id, net, order_date, order_date from sale_order where status = 'DONE'%1$s
                union all
                select 'TICKET', id, customer_id, unbilled_amount, unbilled_on, unbilled_on from ticket where closed_unbilled and unbilled_amount > 0
                  and not exists (select 1 from sale_order ss where ss.source_kind = 'SERVICE' and ss.source_id = ticket.id and ss.status = 'DONE')%1$s
                order by 5, 1, 2
                """.formatted(only)).query((rs, n) -> new Doc(rs.getString(1), rs.getLong(2), rs.getLong(3), rs.getBigDecimal(4), rs.getObject(5, LocalDate.class), rs.getObject(6, LocalDate.class))).list();
        Map<String, BigDecimal> linked = new HashMap<>();
        for (Paid p : jdbc.sql("""
                select case when l.link_kind = 'INVOICE' or i.id is not null or t.invoice_id is not null then 'INVOICE' when l.link_kind = 'SALE' or ts.id is not null then 'SALE' when l.link_kind = 'TICKET' then 'TICKET' end as kind,
                       case when l.link_kind = 'INVOICE' then l.link_id when i.id is not null then i.id when t.invoice_id is not null then t.invoice_id when ts.id is not null then ts.id else l.link_id end as id,
                       sum(l.credit - l.debit) as amount
                from ledger_entry l
                left join sale_order s on l.link_kind = 'SALE' and s.id = l.link_id
                left join invoice i on i.id = s.invoice_id and i.status = 'ISSUED'
                left join ticket t on l.link_kind = 'TICKET' and t.id = l.link_id
                left join sale_order ts on l.link_kind = 'TICKET' and ts.source_kind = 'SERVICE' and ts.source_id = l.link_id and ts.status = 'DONE'
                where l.link_kind is not null and l.type in ('PAYMENT', 'PAYMENT_CANCEL', 'CHEQUE', 'CHEQUE_RETURN', 'INVOICE_RETURN', 'INVOICE_RETURN_CANCEL')%s group by 1, 2
                """.formatted(onlyL)).query((rs, n) -> new Paid(rs.getString(1), rs.getObject(2, Long.class), rs.getBigDecimal(3))).list())
            if (p.kind() != null && p.id() != null && p.amount().signum() > 0) linked.merge(p.kind() + p.id(), p.amount(), BigDecimal::add);
        Map<Long, BigDecimal> balance = new HashMap<>();
        jdbc.sql("select customer_id, sum(debit - credit) from ledger_entry where true" + (customerId == 0 ? "" : only) + " group by customer_id").query((rs, n) -> balance.put(rs.getLong(1), rs.getBigDecimal(2))).list();
        Map<Long, List<Doc>> byCustomer = new java.util.LinkedHashMap<>();
        for (Doc d : docs) byCustomer.computeIfAbsent(d.customerId(), k -> new java.util.ArrayList<>()).add(d);
        Map<Long, BigDecimal> invoices = new HashMap<>(), sales = new HashMap<>(), tickets = new HashMap<>(), notDue = new HashMap<>();
        LocalDate today = LocalDate.now();
        for (var e : byCustomer.entrySet()) {
            List<Doc> list = e.getValue();
            BigDecimal total = list.stream().map(Doc::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
            // Ödenmiş toplam: belgelerin toplamından bakiye çıkınca kalan; bakiye belgelerden fazlaysa hiçbiri ödenmemiştir
            BigDecimal paid = total.subtract(balance.getOrDefault(e.getKey(), BigDecimal.ZERO)).max(BigDecimal.ZERO).min(total);
            BigDecimal[] left = new BigDecimal[list.size()];
            for (int i = 0; i < list.size(); i++) {
                Doc d = list.get(i);
                BigDecimal own = linked.getOrDefault(d.kind() + d.id(), BigDecimal.ZERO).min(d.amount()).min(paid);
                paid = paid.subtract(own);
                left[i] = d.amount().subtract(own);
            }
            for (int i = 0; i < list.size(); i++) {
                BigDecimal take = left[i].min(paid);
                paid = paid.subtract(take);
                BigDecimal open = left[i].subtract(take);
                (list.get(i).kind().equals("INVOICE") ? invoices : list.get(i).kind().equals("SALE") ? sales : tickets).put(list.get(i).id(), open);
                if (list.get(i).due() != null && !list.get(i).due().isBefore(today)) notDue.merge(e.getKey(), open, BigDecimal::add);
            }
        }
        // Cari servis olarak kapatılan servisin borcunu satışı taşır (para satıştan yürür); servis kaydına bakan yerler için aynı kalan borç kayda da yazılır.
        // sales ve tickets birlikte toplanmaz: kaynaklı satış ile servis kaydı aynı borçtur
        jdbc.sql("select id, source_id from sale_order where status = 'DONE' and source_kind = 'SERVICE'" + only).query((rs, n) -> {
            BigDecimal open = sales.get(rs.getLong(1));
            if (open != null) tickets.put(rs.getLong(2), open);
            return 0;
        }).list();
        return new Opens(invoices, sales, tickets, notDue);
    }

    private Map<Long, Balance> query(Long id) {
        Map<Long, BigDecimal> notDue = open(id).notDue();
        return jdbc.sql(id == 0 ? SQL_ALL : SQL_ONE).param("id", id).query(Balance.class).list().stream()
                .map(x -> new Balance(x.customerId(), x.balance(), x.balance().subtract(notDue.getOrDefault(x.customerId(), BigDecimal.ZERO)).max(BigDecimal.ZERO)))
                .collect(Collectors.toMap(Balance::customerId, Function.identity()));
    }
}
