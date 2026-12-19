package com.derli.work;

import com.derli.common.ApiException;
import com.derli.security.AppUserRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/projects")
@RequiredArgsConstructor
@Transactional
public class ProjectController {
    private final ProjectService projects;
    private final PlanToTasks planToTasks;
    private final TaskService tasks;
    private final TemplateController templates;
    private final JdbcClient jdbc;
    private final AppUserRepository users;

    public record ProjectInput(Long version, @NotBlank @Size(max = 10) String key, @NotBlank @Size(max = 200) String name, Long customerId, @Size(max = 4000) String description,
                               LocalDate startOn, LocalDate dueOn, Long planId, @NotNull List<Long> memberIds, Long templateId, Map<String, Long> assign, List<@NotNull Long> typeIds) {}
    public record Member(Long id, String name) {}
    public record Summary(ProjectService.Project project, long total, long open, long overdue, long minutes, ProjectProgress progress) {}
    public record Detail(Summary summary, List<ProjectService.Status> statuses, List<Member> members, boolean manager, List<Member> related, List<Long> typeIds) {}
    public record Created(Long id, PlanToTasks.Result plan, int tasks) {}
    public record StatusInput(Long id, @NotBlank @Size(max = 60) String name, @NotNull @Pattern(regexp = "TODO|DOING|DONE") String category) {}
    public record MaintenanceInput(@NotBlank @Size(max = 10) String key, @NotBlank @Size(max = 200) String name) {}

    @GetMapping
    List<Summary> list() {
        return projects.visible().stream().map(this::summary).toList();
    }

    @GetMapping("/{id}")
    Detail get(@PathVariable Long id) {
        ProjectService.Project p = projects.find(id);
        return new Detail(summary(p), projects.statuses(id),
                jdbc.sql("select u.id, u.full_name as name from project_member m join app_user u on u.id = m.user_id where m.project_id = :p and u.active order by u.full_name").param("p", id).query(Member.class).list(),
                projects.manager(), jdbc.sql("select id, name from project where source_id = :p or id = :s order by id").param("p", id).param("s", p.sourceId(), Types.BIGINT).query(Member.class).list(), projects.typeIds(id));
    }

    private Summary summary(ProjectService.Project p) {
        record T(BigDecimal effort, LocalDate plannedStart, LocalDate plannedFinish, int progress, String category, LocalDate dueOn, boolean leaf) {}
        LocalDate today = LocalDate.now();
        List<T> all = jdbc.sql("select effort, planned_start, planned_finish, progress, category, due_on, children = 0 as leaf from task_row where project_id = :p").param("p", p.id()).query(T.class).list();
        List<T> leaves = all.stream().filter(T::leaf).toList();
        long open = leaves.stream().filter(t -> !t.category().equals("DONE")).count();
        return new Summary(p, leaves.size(), open, leaves.stream().filter(t -> !t.category().equals("DONE") && t.dueOn() != null && t.dueOn().isBefore(today)).count(),
                jdbc.sql("select coalesce(sum(w.minutes), 0) from work_log w join task t on t.id = w.task_id where t.project_id = :p").param("p", p.id()).query(Long.class).single(),
                ProjectProgress.of(leaves.stream().map(t -> new ProjectProgress.Task(t.effort() == null || t.effort().signum() == 0 ? 1 : t.effort().doubleValue(), t.plannedStart(), t.plannedFinish(), t.progress())).toList(), today));
    }

    /** planId verilirse detaylı plan işlere dökülür. */
    @PostMapping
    Created create(@Valid @RequestBody ProjectInput in) {
        projects.requireManager();
        if (in.planId() != null && jdbc.sql("select count(*) from project where plan_id = :p").param("p", in.planId()).query(Long.class).single() > 0)
            throw ApiException.rule("Bu plan zaten bir projeye dökülmüş, oradan güncelleyin");
        TemplateController.Template t = in.templateId() == null ? defaultTemplate() : templates.get(in.templateId());
        Long id = projects.create(in.key(), in.name(), "PROJECT", in.customerId(), in.description(), in.startOn(), in.dueOn(), in.planId(), null, flow(t));
        members(id, in.memberIds());
        types(id, in.typeIds() != null ? in.typeIds() : t.data().typeIds());
        // Plandan dökülen projede işler plandan gelir, şablonun yalnızca akışı kullanılır
        if (in.planId() != null) return new Created(id, planToTasks.sync(id, in.planId()), 0);
        return new Created(id, null, templates.apply(id, t, in.startOn(), in.assign() == null ? Map.of() : in.assign()));
    }

    @PutMapping("/{id}")
    void update(@PathVariable Long id, @Valid @RequestBody ProjectInput in) {
        projects.requireManager();
        projects.find(id);
        int n = jdbc.sql("update project set version = version + 1, name = :n, customer_id = :c, description = :d, start_on = :s, due_on = :e where id = :id and version = :v")
                .param("n", in.name().trim()).param("c", in.customerId(), Types.BIGINT).param("d", in.description(), Types.VARCHAR).param("s", in.startOn(), Types.DATE)
                .param("e", in.dueOn(), Types.DATE).param("id", id).param("v", in.version(), Types.BIGINT).update();
        if (n == 0) throw new ApiException(HttpStatus.CONFLICT, "Proje bu sırada başkası tarafından değiştirildi, sayfayı yenileyin");
        members(id, in.memberIds());
        if (in.typeIds() != null) types(id, in.typeIds());
    }

    private TemplateController.Template defaultTemplate() {
        return templates.list().stream().filter(TemplateController.Template::isDefault).findFirst().orElseThrow(() -> ApiException.rule("Varsayılan proje şablonu yok"));
    }

    private static List<String[]> flow(TemplateController.Template t) {
        return t.data().statuses().stream().map(s -> new String[] {s.name().trim(), s.category()}).toList();
    }

    private void types(Long id, List<Long> typeIds) {
        jdbc.sql("update project set type_ids = cast(:t as jsonb) where id = :p").param("t", typeIds.stream().map(String::valueOf).collect(Collectors.joining(",", "[", "]"))).param("p", id).update();
    }

    private void members(Long id, List<Long> ids) {
        Set<Long> known = users.findAllById(ids).stream().map(u -> u.getId()).collect(Collectors.toSet());
        // İşi olan kişi üyelikten çıkarılmaz, yoksa kendi işini göremez
        jdbc.sql("delete from project_member m where project_id = :p and not (user_id = any(:ids)) and not exists (select 1 from task t where t.project_id = :p and t.assignee_id = m.user_id)")
                .param("p", id).param("ids", known.toArray(Long[]::new)).update();
        known.forEach(u -> projects.addMember(id, u));
    }

    @PostMapping("/{id}/sync-plan")
    PlanToTasks.Result syncPlan(@PathVariable Long id) {
        projects.requireManager();
        Long plan = projects.find(id).planId();
        if (plan == null) throw ApiException.rule("Bu proje bir plandan oluşturulmamış");
        return planToTasks.sync(id, plan);
    }

    @PostMapping("/{id}/status/{status}")
    void setStatus(@PathVariable Long id, @PathVariable String status) {
        projects.requireManager();
        projects.find(id);
        if (!Set.of("ACTIVE", "DONE").contains(status)) throw ApiException.notFound("Durum");
        jdbc.sql("update project set status = :s, version = version + 1 where id = :id").param("s", status).param("id", id).update();
    }

    /** Durum akışını listedeki sıraya göre yeniler. İş bulunan durum silinemez. */
    @PutMapping("/{id}/statuses")
    void statuses(@PathVariable Long id, @Valid @NotEmpty @Size(max = 12) @RequestBody List<@Valid StatusInput> in) {
        projects.requireManager();
        projects.find(id);
        ProjectService.checkStatuses(in.stream().map(StatusInput::name).toList(), in.stream().map(StatusInput::category).toList());
        List<ProjectService.Status> old = projects.statuses(id);
        for (ProjectService.Status s : old) {
            Optional<StatusInput> next = in.stream().filter(x -> s.id().equals(x.id())).findFirst();
            boolean used = jdbc.sql("select count(*) from task where status_id = :s").param("s", s.id()).query(Long.class).single() > 0;
            if (used && next.isEmpty()) throw ApiException.rule("\"%s\" durumunda iş var, önce taşıyın".formatted(s.name()));
            if (used && !next.get().category().equals(s.category())) throw ApiException.rule("\"%s\" durumunda iş varken anlamı değiştirilemez".formatted(s.name()));
            if (next.isEmpty()) jdbc.sql("delete from project_status where id = :s").param("s", s.id()).update();
            else jdbc.sql("update project_status set name = 'tmp-' || id where id = :s").param("s", s.id()).update(); // ad takasında çakışmasın
        }
        for (int i = 0; i < in.size(); i++) {
            StatusInput s = in.get(i);
            boolean exists = s.id() != null && old.stream().anyMatch(o -> o.id().equals(s.id()));
            var q = jdbc.sql(exists ? "update project_status set name = :n, category = :c, sort = :o where id = :k" : "insert into project_status (project_id, name, category, sort) values (:k, :n, :c, :o)");
            q.param("k", exists ? s.id() : id).param("n", s.name().trim()).param("c", s.category()).param("o", i + 1).update();
        }
    }

    /** Projeyi kapatıp bağlı bir bakım kaydı açar; bitmemiş işler oraya taşınır, proje rakamları donar. */
    @PostMapping("/{id}/maintenance")
    Created maintenance(@PathVariable Long id, @Valid @RequestBody MaintenanceInput in) {
        projects.requireManager();
        ProjectService.Project p = projects.find(id);
        if (p.kind().equals("MAINTENANCE")) throw ApiException.rule("Bu zaten bir bakım kaydı");
        Long next = projects.create(in.key(), in.name(), "MAINTENANCE", p.customerId(), p.name() + " projesinin bakımı", LocalDate.now(), null, null, id, flow(defaultTemplate()));
        jdbc.sql("insert into project_member (project_id, user_id) select :n, user_id from project_member where project_id = :p on conflict do nothing").param("n", next).param("p", id).update();
        Long todo = projects.first(next, "TODO").id(), doing = projects.first(next, "DOING").id() /* akışta yoksa ilk durum */;
        for (TaskService.Row t : jdbc.sql(TaskService.ROWS + " where project_id = :p and category <> 'DONE' order by sort, id").param("p", id).query(TaskService.Row.class).list()) {
            // Üst işi projede kalan alt iş tek başına taşınır; bitmemiş alt iş varsa üstü de bitmemiştir
            jdbc.sql("update task set project_id = :n, no = :no, status_id = :s, plan_item = null, plan_stage = null, planned_start = null, planned_finish = null, version = version + 1 where id = :t")
                    .param("n", next).param("no", projects.nextNo(next)).param("s", t.category().equals("DOING") ? doing : todo).param("t", t.id()).update();
            jdbc.sql("update task set parent_id = null where parent_id = :t and project_id <> :n").param("t", t.id()).param("n", next).update();
            tasks.log(t.id(), "Bakıma taşındı, eski kodu " + t.code());
        }
        jdbc.sql("update task t set parent_id = null from task u where u.id = t.parent_id and t.project_id = :n and u.project_id <> :n").param("n", next).update();
        jdbc.sql("update project set status = 'DONE', version = version + 1 where id = :p").param("p", id).update();
        return new Created(next, null, 0);
    }
}
