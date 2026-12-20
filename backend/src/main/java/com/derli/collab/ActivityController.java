package com.derli.collab;

import com.derli.common.ApiException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Kayıt geçmişini okur; kaydı görebilen görür. */
@RestController
@RequestMapping("/api/activity")
public class ActivityController {
    private final JdbcClient jdbc;
    private final Map<String, RecordAccess> records;

    ActivityController(JdbcClient jdbc, List<RecordAccess> records) {
        this.jdbc = jdbc;
        this.records = records.stream().collect(Collectors.toMap(RecordAccess::entity, Function.identity()));
    }

    public record Entry(Long id, Instant at, String byUser, String message, boolean flow) {}

    public record Sent(String to, String subject, Instant sentAt, String sentBy) {}

    /** Bu kayıt için gönderilen bildirimler (şimdilik e-posta). */
    @GetMapping("/{entity}/{id}/sent")
    List<Sent> sent(@PathVariable String entity, @PathVariable Long id) {
        RecordAccess r = records.get(entity);
        if (r == null) throw ApiException.notFound("Kayıt");
        r.read(id);
        return jdbc.sql("select to_address, subject, sent_at, sent_by from mail_log where kind = :k and ref_id = :i order by id desc limit 100").param("k", entity).param("i", id)
                .query((rs, n) -> new Sent(rs.getString(1), rs.getString(2), rs.getTimestamp(3).toInstant(), rs.getString(4))).list();
    }

    @GetMapping("/{entity}/{id}")
    List<Entry> list(@PathVariable String entity, @PathVariable Long id) {
        RecordAccess r = records.get(entity);
        if (r == null) throw ApiException.notFound("Kayıt");
        r.read(id);
        // Servis kaydı ve iş geçmişini kendi tablosunda tutar; ekranda aynı bölümde gösterilir
        String sql = entity.equals("TICKET") ? "select id, at, by_user, message, flow from ticket_event where ticket_id = :i order by id desc limit 200"
                : entity.equals("TASK") ? "select id, at, by_user, message, flow from task_event where task_id = :i order by id desc limit 200"
                : "select id, at, by_user, message, flow from activity where entity = :e and entity_id = :i order by id desc limit 200";
        return jdbc.sql(sql).param("e", entity).param("i", id)
                .query((rs, n) -> new Entry(rs.getLong(1), rs.getTimestamp(2).toInstant(), rs.getString(3), rs.getString(4), rs.getBoolean(5))).list();
    }
}
