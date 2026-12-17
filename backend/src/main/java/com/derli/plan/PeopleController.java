package com.derli.plan;

import com.derli.common.ApiException;
import com.derli.plan.DetailData.Skill;
import com.derli.plan.PlanData.Range;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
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
    public record PersonDto(Long id, String name, int annualLeaveDays, List<Skill> skills, List<Range> leaves, boolean active) {}
    public record PersonInput(@NotBlank @Size(max = 120) String name, @Min(0) @Max(200) int annualLeaveDays,
                              @NotNull @Size(max = 30) List<@Valid Skill> skills, @NotNull @Size(max = 200) List<@Valid Range> leaves, boolean active) {}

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
        return jdbc.sql("select id, name, annual_leave_days, skills::text, leaves::text, active from person order by active desc, tr_norm(name)")
                .query((rs, i) -> new PersonDto(rs.getLong(1), rs.getString(2), rs.getInt(3), json.readValue(rs.getString(4), new TypeReference<List<Skill>>() {}),
                        json.readValue(rs.getString(5), new TypeReference<List<Range>>() {}), rs.getBoolean(6))).list();
    }

    @PostMapping("/people")
    void createPerson(@Valid @RequestBody PersonInput in) {
        save("insert into person (name, annual_leave_days, skills, leaves, active) values (:n, :d, cast(:s as jsonb), cast(:l as jsonb), :a)", in, null);
    }

    @PutMapping("/people/{id}")
    void updatePerson(@PathVariable Long id, @Valid @RequestBody PersonInput in) {
        save("update person set name = :n, annual_leave_days = :d, skills = cast(:s as jsonb), leaves = cast(:l as jsonb), active = :a where id = :id", in, id);
    }

    private void save(String sql, PersonInput in, Long id) {
        if (!teams().stream().map(TeamDto::id).toList().containsAll(in.skills().stream().map(Skill::teamId).toList())) throw ApiException.notFound("Ekip");
        var q = jdbc.sql(sql).param("n", in.name().trim()).param("d", in.annualLeaveDays()).param("s", json.writeValueAsString(in.skills()))
                .param("l", json.writeValueAsString(in.leaves())).param("a", in.active());
        if (id != null) q = q.param("id", id);
        if (q.update() == 0) throw ApiException.notFound("Kişi");
    }
}
