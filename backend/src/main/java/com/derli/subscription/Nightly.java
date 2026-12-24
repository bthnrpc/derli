package com.derli.subscription;

import com.derli.security.Access;
import com.derli.settings.Modules;
import com.derli.tenant.Background;
import com.derli.work.Notifier;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Gece faturalaması: "kendiliğinden faturala" açık olan her firmada vadesi gelen aboneliklerin dönemini faturalar.
 * Satış ve fatura taslağı oluşur; taslağı kesinleştirmek yine kullanıcının işidir (GİB'e giden belge insan onayı olmadan kesilmez).
 * Faturalama iznine sahip kullanıcılara sabah görecekleri bir bildirim bırakılır.
 */
@Component
@RequiredArgsConstructor
public class Nightly {
    private final Background background;
    private final SubscriptionController subscriptions;
    private final Modules modules;
    private final Notifier notifier;
    private final JdbcClient jdbc;

    @Scheduled(cron = "${derli.nightly-cron:0 30 3 * * *}")
    public void run() {
        background.everywhere("Abonelik faturalaması", this::bill);
    }

    /** Seçili firmada çalışır; testler doğrudan çağırır. */
    public int bill() {
        if (!modules.has(Modules.ABONELIK) || !subscriptions.settings().auto()) return 0;
        int done = subscriptions.billAllDue();
        if (done > 0)
            notifier.sendFromOutside(jdbc.sql("select a.id from app_user a where a.active and " + Access.sqlHas("a", "abonelik.fatura")).query(Long.class).list(),
                    done + " abonelik kendiliğinden faturalandı, taslaklar kesilmeyi bekliyor", "/faturalar");
        return done;
    }
}
