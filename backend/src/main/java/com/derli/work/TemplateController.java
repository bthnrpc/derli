package com.derli.work;

import com.derli.common.ApiException;
import com.derli.plan.PlanData;
import com.derli.plan.PlanDefaults;
import com.derli.plan.WorkDays;
import com.derli.settings.Definitions;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;

/** Hazır işli proje şablonu. İşler kişiye değil göreve bağlıdır; proje açılırken her göreve bir kişi seçilir. */
@RestController
@RequestMapping("/api/templates")
@RequiredArgsConstructor
@Transactional
public class TemplateController {
    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final Definitions definitions;
    private final ProjectService projects;
    private final TaskService tasks;
    private final Notifier notifier;

    public record StatusSpec(@NotBlank @Size(max = 60) String name, @NotNull @Pattern(regexp = "TODO|DOING|DONE") String category) {}
    /** startDay: proje başladıktan kaç iş günü sonra başlar (0 ilk gün), days: kaç iş günü sürer. */
    public record TaskSpec(@NotBlank @Size(max = 40) String key, @NotBlank @Size(max = 300) String title, @Size(max = 4000) String description, Long typeId, @Size(max = 60) String role,
                           @Size(max = 40) String parentKey, @Min(0) @Max(2000) int startDay, @Min(1) @Max(2000) int days, @PositiveOrZero @Digits(integer = 6, fraction = 2) BigDecimal effort,
                           @Pattern(regexp = "LOW|NORMAL|HIGH|URGENT") String priority, List<@NotBlank String> after, List<@NotBlank @Size(max = 60) String> labels) {}
    public record Data(@NotEmpty @Size(max = 12) List<@Valid StatusSpec> statuses, @NotNull List<@NotNull Long> typeIds, @NotNull @Size(max = 500) List<@Valid TaskSpec> tasks) {}
    public record Template(Long id, String name, String description, boolean isDefault, boolean active, Data data) {}
    public record Input(@NotBlank @Size(max = 120) String name, @Size(max = 500) String description, boolean isDefault, boolean active, @NotNull @Valid Data data) {}
    public record FromProject(@NotBlank @Size(max = 120) String name) {}
    public record Created(Long id) {}

    @GetMapping
    List<Template> list() {
        return jdbc.sql("select id, name, description, is_default, active, data::text from project_template order by is_default desc, tr_norm(name)").query((rs, i) -> new Template(rs.getLong(1),
                rs.getString(2), rs.getString(3), rs.getBoolean(4), rs.getBoolean(5), json.readValue(rs.getString(6), Data.class))).list();
    }

    @GetMapping("/{id}")
    Template get(@PathVariable Long id) {
        return list().stream().filter(t -> t.id().equals(id)).findFirst().orElseThrow(() -> ApiException.notFound("Şablon"));
    }

    @PostMapping
    Created create(@Valid @RequestBody Input in) {
        check(in.data());
        if (in.isDefault()) clearDefault();
        return new Created(jdbc.sql("insert into project_template (name, description, is_default, active, data) values (:n, :d, :f, :a, cast(:j as jsonb)) returning id").param("n", in.name().trim())
                .param("d", in.description(), Types.VARCHAR).param("f", in.isDefault()).param("a", in.active() || in.isDefault()).param("j", json.writeValueAsString(in.data())).query(Long.class).single());
    }

    @PutMapping("/{id}")
    Created update(@PathVariable Long id, @Valid @RequestBody Input in) {
        Template old = get(id);
        check(in.data());
        if (old.isDefault() && !in.isDefault()) throw ApiException.rule("Varsayılan şablon kaldırılamaz, başka bir şablonu varsayılan yapın");
        if (in.isDefault()) clearDefault();
        jdbc.sql("update project_template set name = :n, description = :d, is_default = :f, active = :a, data = cast(:j as jsonb) where id = :id").param("n", in.name().trim())
                .param("d", in.description(), Types.VARCHAR).param("f", in.isDefault()).param("a", in.active() || in.isDefault()).param("j", json.writeValueAsString(in.data())).param("id", id).update();
        return new Created(id);
    }

    @DeleteMapping("/{id}")
    void delete(@PathVariable Long id) {
        if (get(id).isDefault()) throw ApiException.rule("Varsayılan şablon silinemez");
        jdbc.sql("delete from project_template where id = :id").param("id", id).update();
    }

    /** Yürüyen veya biten bir projeden şablon çıkarır. Görev adı, işi yapan kişinin unvanından gelir. */
    @PostMapping("/from-project/{projectId}")
    Created fromProject(@PathVariable Long projectId, @Valid @RequestBody FromProject in) {
        ProjectService.Project p = projects.find(projectId);
        List<TaskService.Row> rows = jdbc.sql(TaskService.ROWS + " where project_id = :p order by sort, id").param("p", projectId).query(TaskService.Row.class).list();
        WorkDays days = days();
        LocalDate start = rows.stream().map(TaskService.Row::startOn).filter(Objects::nonNull).min(LocalDate::compareTo).orElse(p.startOn() != null ? p.startOn() : LocalDate.now());
        Map<Long, String> role = jdbc.sql("select user_id, coalesce(nullif(title, ''), name) from person where user_id is not null").query((rs, i) -> Map.entry(rs.getLong(1), rs.getString(2))).list()
                .stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        Map<Long, List<String>> after = new HashMap<>();
        jdbc.sql("select l.from_id, l.to_id from task_link l join task t on t.id = l.to_id where l.kind = 'BLOCKS' and t.project_id = :p").param("p", projectId)
                .query((rs, i) -> after.computeIfAbsent(rs.getLong(2), k -> new ArrayList<>()).add("t" + rs.getLong(1))).list();
        Set<String> keys = rows.stream().map(r -> "t" + r.id()).collect(Collectors.toSet());
        List<TaskSpec> specs = rows.stream().map(r -> {
            LocalDate from = r.startOn() != null ? r.startOn() : start;
            int length = r.dueOn() == null || r.dueOn().isBefore(from) ? 1 : Math.max(1, days.between(from, r.dueOn().plusDays(1)));
            String text = jdbc.sql("select coalesce(description, '') from task where id = :i").param("i", r.id()).query(String.class).single();
            return new TaskSpec("t" + r.id(), r.title(), text.length() > 4000 ? text.substring(0, 4000) : text, r.typeId(), r.assigneeId() == null ? null : role.getOrDefault(r.assigneeId(), r.assigneeName()),
                    r.parentId() == null ? null : "t" + r.parentId(), days.between(start, from), length, r.effort(), r.priority(),
                    after.getOrDefault(r.id(), List.of()).stream().filter(keys::contains).toList(), r.labels().isEmpty() ? List.of() : List.of(r.labels().split(",")));
        }).toList();
        Data data = new Data(projects.statuses(projectId).stream().map(s -> new StatusSpec(s.name(), s.category())).toList(), projects.typeIds(projectId), specs);
        return create(new Input(in.name(), p.name() + " projesinden", false, true, data));
    }

    private void clearDefault() {
        jdbc.sql("update project_template set is_default = false where is_default").update();
    }

    private void check(Data d) {
        ProjectService.checkStatuses(d.statuses().stream().map(StatusSpec::name).toList(), d.statuses().stream().map(StatusSpec::category).toList());
        Set<Long> types = definitions.all().stream().filter(x -> x.kind() == Definitions.Kind.TASK_TYPE).map(Definitions.Definition::id).collect(Collectors.toSet());
        if (!types.containsAll(d.typeIds())) throw ApiException.notFound("İş türü");
        Map<String, TaskSpec> byKey = new LinkedHashMap<>();
        for (TaskSpec t : d.tasks()) if (byKey.put(t.key(), t) != null) throw ApiException.rule("Aynı iş iki kez yazılmış");
        for (TaskSpec t : d.tasks()) {
            if (t.typeId() != null && !types.contains(t.typeId())) throw ApiException.notFound("İş türü");
            Set<String> seen = new HashSet<>(Set.of(t.key()));
            for (String p = t.parentKey(); p != null; p = byKey.get(p).parentKey())
                if (!byKey.containsKey(p) || !seen.add(p)) throw ApiException.rule("\"%s\" işinin üst işi hatalı".formatted(t.title()));
            for (String a : list(t.after())) if (!byKey.containsKey(a) || a.equals(t.key())) throw ApiException.rule("\"%s\" işinin beklediği iş hatalı".formatted(t.title()));
        }
    }

    private static <T> List<T> list(List<T> l) {
        return l == null ? List.of() : l;
    }

    private WorkDays days() {
        return new WorkDays(jdbc.sql("select work_calendar::text from app_settings where id = 1 and work_calendar is not null").query(String.class).optional()
                .map(c -> json.readValue(c, PlanData.CalendarSpec.class)).orElseGet(PlanDefaults::calendar));
    }

    /** Şablondaki işleri açar, sıralar, bağlar ve görev sahiplerine atar. */
    int apply(Long projectId, Template t, LocalDate startOn, Map<String, Long> assign) {
        WorkDays days = days();
        LocalDate start = startOn != null ? startOn : LocalDate.now();
        Long firstType = definitions.all().stream().filter(x -> x.kind() == Definitions.Kind.TASK_TYPE && x.active() && (t.data().typeIds().isEmpty() || t.data().typeIds().contains(x.id())))
                .findFirst().orElseThrow(() -> ApiException.rule("Önce Ayarlar, Projeler bölümünden bir iş türü ekleyin")).id();
        Map<String, Long> ids = new HashMap<>();
        Map<Long, Integer> count = new LinkedHashMap<>();
        List<TaskSpec> left = new ArrayList<>(t.data().tasks());
        LocalDate end = null;
        while (!left.isEmpty()) {
            List<TaskSpec> ready = left.stream().filter(x -> x.parentKey() == null || ids.containsKey(x.parentKey())).toList();
            if (ready.isEmpty()) throw ApiException.rule("Şablondaki üst işler hatalı");
            for (TaskSpec s : ready) {
                Long user = s.role() == null ? null : assign.get(s.role());
                LocalDate from = days.nth(start, s.startDay()), to = days.nth(start, s.startDay() + s.days() - 1);
                Long id = tasks.create(projectId, new TaskService.Fields(s.parentKey() == null ? null : ids.get(s.parentKey()), s.title(), s.description(), s.typeId() != null ? s.typeId() : firstType,
                        s.priority() == null ? "NORMAL" : s.priority(), null, user, from, to, s.effort(), 0, list(s.labels())), true);
                // Şablon takvimi aynı zamanda plandır; ilerleme buna göre ölçülür
                jdbc.sql("update task set planned_start = start_on, planned_finish = due_on where id = :i").param("i", id).update();
                ids.put(s.key(), id);
                if (user != null) count.merge(user, 1, Integer::sum);
                if (end == null || to.isAfter(end)) end = to;
            }
            left.removeAll(ready);
        }
        for (TaskSpec s : t.data().tasks()) for (String a : list(s.after())) tasks.link(ids.get(a), ids.get(s.key()), "BLOCKS");
        if (end != null) jdbc.sql("update project set due_on = coalesce(due_on, :e), start_on = coalesce(start_on, :s) where id = :p").param("e", end).param("s", start).param("p", projectId).update();
        String name = projects.find(projectId).name();
        count.forEach((u, n) -> notifier.send(List.of(u), "%s projesinde size %d iş atandı".formatted(name, n), "/projeler/" + projectId));
        return ids.size();
    }
}
