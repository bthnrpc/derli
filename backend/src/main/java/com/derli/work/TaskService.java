package com.derli.work;

import com.derli.common.ApiException;
import com.derli.security.AppUser;
import com.derli.security.CurrentUser;
import com.derli.settings.Definitions;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** İşin bütün kuralları: kim görür, ne zaman bitebilir, kime haber gider, geçmişe ne yazılır. */
@Service
@RequiredArgsConstructor
@Transactional
public class TaskService {
    private final JdbcClient jdbc;
    private final ProjectService projects;
    private final Definitions definitions;
    private final CurrentUser currentUser;
    private final Notifier notifier;

    public record Row(Long id, long version, Long projectId, String projectName, String code, Long parentId, String title, Long typeId, String priority, Long statusId,
                      String statusName, String category, Long assigneeId, String assigneeName, String reporterName, LocalDate startOn, LocalDate dueOn, BigDecimal effort,
                      int progress, String labels, double sort, LocalDate plannedStart, LocalDate plannedFinish, String planItem, Instant createdAt, Instant doneAt,
                      boolean blocked, long children, long comments, long files) {}
    public record Fields(Long parentId, String title, String description, Long typeId, String priority, Long statusId, Long assigneeId, LocalDate startOn, LocalDate dueOn,
                         BigDecimal effort, int progress, List<String> labels) {}

    static final String ROWS = """
            select id, version, project_id, project_name, code, parent_id, title, type_id, priority, status_id, status_name, category, assignee_id, assignee_name, reporter_name,
                   start_on, due_on, effort, progress, labels, sort, planned_start, planned_finish, plan_item, created_at, done_at, blocked, children, comments, files from task_row
            """;

    @Transactional(readOnly = true)
    public Row find(Long id) {
        Row r = row(id);
        projects.find(r.projectId());
        return r;
    }

    private Row row(Long id) {
        return jdbc.sql(ROWS + " where id = :id").param("id", id).query(Row.class).optional().orElseThrow(() -> ApiException.notFound("İş"));
    }

    public Long create(Long projectId, Fields f) {
        return create(projectId, f, false);
    }

    /** quiet: toplu açılışta her iş için ayrı bildirim gitmez, çağıran tek özet gönderir. */
    Long create(Long projectId, Fields f, boolean quiet) {
        projects.find(projectId);
        check(projectId, null, f);
        ProjectService.Status status = f.statusId() == null ? projects.first(projectId, "TODO") : projects.status(projectId, f.statusId());
        Long me = currentUser.get().getId();
        Long id = jdbc.sql("""
                insert into task (project_id, no, parent_id, title, description, type_id, priority, status_id, assignee_id, reporter_id, start_on, due_on, effort, progress, labels, sort, done_at)
                values (:project, :no, :parent, :title, :description, :type, :priority, :status, :assignee, :me, :start, :due, :effort, :progress, :labels,
                        (select coalesce(max(sort), 0) + 1 from task where project_id = :project), :done) returning id
                """).param("project", projectId).param("no", projects.nextNo(projectId)).param("parent", f.parentId(), Types.BIGINT).param("title", f.title().trim())
                .param("description", f.description(), Types.VARCHAR).param("type", f.typeId()).param("priority", f.priority()).param("status", status.id())
                .param("assignee", f.assigneeId(), Types.BIGINT).param("me", me).param("start", f.startOn(), Types.DATE).param("due", f.dueOn(), Types.DATE)
                .param("effort", f.effort(), Types.NUMERIC).param("progress", done(status) ? 100 : f.progress()).param("labels", join(f.labels()))
                .param("done", done(status) ? java.sql.Timestamp.from(Instant.now()) : null, Types.TIMESTAMP).query(Long.class).single();
        watch(id, me, true);
        log(id, "İş açıldı");
        if (f.assigneeId() != null && quiet) watch(id, f.assigneeId(), true);
        else if (f.assigneeId() != null) assigned(id, f.assigneeId());
        return id;
    }

    public void update(Long id, long version, Fields f) {
        Row old = find(id);
        check(old.projectId(), id, f);
        ProjectService.Status status = projects.status(old.projectId(), f.statusId());
        if (!status.id().equals(old.statusId())) checkDone(old, status);
        String oldText = jdbc.sql("select coalesce(description, '') from task where id = :id").param("id", id).query(String.class).single();
        int n = jdbc.sql("""
                update task set version = version + 1, parent_id = :parent, title = :title, description = :description, type_id = :type, priority = :priority, status_id = :status,
                  assignee_id = :assignee, start_on = :start, due_on = :due, effort = :effort, progress = :progress, labels = :labels,
                  done_at = case when :isDone then coalesce(done_at, now()) end where id = :id and version = :version
                """).param("parent", f.parentId(), Types.BIGINT).param("title", f.title().trim()).param("description", f.description(), Types.VARCHAR).param("type", f.typeId())
                .param("priority", f.priority()).param("status", status.id()).param("assignee", f.assigneeId(), Types.BIGINT).param("start", f.startOn(), Types.DATE)
                .param("due", f.dueOn(), Types.DATE).param("effort", f.effort(), Types.NUMERIC).param("progress", done(status) ? 100 : f.progress() == 100 ? 95 : f.progress())
                .param("labels", join(f.labels())).param("isDone", done(status)).param("id", id).param("version", version).update();
        if (n == 0) throw new ApiException(HttpStatus.CONFLICT, "İş bu sırada başkası tarafından değiştirildi, sayfayı yenileyin");

        Row now = row(id);
        changed(id, "Başlık", old.title(), now.title());
        if (!oldText.equals(Objects.requireNonNullElse(f.description(), ""))) log(id, "Açıklama değişti");
        changed(id, "Öncelik", PRIORITY.get(old.priority()), PRIORITY.get(now.priority()));
        changed(id, "Son tarih", old.dueOn(), now.dueOn());
        changed(id, "Büyüklük", plain(old.effort()), plain(now.effort()));
        changed(id, "Etiket", old.labels(), now.labels());
        if (!Objects.equals(old.parentId(), now.parentId())) log(id, now.parentId() == null ? "Üst işten ayrıldı" : "Üst iş: " + row(now.parentId()).code());
        if (!Objects.equals(old.assigneeId(), now.assigneeId())) {
            changed(id, "Atanan", old.assigneeName(), now.assigneeName());
            if (now.assigneeId() != null) assigned(id, now.assigneeId());
        }
        if (!old.statusId().equals(now.statusId())) statusChanged(old, now);
    }

    /** Panoda sürükleme: durum ve sıra birlikte değişir. */
    public void move(Long id, Long statusId, Double sort) {
        Row old = find(id);
        ProjectService.Status status = projects.status(old.projectId(), statusId);
        if (!statusId.equals(old.statusId())) checkDone(old, status);
        jdbc.sql("""
                update task set version = version + 1, status_id = :s, sort = coalesce(:sort, sort), done_at = case when :isDone then coalesce(done_at, now()) end,
                  progress = case when :isDone then 100 when progress = 100 then 95 else progress end where id = :id
                """).param("s", statusId).param("sort", sort, Types.DOUBLE).param("isDone", done(status)).param("id", id).update();
        if (!statusId.equals(old.statusId())) statusChanged(old, row(id));
    }

    private static boolean done(ProjectService.Status s) {
        return s.category().equals("DONE");
    }

    private void checkDone(Row t, ProjectService.Status next) {
        if (!done(next)) return;
        List<String> blockers = jdbc.sql("""
                select b.code from task_link l join task_row b on b.id = l.from_id where l.to_id = :id and l.kind = 'BLOCKS' and b.category <> 'DONE' order by b.code
                """).param("id", t.id()).query(String.class).list();
        if (!blockers.isEmpty()) throw ApiException.rule("Önce şu işler bitmeli: " + String.join(", ", blockers));
        List<String> open = jdbc.sql("select code from task_row where parent_id = :id and category <> 'DONE' order by code").param("id", t.id()).query(String.class).list();
        if (!open.isEmpty()) throw ApiException.rule("Bitmemiş alt işler var: " + String.join(", ", open));
    }

    private void check(Long projectId, Long id, Fields f) {
        definitions.require(Definitions.Kind.TASK_TYPE, f.typeId(), "İş türü");
        List<Long> allowed = projects.typeIds(projectId);
        // Eski iş, tür listeden sonradan çıkarılsa da düzenlenebilir
        if (!allowed.isEmpty() && !allowed.contains(f.typeId()) && (id == null || !row(id).typeId().equals(f.typeId()))) throw ApiException.rule("Bu iş türü bu projede kullanılmıyor");
        if (f.startOn() != null && f.dueOn() != null && f.dueOn().isBefore(f.startOn())) throw ApiException.rule("Son tarih başlangıçtan önce olamaz");
        if (f.assigneeId() != null) {
            if (jdbc.sql("select count(*) from app_user where id = :u and active").param("u", f.assigneeId()).query(Long.class).single() == 0) throw ApiException.notFound("Kullanıcı");
            if (!projects.isMember(projectId, f.assigneeId())) {
                projects.requireManager();
                projects.addMember(projectId, f.assigneeId());
            }
        }
        for (Long p = f.parentId(), depth = 0L; p != null; p = row(p).parentId(), depth++) {
            if (p.equals(id) || depth > 10) throw ApiException.rule("Bir iş kendi alt işinin altına konamaz");
            if (!row(p).projectId().equals(projectId)) throw ApiException.rule("Üst iş aynı projede olmalı");
        }
    }

    // ---- bağlar, takip, süre

    public void link(Long from, Long to, String kind) {
        Row a = find(from), b = find(to);
        if (from.equals(to)) throw ApiException.rule("İş kendine bağlanamaz");
        if (kind.equals("BLOCKS") && reaches(to, from)) throw ApiException.rule("%s zaten %s işini bekliyor, döngü oluşur".formatted(a.code(), b.code()));
        jdbc.sql("insert into task_link (from_id, to_id, kind) values (:f, :t, :k) on conflict do nothing").param("f", from).param("t", to).param("k", kind).update();
        log(from, "%s: %s".formatted(LINK.get(kind), b.code()));
        log(to, "%s: %s".formatted(kind.equals("BLOCKS") ? "Bekliyor" : LINK.get(kind), a.code()));
    }

    private boolean reaches(Long from, Long target) {
        return jdbc.sql("""
                with recursive r(id) as (select cast(:from as bigint) union select l.to_id from task_link l join r on l.from_id = r.id where l.kind = 'BLOCKS')
                select count(*) from r where id = :target
                """).param("from", from).param("target", target).query(Long.class).single() > 0;
    }

    public void unlink(Long taskId, Long linkId) {
        find(taskId);
        if (jdbc.sql("delete from task_link where id = :l and (from_id = :t or to_id = :t)").param("l", linkId).param("t", taskId).update() == 0) throw ApiException.notFound("Bağ");
        log(taskId, "Bir bağ kaldırıldı");
    }

    public void watch(Long taskId, Long userId, boolean on) {
        jdbc.sql(on ? "insert into task_watcher (task_id, user_id) values (:t, :u) on conflict do nothing" : "delete from task_watcher where task_id = :t and user_id = :u")
                .param("t", taskId).param("u", userId).update();
    }

    public Set<Long> watchers(Long taskId) {
        return new LinkedHashSet<>(jdbc.sql("select user_id from task_watcher where task_id = :t").param("t", taskId).query(Long.class).list());
    }

    public void addWork(Long taskId, LocalDate date, int minutes, String note) {
        find(taskId);
        if (date.isAfter(LocalDate.now())) throw ApiException.rule("İleri tarihli çalışma girilemez");
        jdbc.sql("insert into work_log (user_id, task_id, work_date, minutes, note) values (:u, :t, :d, :m, :n)").param("u", currentUser.get().getId()).param("t", taskId)
                .param("d", date).param("m", minutes).param("n", note, Types.VARCHAR).update();
        log(taskId, "Çalışma eklendi: %d dk".formatted(minutes));
    }

    public void removeWork(Long taskId, Long workId) {
        find(taskId);
        AppUser me = currentUser.get();
        if (jdbc.sql("delete from work_log where id = :w and task_id = :t and (:all or user_id = :u)").param("w", workId).param("t", taskId).param("all", projects.manager())
                .param("u", me.getId()).update() == 0) throw ApiException.notFound("Çalışma kaydı");
        log(taskId, "Çalışma silindi");
    }

    public void delete(Long id) {
        projects.requireManager();
        Row t = find(id);
        if (t.children() > 0) throw ApiException.rule("Önce alt işleri silin veya taşıyın");
        if (jdbc.sql("select count(*) from work_log where task_id = :t").param("t", id).query(Long.class).single() > 0) throw ApiException.rule("Süre girilmiş iş silinemez");
        if (t.files() > 0) throw ApiException.rule("Önce işin dosyalarını silin");
        jdbc.sql("delete from comment where entity = 'TASK' and entity_id = :t").param("t", id).update();
        jdbc.sql("delete from task where id = :t").param("t", id).update();
    }

    // ---- geçmiş ve bildirim

    private static final Map<String, String> PRIORITY = Map.of("LOW", "Düşük", "NORMAL", "Normal", "HIGH", "Yüksek", "URGENT", "Acil");
    private static final Map<String, String> LINK = Map.of("BLOCKS", "Blokluyor", "RELATES", "İlişkili", "DUPLICATES", "Aynısı");

    public void log(Long id, String message) {
        // İşin açılması ve durum değişiklikleri Akış sekmesinde de görünür
        jdbc.sql("insert into task_event (task_id, by_user, message, flow) values (:t, :u, :m, :f)").param("t", id).param("u", currentUser.get().getFullName()).param("f", message.equals("İş açıldı") || message.startsWith("Durum: "))
                .param("m", message.length() > 500 ? message.substring(0, 497) + "..." : message).update();
    }

    private void changed(Long id, String what, Object from, Object to) {
        if (!Objects.equals(from, to)) log(id, "%s: %s → %s".formatted(what, text(from), text(to)));
    }

    private static String text(Object o) {
        return o == null || o.toString().isEmpty() ? "boş" : o.toString();
    }

    private static String plain(BigDecimal v) {
        return v == null ? null : v.stripTrailingZeros().toPlainString().replace('.', ',') + " gün";
    }

    private void assigned(Long id, Long userId) {
        watch(id, userId, true);
        Row t = row(id);
        notifier.send(List.of(userId), "Size atandı: %s %s".formatted(t.code(), t.title()), "/isler/" + id);
    }

    private void statusChanged(Row old, Row now) {
        log(now.id(), "Durum: %s → %s".formatted(old.statusName(), now.statusName()));
        notifier.send(watchers(now.id()), "%s %s: %s".formatted(now.code(), now.title(), now.statusName()), "/isler/" + now.id());
        if (!now.category().equals("DONE")) return;
        // Bu işi bekleyenlere haber ver
        for (Row w : jdbc.sql(ROWS + " where id in (select to_id from task_link where from_id = :id and kind = 'BLOCKS') and not blocked and category <> 'DONE'").param("id", now.id()).query(Row.class).list())
            if (w.assigneeId() != null) notifier.send(List.of(w.assigneeId()), "Başlayabilirsiniz: %s %s, beklediği iş bitti".formatted(w.code(), w.title()), "/isler/" + w.id());
    }

    private static String join(List<String> labels) {
        String s = String.join(",", labels.stream().map(l -> l.replace(',', ' ').trim()).filter(l -> !l.isEmpty()).distinct().toList());
        if (s.length() > 400) throw ApiException.rule("Çok fazla etiket");
        return s;
    }
}
