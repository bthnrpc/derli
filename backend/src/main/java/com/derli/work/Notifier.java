package com.derli.work;

import com.derli.security.CurrentUser;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Uygulama içi bildirim. İşi yapan kişiye kendi işlemi bildirilmez. */
@RestController
@RequestMapping("/api/notifications")
@RequiredArgsConstructor
@Transactional
public class Notifier {
    private final JdbcClient jdbc;
    private final CurrentUser currentUser;

    public record NotificationDto(Long id, String message, String link, boolean seen, java.time.Instant createdAt) {}
    public record Inbox(long unseen, List<NotificationDto> items) {}

    public void send(Collection<Long> userIds, String message, String link) {
        deliver(userIds, currentUser.get().getId(), message, link);
    }

    /** Oturumu olmayan birinin (herkese açık formu dolduran müşteri) yol açtığı bildirim: gönderen kullanıcı yoktur, kimse hariç tutulmaz. */
    public void sendFromOutside(Collection<Long> userIds, String message, String link) {
        deliver(userIds, null, message, link);
    }

    private void deliver(Collection<Long> userIds, Long me, String message, String link) {
        Set<Long> to = new LinkedHashSet<>(userIds);
        to.removeIf(u -> Objects.isNull(u) || u.equals(me));
        for (Long u : to)
            jdbc.sql("insert into notification (user_id, message, link) select id, :m, :l from app_user where id = :u and active")
                    .param("m", message.length() > 400 ? message.substring(0, 397) + "..." : message).param("l", link).param("u", u).update();
    }

    @GetMapping
    Inbox inbox() {
        Long me = currentUser.get().getId();
        return new Inbox(jdbc.sql("select count(*) from notification where user_id = :u and not seen").param("u", me).query(Long.class).single(),
                jdbc.sql("select id, message, link, seen, created_at from notification where user_id = :u order by id desc limit 60").param("u", me)
                        .query((rs, i) -> new NotificationDto(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getBoolean(4), rs.getTimestamp(5).toInstant())).list());
    }

    @PostMapping("/seen")
    void seen() {
        jdbc.sql("update notification set seen = true where user_id = :u and not seen").param("u", currentUser.get().getId()).update();
    }
}
