package com.derli.org;

import com.derli.common.BranchScope;
import com.derli.security.CurrentUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Arayüz seçili şubeleri X-Derli-Sube başlığında yollar ("3" ya da "3,5"). Kullanıcının izinli olmadığı şube yok sayılır.
 * Başlık yoksa ya da geçersizse kullanıcının bütün şubeleri geçerlidir.
 */
@Component
@RequiredArgsConstructor
public class BranchInterceptor implements HandlerInterceptor {
    public static final String HEADER = "X-Derli-Sube";
    private final JdbcClient jdbc;
    private final CurrentUser currentUser;

    /** Kullanıcının seçebileceği etkin şubeler, şirket ve ad sırasıyla. */
    public List<Long> allowed(long userId) {
        return jdbc.sql("""
                select b.id from branch b join company c on c.id = b.company_id
                where b.active and c.active and (not exists (select 1 from app_user_branch u where u.user_id = :u)
                  or exists (select 1 from app_user_branch u where u.user_id = :u and u.branch_id = b.id))
                order by c.id, b.id
                """).param("u", userId).query(Long.class).list();
    }

    @Override
    public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) {
        // Şube sayısı, kullanıcının seçebildiği şubeler ve kısıtlı olup olmadığı tek sorguda okunur (her istekte çalışır)
        record Row(Long id, boolean open, boolean restricted, boolean mine) {}
        List<Row> rows = jdbc.sql("""
                select b.id, (b.active and c.active) as open, exists (select 1 from app_user_branch u where u.user_id = :u) as restricted,
                       exists (select 1 from app_user_branch u where u.user_id = :u and u.branch_id = b.id) as mine
                from branch b join company c on c.id = b.company_id order by c.id, b.id
                """).param("u", currentUser.get().getId()).query(Row.class).list();
        long total = rows.size();
        boolean restricted = rows.stream().anyMatch(Row::restricted);
        List<Long> allowed = rows.stream().filter(r -> r.open() && (!r.restricted() || r.mine())).map(Row::id).toList();
        Set<Long> chosen = new LinkedHashSet<>();
        String header = req.getHeader(HEADER);
        if (header != null) for (String s : header.split(",")) {
            try {
                long id = Long.parseLong(s.trim());
                if (allowed.contains(id)) chosen.add(id);
            } catch (NumberFormatException e) { /* bozuk değer yok sayılır */ }
        }
        if (chosen.isEmpty()) chosen.addAll(allowed);
        if (restricted) req.setAttribute(BranchScope.ALLOWED, Set.copyOf(allowed));
        // Hepsi seçiliyse süzme yapılmaz; kapatılmış şubenin eski kayıtları da böylece görünür
        if (chosen.size() < total) req.setAttribute(BranchScope.VISIBLE, chosen);
        if (!chosen.isEmpty()) req.setAttribute(BranchScope.ACTIVE, chosen.iterator().next());
        return true;
    }
}
