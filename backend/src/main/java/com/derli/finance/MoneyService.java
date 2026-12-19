package com.derli.finance;

import com.derli.common.ApiException;
import com.derli.security.CurrentUser;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Kasa ve bankaya yazan tek sınıf. Artı para girişi, eksi çıkıştır. */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class MoneyService {
    private final JdbcClient jdbc;
    private final CurrentUser currentUser;

    /** Ödeme yönteminin bağlı olduğu hesap; bağlanmamışsa ilk banka hesabı. */
    public Long accountOf(Long methodId) {
        return jdbc.sql("select a.id from definition d join money_account a on a.id = d.account_id and a.active where d.id = :m").param("m", methodId).query(Long.class).optional().orElseGet(this::bank);
    }

    public Long bank() {
        return jdbc.sql("select id from money_account where active order by (kind <> 'BANK'), id limit 1").query(Long.class).optional()
                .orElseThrow(() -> ApiException.rule("Önce Finans bölümünden bir kasa veya banka hesabı ekleyin"));
    }

    public Long post(Long account, LocalDate date, BigDecimal amount, String kind, String title, Long reversalOf) {
        return jdbc.sql("insert into money_entry (account_id, entry_date, amount, kind, title, reversal_of, created_by) values (:a, :d, :m, :k, :t, :r, :u) returning id").param("a", account)
                .param("d", date).param("m", amount).param("k", kind).param("t", title.length() > 300 ? title.substring(0, 300) : title).param("r", reversalOf, Types.BIGINT)
                .param("u", currentUser.get().getFullName()).query(Long.class).single();
    }
}
