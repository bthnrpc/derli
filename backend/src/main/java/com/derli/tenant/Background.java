package com.derli.tenant;

import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/**
 * İstek dışında çalışan işler (gece faturalaması gibi). İş kuralları oturumdaki kullanıcıya ve seçili firmaya bakar; burada her firmanın
 * veritabanına sırayla geçilir ve iş o firmanın ilk yöneticisi adına çalışır. Zamanlanmış iş yazan modül veritabanına kendisi dokunmaz,
 * işini everywhere ile verir: firma seçmeden çalışan kod yalnızca ana veritabanını görür.
 */
@Slf4j
@Component
@EnableScheduling
@RequiredArgsConstructor
public class Background {
    private final Tenants tenants;
    private final JdbcClient jdbc;

    /** İşi her kurulumda çalıştırır: tek firmalı kurulumda bir kez, ortak bulutta ana veritabanında ve her etkin firmada. Birinin hatası diğerini durdurmaz. */
    public void everywhere(String what, Runnable job) {
        List<String> where = new ArrayList<>();
        where.add(null);
        if (tenants.enabled()) tenants.firms().stream().filter(Tenants.Firm::active).forEach(f -> where.add(f.slug()));
        for (String slug : where) {
            Tenants.enter(slug);
            try {
                String admin = jdbc.sql("select username from app_user where role = 'ADMIN' and active order by id limit 1").query(String.class).optional().orElse(null);
                if (admin == null) continue;
                SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(admin, null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
                job.run();
            } catch (RuntimeException e) {
                log.warn("{} çalışmadı ({}): {}", what, slug == null ? "ana" : slug, e.getMessage());
            } finally {
                SecurityContextHolder.clearContext();
                Tenants.leave();
            }
        }
    }
}
