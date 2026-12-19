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

    public record Entry(Long id, Instant at, String byUser, String message) {}

    @GetMapping("/{entity}/{id}")
    List<Entry> list(@PathVariable String entity, @PathVariable Long id) {
        RecordAccess r = records.get(entity);
        if (r == null) throw ApiException.notFound("Kayıt");
        r.read(id);
        return jdbc.sql("select id, at, by_user, message from activity where entity = :e and entity_id = :i order by id desc limit 200").param("e", entity).param("i", id)
                .query((rs, n) -> new Entry(rs.getLong(1), rs.getTimestamp(2).toInstant(), rs.getString(3), rs.getString(4))).list();
    }
}
