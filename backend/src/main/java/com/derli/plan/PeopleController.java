package com.derli.plan;

import com.derli.common.ApiException;
import com.derli.plan.DetailData.Skill;
import com.derli.plan.PlanData.Range;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/** Ortak kişi ve ekip listesi; detaylı planlar buradan beslenir. */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
@Transactional
public class PeopleController {
    private final JdbcClient jdbc;
    private final ObjectMapper json;

    public record TeamDto(Long id, String name) {}
    public record TeamInput(@NotBlank @Size(max = 80) String name) {}
    public record PersonDto(Long id, String name, int annualLeaveDays, List<Skill> skills, List<Range> leaves, boolean active, Long userId, String userName,
                            String title, String phone, String email, LocalDate startedOn, LocalDate leftOn, String note, List<Double> workWeek,
                            Long departmentId, String departmentName, Long employmentTypeId, String emergencyName, String emergencyPhone) {}
    public record PersonInput(@NotBlank @Size(max = 120) String name, @Min(0) @Max(200) int annualLeaveDays,
                              @NotNull @Size(max = 30) List<@Valid Skill> skills, boolean active, Long userId, @Size(max = 120) String title,
                              @Size(max = 40) String phone, @Email @Size(max = 120) String email, LocalDate startedOn, LocalDate leftOn, @Size(max = 1000) String note,
                              @Size(min = 7, max = 7) List<@NotNull @DecimalMin("0") @DecimalMax("24") Double> workWeek,
                              Long departmentId, Long employmentTypeId, @Size(max = 120) String emergencyName, @Size(max = 40) String emergencyPhone) {}

    @GetMapping("/teams")
    public List<TeamDto> teams() {
        return jdbc.sql("select id, name from work_team order by id").query(TeamDto.class).list();
    }

    @PostMapping("/teams")
    TeamDto createTeam(@Valid @RequestBody TeamInput in) {
        Long id = jdbc.sql("insert into work_team (name) values (:n) returning id").param("n", in.name().trim()).query(Long.class).single();
        return new TeamDto(id, in.name().trim());
    }

    @PutMapping("/teams/{id}")
    TeamDto renameTeam(@PathVariable Long id, @Valid @RequestBody TeamInput in) {
        if (jdbc.sql("update work_team set name = :n where id = :id").param("n", in.name().trim()).param("id", id).update() == 0)
            throw ApiException.notFound("Ekip");
        return new TeamDto(id, in.name().trim());
    }

    @GetMapping("/people")
    public List<PersonDto> people() {
        Map<Long, List<Range>> leaves = new HashMap<>();
        jdbc.sql("select person_id, from_day, to_day from leave_request where status = 'APPROVED' and not half_day order by from_day").query((rs, i) -> leaves
                .computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(new Range(rs.getObject(2, LocalDate.class), rs.getObject(3, LocalDate.class)))).list();
        return jdbc.sql("""
                select p.id, p.name, p.annual_leave_days, p.skills::text, p.active, p.user_id, u.full_name, p.title, p.phone, p.email, p.started_on, p.left_on, p.note, p.work_week::text,
                       p.department_id, d.name, p.employment_type_id, p.emergency_name, p.emergency_phone
                from person p left join app_user u on u.id = p.user_id left join department d on d.id = p.department_id order by p.active desc, tr_norm(p.name)
                """).query((rs, i) -> new PersonDto(rs.getLong(1), rs.getString(2), rs.getInt(3), json.readValue(rs.getString(4), new TypeReference<List<Skill>>() {}),
                leaves.getOrDefault(rs.getLong(1), List.of()), rs.getBoolean(5), (Long) rs.getObject(6), rs.getString(7), rs.getString(8), rs.getString(9), rs.getString(10),
                rs.getObject(11, LocalDate.class), rs.getObject(12, LocalDate.class), rs.getString(13),
                rs.getString(14) == null ? null : json.readValue(rs.getString(14), new TypeReference<List<Double>>() {}),
                (Long) rs.getObject(15), rs.getString(16), (Long) rs.getObject(17), rs.getString(18), rs.getString(19))).list();
    }

    @PostMapping("/people")
    Created createPerson(@Valid @RequestBody PersonInput in) {
        return save("""
                insert into person (name, annual_leave_days, skills, active, user_id, title, phone, email, started_on, left_on, note, work_week,
                  department_id, employment_type_id, emergency_name, emergency_phone)
                values (:n, :d, cast(:s as jsonb), :a, :u, :t, :p, :e, :so, :lo, :no, cast(:w as jsonb), :de, :et, :en, :ep) returning id
                """, in, null);
    }

    @PutMapping("/people/{id}")
    Created updatePerson(@PathVariable Long id, @Valid @RequestBody PersonInput in) {
        return save("""
                update person set name = :n, annual_leave_days = :d, skills = cast(:s as jsonb), active = :a, user_id = :u, title = :t, phone = :p, email = :e, started_on = :so, left_on = :lo, note = :no, work_week = cast(:w as jsonb),
                  department_id = :de, employment_type_id = :et, emergency_name = :en, emergency_phone = :ep
                where id = :id returning id
                """, in, id);
    }

    public record Created(Long id) {}

    private Created save(String sql, PersonInput in, Long id) {
        if (!teams().stream().map(TeamDto::id).toList().containsAll(in.skills().stream().map(Skill::teamId).toList())) throw ApiException.notFound("Ekip");
        if (in.startedOn() != null && in.leftOn() != null && in.leftOn().isBefore(in.startedOn())) throw ApiException.rule("Ayrılış, işe girişten önce olamaz");
        if (in.userId() != null && jdbc.sql("select count(*) from person where user_id = :u and id <> :id").param("u", in.userId()).param("id", id == null ? 0L : id).query(Long.class).single() > 0)
            throw ApiException.rule("Bu giriş hesabı başka bir çalışana bağlı");
        var q = jdbc.sql(sql).param("n", in.name().trim()).param("d", in.annualLeaveDays()).param("s", json.writeValueAsString(in.skills())).param("a", in.active())
                .param("u", in.userId(), Types.BIGINT).param("t", in.title(), Types.VARCHAR).param("p", in.phone(), Types.VARCHAR).param("e", in.email(), Types.VARCHAR)
                .param("so", in.startedOn(), Types.DATE).param("lo", in.leftOn(), Types.DATE).param("no", in.note(), Types.VARCHAR)
                .param("w", in.workWeek() == null ? null : json.writeValueAsString(in.workWeek()), Types.VARCHAR)
                .param("de", in.departmentId(), Types.BIGINT).param("et", in.employmentTypeId(), Types.BIGINT).param("en", in.emergencyName(), Types.VARCHAR).param("ep", in.emergencyPhone(), Types.VARCHAR);
        if (id != null) q = q.param("id", id);
        return new Created(q.query(Long.class).optional().orElseThrow(() -> ApiException.notFound("Çalışan")));
    }
}
