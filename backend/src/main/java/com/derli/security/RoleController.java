package com.derli.security;

import com.derli.common.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Rol tanımları; yalnızca yönetici. Hazır roller değişmez, böylece her kurulumda tam yetkili bir yönetici rolü kalır. */
@RestController
@RequestMapping("/api/roles")
@RequiredArgsConstructor
public class RoleController {
    private final JdbcClient jdbc;
    private final CurrentUser currentUser;

    public record RoleDto(Long id, String name, AppUser.Role kind, boolean builtIn, Map<String, Access.Level> permissions, long users) {}
    public record RoleInput(@NotBlank @Size(max = 80) String name, @NotNull AppUser.Role kind, @NotNull Map<String, Access.Level> permissions) {}
    private record Row(Long id, String name, AppUser.Role kind, boolean builtIn, long users) {}

    @GetMapping
    List<RoleDto> list() {
        Map<Long, Map<String, Access.Level>> saved = new LinkedHashMap<>();
        jdbc.sql("select role_id, area, level from access_role_area").query((rs, i) ->
                saved.computeIfAbsent(rs.getLong(1), k -> new LinkedHashMap<>()).put(rs.getString(2), Access.Level.valueOf(rs.getString(3)))).list();
        return jdbc.sql("""
                select r.id, r.name, r.kind, r.built_in,
                       (select count(*) from app_user u where u.access_role_id = r.id or (u.access_role_id is null and r.built_in and u.role = r.kind)) as users
                from access_role r order by r.built_in desc, r.id
                """).query(Row.class).list().stream().map(r -> {
            Map<String, Access.Level> p = Access.defaults(r.kind());
            Map<String, Access.Level> mine = saved.getOrDefault(r.id(), Map.of());
            p.replaceAll((a, max) -> max == Access.Level.NONE ? Access.Level.NONE : mine.getOrDefault(a, Access.Level.NONE));
            return new RoleDto(r.id(), r.name(), r.kind(), r.builtIn(), p, r.users());
        }).toList();
    }

    @PostMapping
    @Transactional
    public Map<String, Long> create(@Valid @RequestBody RoleInput in) {
        unique(in.name(), 0);
        Long id = jdbc.sql("insert into access_role (name, kind) values (:n, :k) returning id").param("n", in.name().trim()).param("k", in.kind().name()).query(Long.class).single();
        areas(id, in);
        return Map.of("id", id);
    }

    @PutMapping("/{id}")
    @Transactional
    public void update(@PathVariable long id, @Valid @RequestBody RoleInput in) {
        custom(id);
        unique(in.name(), id);
        if (Long.valueOf(id).equals(currentUser.get().getAccessRoleId())) throw ApiException.rule("Kendi rolünüzü değiştiremezsiniz");
        jdbc.sql("update access_role set name = :n, kind = :k where id = :id").param("n", in.name().trim()).param("k", in.kind().name()).param("id", id).update();
        // Tür değişirse bu roldeki kullanıcıların açık oturumu geçersiz olur, yeniden girerler
        jdbc.sql("update app_user set role = :k, version = version + 1 where access_role_id = :id and role <> :k").param("k", in.kind().name()).param("id", id).update();
        jdbc.sql("delete from access_role_area where role_id = :id").param("id", id).update();
        areas(id, in);
    }

    @DeleteMapping("/{id}")
    @Transactional
    public void delete(@PathVariable long id) {
        custom(id);
        if (jdbc.sql("select count(*) from app_user where access_role_id = :id").param("id", id).query(Long.class).single() > 0)
            throw ApiException.rule("Bu rolde kullanıcı var. Önce kullanıcıların rolünü değiştirin");
        jdbc.sql("delete from access_role where id = :id").param("id", id).update();
    }

    private void areas(long id, RoleInput in) {
        Map<String, Access.Level> max = Access.defaults(in.kind());
        for (String a : Access.AREAS) {
            Access.Level l = max.get(a) == Access.Level.NONE ? Access.Level.NONE : in.permissions().getOrDefault(a, Access.Level.NONE);
            jdbc.sql("insert into access_role_area (role_id, area, level) values (:r, :a, :l)").param("r", id).param("a", a).param("l", l.name()).update();
        }
    }

    private void custom(long id) {
        boolean builtIn = jdbc.sql("select built_in from access_role where id = :id").param("id", id).query(Boolean.class).optional().orElseThrow(() -> ApiException.notFound("Rol"));
        if (builtIn) throw ApiException.rule("Hazır roller değiştirilemez. Yeni bir rol ekleyip onu düzenleyin");
    }

    private void unique(String name, long except) {
        if (jdbc.sql("select count(*) from access_role where lower(name) = lower(:n) and id <> :id").param("n", name.trim()).param("id", except).query(Long.class).single() > 0)
            throw ApiException.rule("Bu adda bir rol zaten var");
    }
}
