package com.derli.customer;

import java.math.BigDecimal;
import java.time.LocalDate;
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
    private static final String SQL = """
            select l.customer_id, sum(l.debit - l.credit) as balance,
                   greatest(0, sum(l.debit - l.credit) - coalesce((
                     select sum(i.payable) from invoice i
                     where i.customer_id = l.customer_id and i.status = 'ISSUED' and i.due_date >= :today), 0)) as overdue
            from ledger_entry l where (:id = 0 or l.customer_id = :id) group by l.customer_id
            """;
    private final JdbcClient jdbc;

    public record Balance(Long customerId, BigDecimal balance, BigDecimal overdue) {}

    public Map<Long, Balance> all() {
        return query(0L);
    }

    public Balance of(Long customerId) {
        return query(customerId).getOrDefault(customerId, ZERO);
    }

    /** Fatura başına kalan borç. Tahsilat en eski faturadan düşülür, kalan bakiye en yeni faturalara yazılır. */
    public Map<Long, BigDecimal> openByInvoice() {
        record Open(Long id, BigDecimal amount) {}
        return jdbc.sql("""
                with b as (select customer_id, sum(debit - credit) as balance from ledger_entry group by customer_id),
                     i as (select id, customer_id, payable, sum(payable) over (partition by customer_id order by issue_date desc, id desc) - payable as newer
                           from invoice where status = 'ISSUED')
                select i.id, greatest(0, least(i.payable, b.balance - i.newer)) as amount from i join b on b.customer_id = i.customer_id
                """).query(Open.class).list().stream().collect(Collectors.toMap(Open::id, Open::amount));
    }

    private Map<Long, Balance> query(Long id) {
        return jdbc.sql(SQL).param("id", id).param("today", LocalDate.now()).query(Balance.class).list().stream()
                .collect(Collectors.toMap(Balance::customerId, Function.identity()));
    }
}
