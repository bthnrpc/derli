package com.derli.plan;

import com.derli.common.ApiException;
import com.derli.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/plans")
@RequiredArgsConstructor
@Transactional
public class PlanController {
    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final CurrentUser currentUser;

    public record PlanRow(Long id, Long parentId, Long sourceId, String kind, String name, LocalDate finishOn, Instant updatedAt, String updatedBy) {}
    public record PlanDto(Long id, long version, Long parentId, String name, LocalDate parentFinish, PlanData data) {}
    public record CreateInput(@NotBlank @Size(max = 200) String name) {}
    public record SaveInput(@NotNull Long version, @NotBlank @Size(max = 200) String name, @NotNull @Valid PlanData data) {}
    record Stored(Long id, long version, Long parentId, String name, LocalDate parentFinish, String data) {}

    @GetMapping
    List<PlanRow> list() {
        return jdbc.sql("select id, parent_id, source_id, kind, name, finish_on, updated_at, updated_by from plan where not archived order by coalesce(parent_id, id) desc, id")
                .query((rs, i) -> new PlanRow(rs.getLong("id"), (Long) rs.getObject("parent_id"), (Long) rs.getObject("source_id"),
                        rs.getString("kind"), rs.getString("name"),
                        rs.getObject("finish_on", LocalDate.class), rs.getTimestamp("updated_at").toInstant(), rs.getString("updated_by"))).list();
    }

    @GetMapping("/{id}")
    PlanDto get(@PathVariable Long id) {
        Stored s = jdbc.sql("""
                select p.id, p.version, p.parent_id, p.name, m.finish_on as parent_finish, p.data::text as data
                from plan p left join plan m on m.id = p.parent_id where p.id = :id and p.kind = 'ROUGH' and not p.archived
                """).param("id", id).query(Stored.class).optional().orElseThrow(() -> ApiException.notFound("Plan"));
        return new PlanDto(s.id(), s.version(), s.parentId(), s.name(), s.parentFinish(), json.readValue(s.data(), PlanData.class));
    }

    @PostMapping
    PlanDto create(@Valid @RequestBody CreateInput in) {
        return get(insert(in.name(), null, template()));
    }

    /** Bu planın aşama, ekip, varsayım ve takvimi yeni planların başlangıcı olur; işler kopyalanmaz. */
    @PutMapping("/template")
    void saveTemplate(@Valid @RequestBody PlanData data) {
        PlanData d = check(data);
        jdbc.sql("update app_settings set plan_template = cast(:t as jsonb) where id = 1")
                .param("t", json.writeValueAsString(new PlanData(d.start(), d.flow(), d.calendar(), d.stages(), d.teams(), List.of()))).update();
    }

    /** Çalışma düzeni girilmişse yeni planlar onu kullanır; tarihe bağlı fazla mesai dönemleri şablondan kalır. */
    PlanData template() {
        PlanData t = savedTemplate();
        return jdbc.sql("select work_calendar::text from app_settings where id = 1 and work_calendar is not null").query(String.class).optional()
                .map(c -> json.readValue(c, PlanData.CalendarSpec.class))
                .map(c -> new PlanData(t.start(), t.flow(), new PlanData.CalendarSpec(c.hoursPerManDay(), c.week(), c.officialHolidays(), c.extraDaysOff(), c.workedHolidays(),
                        t.calendar().overtime(), c.weeklyLimitHours(), c.yearlyOvertimeLimit()), t.stages(), t.teams(), t.items()))
                .orElse(t);
    }

    private PlanData savedTemplate() {
        return jdbc.sql("select plan_template::text from app_settings where id = 1 and plan_template is not null").query(String.class).optional()
                .map(t -> json.readValue(t, PlanData.class))
                .map(d -> new PlanData(LocalDate.now(), d.flow(), d.calendar(), d.stages(), d.teams(), List.of()))
                .orElseGet(() -> PlanDefaults.software(LocalDate.now()));
    }

    /** Senaryo: ana planın kopyası. Senaryonun senaryosu da ana plana bağlanır. */
    @PostMapping("/{id}/copy")
    PlanDto copy(@PathVariable Long id, @Valid @RequestBody CreateInput in) {
        PlanDto source = get(id);
        return get(insert(in.name(), source.parentId() != null ? source.parentId() : source.id(), source.data()));
    }

    @PutMapping("/{id}")
    PlanDto save(@PathVariable Long id, @Valid @RequestBody SaveInput in) {
        PlanData data = check(in.data());
        int n = jdbc.sql("""
                update plan set name = :name, data = cast(:data as jsonb), finish_on = :finish, updated_at = :at, updated_by = :by, version = version + 1
                where id = :id and version = :version and kind = 'ROUGH' and not archived
                """).param("name", in.name().trim()).param("data", json.writeValueAsString(data)).param("finish", PlanEngine.calculate(data).finish(), java.sql.Types.DATE)
                .param("at", Instant.now().atOffset(ZoneOffset.UTC)).param("by", currentUser.get().getFullName())
                .param("id", id).param("version", in.version()).update();
        if (n == 0) {
            get(id); // yoksa 404
            throw new ApiException(HttpStatus.CONFLICT, "Plan bu sırada başkası tarafından değiştirildi, sayfayı yenileyin");
        }
        return get(id);
    }

    @PostMapping("/{id}/archive")
    void archive(@PathVariable Long id) {
        jdbc.sql("update plan set archived = true where (id = :id or parent_id = :id) and kind = 'ROUGH'").param("id", id).update();
    }

    /** Kaydetmeden hesaplar; ekran her değişiklikte çağırır. */
    @PostMapping("/calculate")
    PlanResult calculate(@Valid @RequestBody PlanData data) {
        return PlanEngine.calculate(check(data));
    }

    @PostMapping("/suggest")
    List<PlanResult.Suggestion> suggest(@Valid @RequestBody PlanData data) {
        return PlanAdvisor.suggest(check(data));
    }

    @GetMapping("/holidays")
    List<PlanData.DayOff> holidays(@RequestParam @Min(2000) @Max(2070) int year) {
        if (year < 2000 || year > 2070) throw ApiException.rule("Yıl 2000 ile 2070 arasında olmalı");
        return Holidays.of(year).stream().sorted(java.util.Comparator.comparing(PlanData.DayOff::date)).toList();
    }

    /** Motorun varsaydığı tutarlılık: tekil anahtarlar, yalnızca önceki aşamaya bağlanan aşamalar. */
    private static PlanData check(PlanData d) {
        if (d.start().getYear() < 2000 || d.start().getYear() > 2070) throw ApiException.rule("Plan başlangıcı 2000 ile 2070 arasında olmalı");
        unique(d.items().stream().map(PlanData.Item::key).toList(), "iş");
        unique(d.teams().stream().map(PlanData.Team::key).toList(), "ekip");
        d.teams().forEach(t -> unique(t.members().stream().map(PlanData.Member::key).toList(), "kişi"));
        stageOrder(d.stages().stream().map(PlanData.Stage::key).toList(), d.stages().stream().map(PlanData.Stage::after).toList());
        return d;
    }

    static void stageOrder(List<String> keys, List<List<String>> after) {
        unique(keys, "aşama");
        for (int i = 0; i < keys.size(); i++)
            if (!keys.subList(0, i).containsAll(after.get(i))) throw ApiException.rule("Bir aşama yalnızca kendinden önceki aşamaları bekleyebilir");
    }

    static void unique(List<String> keys, String what) {
        if (keys.stream().distinct().count() != keys.size()) throw ApiException.rule("Aynı %s iki kez eklenmiş".formatted(what));
    }

    private Long insert(String name, Long parentId, PlanData data) {
        return jdbc.sql("""
                insert into plan (name, parent_id, finish_on, data, updated_at, updated_by)
                values (:name, :parent, :finish, cast(:data as jsonb), :at, :by) returning id
                """).param("name", name.trim()).param("parent", parentId, java.sql.Types.BIGINT)
                .param("finish", PlanEngine.calculate(data).finish(), java.sql.Types.DATE).param("data", json.writeValueAsString(data))
                .param("at", Instant.now().atOffset(ZoneOffset.UTC)).param("by", currentUser.get().getFullName())
                .query(Long.class).single();
    }
}
