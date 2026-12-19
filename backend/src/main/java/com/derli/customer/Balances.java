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
    private static final String SQL = "select l.customer_id, sum(l.debit - l.credit) as balance, cast(0 as numeric) as overdue from ledger_entry l where (:id = 0 or l.customer_id = :id) group by l.customer_id";
    private final JdbcClient jdbc;

    public record Balance(Long customerId, BigDecimal balance, BigDecimal overdue) {}

    public Map<Long, Balance> all() {
        return query(0L);
    }

    public Balance of(Long customerId) {
        return query(customerId).getOrDefault(customerId, ZERO);
    }

    /** Belge başına kalan borç: faturalar ve faturasız tamamlanan satışlar. */
    /** notDue: müşteri başına, vadesi henüz gelmemiş belgelerin kalan borcu. */
    public record Opens(Map<Long, BigDecimal> invoices, Map<Long, BigDecimal> sales, Map<Long, BigDecimal> notDue) {}

    public Map<Long, BigDecimal> openByInvoice() {
        return open().invoices();
    }

    /**
     * Kalan borcun belgelere dağılımı. Belgeye bağlı tahsilat önce o belgeyi kapatır (satışa bağlıysa ve satış faturalandıysa faturasını,
     * servis kaydına bağlıysa ve kayıt faturalandıysa faturasını). Bağlı olmayan tahsilat en eski belgeden başlayarak düşülür.
     * Dağılımın toplamı her zaman müşterinin bakiyesine eşittir.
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
        record Doc(String kind, Long id, Long customerId, BigDecimal amount, LocalDate day, LocalDate due) {}
        record Paid(String kind, Long id, BigDecimal amount) {}
        List<Doc> docs = jdbc.sql("""
                select 'INVOICE' as kind, id, customer_id, payable as amount, issue_date as day, due_date as due from invoice where status = 'ISSUED'
                union all
                select 'SALE', id, customer_id, total, order_date, order_date from sale_order where status = 'DONE'
                order by 5, 1, 2
                """).query(Doc.class).list();
        Map<String, BigDecimal> linked = new HashMap<>();
        for (Paid p : jdbc.sql("""
                select case when l.link_kind = 'INVOICE' or i.id is not null or t.invoice_id is not null then 'INVOICE' when l.link_kind = 'SALE' then 'SALE' end as kind,
                       case when l.link_kind = 'INVOICE' then l.link_id when i.id is not null then i.id when t.invoice_id is not null then t.invoice_id when l.link_kind = 'SALE' then l.link_id end as id,
                       sum(l.credit - l.debit) as amount
                from ledger_entry l
                left join sale_order s on l.link_kind = 'SALE' and s.id = l.link_id
                left join invoice i on i.id = s.invoice_id and i.status = 'ISSUED'
                left join ticket t on l.link_kind = 'TICKET' and t.id = l.link_id
                where l.link_kind is not null and l.type in ('PAYMENT', 'CHEQUE', 'CHEQUE_RETURN') group by 1, 2
                """).query(Paid.class).list())
            if (p.kind() != null && p.id() != null && p.amount().signum() > 0) linked.merge(p.kind() + p.id(), p.amount(), BigDecimal::add);
        Map<Long, BigDecimal> balance = new HashMap<>();
        jdbc.sql("select customer_id, sum(debit - credit) from ledger_entry group by customer_id").query((rs, n) -> balance.put(rs.getLong(1), rs.getBigDecimal(2))).list();
        Map<Long, List<Doc>> byCustomer = new java.util.LinkedHashMap<>();
        for (Doc d : docs) byCustomer.computeIfAbsent(d.customerId(), k -> new java.util.ArrayList<>()).add(d);
        Map<Long, BigDecimal> invoices = new HashMap<>(), sales = new HashMap<>(), notDue = new HashMap<>();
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
                (list.get(i).kind().equals("INVOICE") ? invoices : sales).put(list.get(i).id(), open);
                if (list.get(i).due() != null && !list.get(i).due().isBefore(today)) notDue.merge(e.getKey(), open, BigDecimal::add);
            }
        }
        return new Opens(invoices, sales, notDue);
    }

    private Map<Long, Balance> query(Long id) {
        Map<Long, BigDecimal> notDue = open().notDue();
        return jdbc.sql(SQL).param("id", id).query(Balance.class).list().stream()
                .map(x -> new Balance(x.customerId(), x.balance(), x.balance().subtract(notDue.getOrDefault(x.customerId(), BigDecimal.ZERO)).max(BigDecimal.ZERO)))
                .collect(Collectors.toMap(Balance::customerId, Function.identity()));
    }
}
