package com.derli.plan;

import com.derli.common.ApiException;
import com.derli.plan.DetailData.*;
import com.derli.plan.PlanResult.Finding;
import com.derli.plan.PlanResult.Level;
import com.derli.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/details")
@RequiredArgsConstructor
@Transactional
public class DetailController {
    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final CurrentUser currentUser;
    private final PeopleController people;
    private final PlanController plans;

    public record DetailDto(Long id, long version, Long parentId, String name, LocalDate parentFinish, Source source, DetailData data) {}
    /** Kaba plan özeti; detay toplamı bununla karşılaştırılır. */
    public record Source(Long id, String name, LocalDate finish, double effort, Map<String, Double> effortByItem) {}
    public record CreateInput(@NotBlank @Size(max = 200) String name, Long sourceId) {}
    public record SaveInput(@NotNull Long version, @NotBlank @Size(max = 200) String name, @NotNull @Valid DetailData data) {}
    record Stored(Long id, long version, Long parentId, Long sourceId, String name, LocalDate parentFinish, String data) {}

    @GetMapping("/{id}")
    public DetailDto get(@PathVariable Long id) {
        Stored s = stored(id);
        return new DetailDto(s.id(), s.version(), s.parentId(), s.name(), s.parentFinish(), source(s.sourceId()), refresh(json.readValue(s.data(), DetailData.class)));
    }

    /** Kaba plandan açılırsa aşamalar, takvim ve işler (faz olarak) gelir; kişiler ortak listeden eklenir. */
    @PostMapping
    DetailDto create(@Valid @RequestBody CreateInput in) {
        PlanData base = in.sourceId() == null ? plans.template()
                : json.readValue(jdbc.sql("select data::text from plan where id = :id and kind = 'ROUGH' and not archived").param("id", in.sourceId())
                        .query(String.class).optional().orElseThrow(() -> ApiException.notFound("Kaba plan")), PlanData.class);
        Map<String, Long> teamByName = people.teams().stream().collect(Collectors.toMap(t -> t.name().toLowerCase(Locale.of("tr")), PeopleController.TeamDto::id));
        // Detayda iş paketleri küçüktür: aşama, öncekinin bitmesini bekler ve risk payı satıra eklenmez
        List<Stage> stages = base.stages().stream().map(s -> new Stage(s.key(), s.name(), teamByName.get(s.name().toLowerCase(Locale.of("tr"))), s.after(),
                new PlanData.Params(s.params().decay(), 0.0, 0.0, 0.0))).toList();
        List<Person> crew = people.people().stream().filter(p -> p.active() && p.skills().stream().anyMatch(k -> stages.stream().anyMatch(s -> k.teamId().equals(s.teamId()))))
                .map(p -> new Person("p" + p.id(), p.id(), p.name(), p.skills(), List.of(new Period(null, null, 1, 1)), p.leaves(), p.annualLeaveDays())).toList();
        DetailData data = new DetailData(base.start(), Priority.ORDER, 1, base.calendar(), stages, crew,
                base.items().stream().map(i -> new Group(i.key(), i.name(), List.of())).toList(), List.of());
        return get(insert(in.name(), null, in.sourceId(), data));
    }

    @PostMapping("/{id}/copy")
    DetailDto copy(@PathVariable Long id, @Valid @RequestBody PlanController.CreateInput in) {
        Stored s = stored(id);
        return get(insert(in.name(), s.parentId() != null ? s.parentId() : s.id(), s.sourceId(), refresh(json.readValue(s.data(), DetailData.class))));
    }

    @PutMapping("/{id}")
    DetailDto save(@PathVariable Long id, @Valid @RequestBody SaveInput in) {
        DetailData data = refresh(check(in.data()));
        int n = jdbc.sql("""
                update plan set name = :name, data = cast(:data as jsonb), finish_on = :finish, updated_at = :at, updated_by = :by, version = version + 1
                where id = :id and version = :version and kind = 'DETAIL' and not archived
                """).param("name", in.name().trim()).param("data", json.writeValueAsString(data))
                .param("finish", DetailEngine.calculate(data).finish(), java.sql.Types.DATE).param("at", Instant.now().atOffset(ZoneOffset.UTC))
                .param("by", currentUser.get().getFullName()).param("id", id).param("version", in.version()).update();
        if (n == 0) {
            stored(id); // yoksa 404
            throw new ApiException(HttpStatus.CONFLICT, "Plan bu sırada başkası tarafından değiştirildi, sayfayı yenileyin");
        }
        return get(id);
    }

    @PostMapping("/{id}/archive")
    void archive(@PathVariable Long id) {
        jdbc.sql("update plan set archived = true where (id = :id or parent_id = :id) and kind = 'DETAIL'").param("id", id).update();
    }

    /** id: kişilerin diğer planlardaki yükü hesaplanırken bu plan ve senaryoları sayılmasın diye. */
    @PostMapping("/{id}/calculate")
    DetailResult calculate(@PathVariable Long id, @Valid @RequestBody DetailData data) {
        DetailResult r = DetailEngine.calculate(check(data));
        List<Finding> all = new ArrayList<>(overbooked(id, data, r));
        all.addAll(r.findings());
        all.sort(Comparator.comparing(Finding::level));
        return new DetailResult(r.start(), r.finish(), r.totalEffort(), r.workDays(), r.items(), r.people(), r.months(), all);
    }

    @PostMapping("/{id}/suggest")
    List<DetailResult.Suggestion> suggest(@PathVariable Long id, @Valid @RequestBody DetailData data) {
        return DetailAdvisor.suggest(check(data), people.teams().stream().collect(Collectors.toMap(PeopleController.TeamDto::id, PeopleController.TeamDto::name)));
    }

    /** Aynı kişi aynı günlerde birden çok ana planda toplam %100'den fazla zaman ayırmışsa bildirir. Senaryolar sayılmaz. */
    private List<Finding> overbooked(Long id, DetailData data, DetailResult r) {
        if (r.start() == null) return List.of();
        Stored me = stored(id);
        Long root = me.parentId() != null ? me.parentId() : me.id();
        record Other(String name, LocalDate finish, DetailData data) {}
        List<Other> others = jdbc.sql("""
                select name, finish_on, data::text from plan
                where kind = 'DETAIL' and parent_id is null and not archived and id <> :root and finish_on >= :start
                """).param("root", root).param("start", r.start())
                .query((rs, i) -> new Other(rs.getString(1), rs.getObject(2, LocalDate.class), json.readValue(rs.getString(3), DetailData.class))).list();
        List<Finding> out = new ArrayList<>();
        for (Person p : data.people()) {
            if (p.personId() == null) continue;
            double worst = 1;
            LocalDate from = null, to = null;
            Set<String> where = new LinkedHashSet<>();
            for (LocalDate d = r.start(); !d.isAfter(r.finish()); d = d.plusDays(1)) {
                double sum = p.shareOn(d);
                if (sum <= 0) continue;
                List<String> names = new ArrayList<>();
                for (Other o : others) {
                    if (d.isBefore(o.data().start()) || d.isAfter(o.finish())) continue;
                    for (Person q : o.data().people())
                        if (p.personId().equals(q.personId()) && q.shareOn(d) > 0) {
                            sum += q.shareOn(d);
                            names.add(o.name());
                        }
                }
                if (sum <= 1.0001) continue;
                worst = Math.max(worst, sum);
                where.addAll(names);
                if (from == null) from = d;
                to = d;
            }
            if (from != null)
                out.add(new Finding(Level.ERROR, null, "%s aynı anda başka planda da çalışıyor (%s). %s – %s arasında toplam zamanı %%%d'e çıkıyor."
                        .formatted(p.name(), String.join(", ", where), tr(from), tr(to), Math.round(worst * 100))));
        }
        return out;
    }

    private static String tr(LocalDate d) {
        return d.format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", Locale.of("tr")));
    }

    /** Ortak listedeki ad, beceri ve izin değişiklikleri plana yansır. */
    private DetailData refresh(DetailData d) {
        Map<Long, PeopleController.PersonDto> now = people.people().stream().collect(Collectors.toMap(PeopleController.PersonDto::id, p -> p));
        return d.with(d.priority(), d.maxCrew(), d.calendar(), d.people().stream().map(p -> {
            var x = p.personId() == null ? null : now.get(p.personId());
            return x == null ? p : new Person(p.key(), p.personId(), x.name(), x.skills(), p.periods(), x.leaves(), x.annualLeaveDays());
        }).toList(), d.groups());
    }

    private Source source(Long id) {
        if (id == null) return null;
        return jdbc.sql("select name, finish_on, data::text from plan where id = :id").param("id", id).query((rs, i) -> {
            PlanData d = json.readValue(rs.getString(3), PlanData.class);
            Map<String, Double> effort = new LinkedHashMap<>();
            d.items().forEach(x -> effort.put(x.key(), x.effort().values().stream().mapToDouble(v -> v).sum()));
            return new Source(id, rs.getString(1), rs.getObject(2, LocalDate.class), effort.values().stream().mapToDouble(v -> v).sum(), effort);
        }).single();
    }

    private Stored stored(Long id) {
        return jdbc.sql("""
                select p.id, p.version, p.parent_id, p.source_id, p.name, m.finish_on as parent_finish, p.data::text as data
                from plan p left join plan m on m.id = p.parent_id where p.id = :id and p.kind = 'DETAIL' and not p.archived
                """).param("id", id).query(Stored.class).optional().orElseThrow(() -> ApiException.notFound("Detaylı plan"));
    }

    private Long insert(String name, Long parentId, Long sourceId, DetailData data) {
        return jdbc.sql("""
                insert into plan (name, parent_id, source_id, kind, finish_on, data, updated_at, updated_by)
                values (:name, :parent, :source, 'DETAIL', :finish, cast(:data as jsonb), :at, :by) returning id
                """).param("name", name.trim()).param("parent", parentId, java.sql.Types.BIGINT).param("source", sourceId, java.sql.Types.BIGINT)
                .param("finish", DetailEngine.calculate(data).finish(), java.sql.Types.DATE).param("data", json.writeValueAsString(data))
                .param("at", Instant.now().atOffset(ZoneOffset.UTC)).param("by", currentUser.get().getFullName()).query(Long.class).single();
    }

    private static DetailData check(DetailData d) {
        if (d.start().getYear() < 2000 || d.start().getYear() > 2070) throw ApiException.rule("Plan başlangıcı 2000 ile 2070 arasında olmalı");
        PlanController.unique(d.items().stream().map(Item::key).toList(), "iş");
        PlanController.unique(d.people().stream().map(Person::key).toList(), "kişi");
        PlanController.unique(d.people().stream().map(Person::personId).filter(Objects::nonNull).map(String::valueOf).toList(), "kişi");
        PlanController.unique(d.groups().stream().map(Group::key).toList(), "faz");
        PlanController.stageOrder(d.stages().stream().map(Stage::key).toList(), d.stages().stream().map(Stage::after).toList());
        return d;
    }
}
