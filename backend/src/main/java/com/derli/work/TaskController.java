package com.derli.work;

import com.derli.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/tasks")
@RequiredArgsConstructor
@Transactional
public class TaskController {
    private final TaskService tasks;
    private final ProjectService projects;
    private final JdbcClient jdbc;
    private final CurrentUser currentUser;

    public record TaskInput(Long projectId, Long version, Long parentId, @NotBlank @Size(max = 300) String title, @Size(max = 20000) String description, @NotNull Long typeId,
                            @NotNull @Pattern(regexp = "LOW|NORMAL|HIGH|URGENT") String priority, Long statusId, Long assigneeId, LocalDate startOn, LocalDate dueOn,
                            @PositiveOrZero @Digits(integer = 8, fraction = 2) BigDecimal effort, @Min(0) @Max(100) int progress, @NotNull @Size(max = 20) List<@NotBlank @Size(max = 40) String> labels) {
        TaskService.Fields fields() {
            return new TaskService.Fields(parentId, title, description, typeId, priority, statusId, assigneeId, startOn, dueOn, effort, progress, labels);
        }
    }
    public record MoveInput(@NotNull Long statusId, Double sort) {}
    public record LinkInput(@NotNull Long otherId, @NotNull @Pattern(regexp = "BLOCKS|BLOCKED_BY|RELATES|DUPLICATES") String kind) {}
    public record WorkInput(@NotNull LocalDate date, @Min(1) @Max(1440) int minutes, @Size(max = 500) String note) {}
    public record LinkDto(Long id, String kind, boolean outgoing, Long taskId, String code, String title, String statusName, String category) {}
    public record WorkDto(Long id, Long userId, String userName, LocalDate date, int minutes, String note) {}
    public record EventDto(Instant at, String by, String message) {}
    public record TaskDetail(TaskService.Row task, String description, TaskService.Row parent, List<TaskService.Row> children, List<LinkDto> links, List<WorkDto> work,
                             List<EventDto> events, boolean watching, List<ProjectService.Status> statuses) {}
    public record Created(Long id) {}

    /** projectId verilmezse görülebilen bütün projelerin işleri; mine=true ise yalnızca bana atanan ve bitmemiş olanlar. */
    @GetMapping
    List<TaskService.Row> list(@RequestParam(defaultValue = "0") long projectId, @RequestParam(defaultValue = "false") boolean mine) {
        if (projectId != 0) projects.find(projectId);
        return jdbc.sql(TaskService.ROWS + """
                 t where (:project = 0 or project_id = :project) and (:all or exists (select 1 from project_member m where m.project_id = t.project_id and m.user_id = :me))
                   and (not :mine or (assignee_id = :me and category <> 'DONE')) order by sort, id limit 5000
                """).param("project", projectId).param("all", projects.manager()).param("me", currentUser.get().getId()).param("mine", mine).query(TaskService.Row.class).list();
    }

    @GetMapping("/{id}")
    TaskDetail get(@PathVariable Long id) {
        TaskService.Row t = tasks.find(id);
        return new TaskDetail(t, jdbc.sql("select coalesce(description, '') from task where id = :id").param("id", id).query(String.class).single(),
                t.parentId() == null ? null : tasks.find(t.parentId()),
                jdbc.sql(TaskService.ROWS + " where parent_id = :id order by sort, id").param("id", id).query(TaskService.Row.class).list(),
                jdbc.sql("""
                        select l.id, l.kind, l.from_id = :id as outgoing, o.id as task_id, o.code, o.title, o.status_name, o.category
                        from task_link l join task_row o on o.id = case when l.from_id = :id then l.to_id else l.from_id end where l.from_id = :id or l.to_id = :id order by l.kind, l.id
                        """).param("id", id).query(LinkDto.class).list(),
                jdbc.sql("select w.id, w.user_id, u.full_name as user_name, w.work_date as date, w.minutes, w.note from work_log w join app_user u on u.id = w.user_id where w.task_id = :id order by w.work_date, w.id")
                        .param("id", id).query(WorkDto.class).list(),
                jdbc.sql("select at, by_user as by, message from task_event where task_id = :id order by id desc limit 200").param("id", id)
                        .query((rs, i) -> new EventDto(rs.getTimestamp(1).toInstant(), rs.getString(2), rs.getString(3))).list(),
                tasks.watchers(id).contains(currentUser.get().getId()), projects.statuses(t.projectId()));
    }

    @PostMapping
    Created create(@Valid @RequestBody TaskInput in) {
        if (in.projectId() == null) throw com.derli.common.ApiException.rule("Proje seçin");
        return new Created(tasks.create(in.projectId(), in.fields()));
    }

    @PutMapping("/{id}")
    void update(@PathVariable Long id, @Valid @RequestBody TaskInput in) {
        tasks.update(id, in.version() == null ? -1 : in.version(), in.fields());
    }

    @PutMapping("/{id}/move")
    void move(@PathVariable Long id, @Valid @RequestBody MoveInput in) {
        tasks.move(id, in.statusId(), in.sort());
    }

    @PostMapping("/{id}/links")
    void link(@PathVariable Long id, @Valid @RequestBody LinkInput in) {
        if (in.kind().equals("BLOCKED_BY")) tasks.link(in.otherId(), id, "BLOCKS");
        else tasks.link(id, in.otherId(), in.kind());
    }

    @DeleteMapping("/{id}/links/{linkId}")
    void unlink(@PathVariable Long id, @PathVariable Long linkId) {
        tasks.unlink(id, linkId);
    }

    @PostMapping("/{id}/watch")
    void watch(@PathVariable Long id) {
        tasks.find(id);
        Long me = currentUser.get().getId();
        tasks.watch(id, me, !tasks.watchers(id).contains(me));
    }

    @PostMapping("/{id}/work")
    void addWork(@PathVariable Long id, @Valid @RequestBody WorkInput in) {
        tasks.addWork(id, in.date(), in.minutes(), in.note());
    }

    @DeleteMapping("/{id}/work/{workId}")
    void removeWork(@PathVariable Long id, @PathVariable Long workId) {
        tasks.removeWork(id, workId);
    }

    @DeleteMapping("/{id}")
    void delete(@PathVariable Long id) {
        tasks.delete(id);
    }
}
