package com.derli.security;

import com.derli.common.ApiException;
import com.derli.settings.Modules;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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

/**
 * Rol tanımları; yalnızca yönetici. Hazır tek rol "Yönetici"dir ve değişmez, böylece her kurulumda tam yetkili bir rol kalır.
 * Diğer bütün rolleri firma kendisi açar: boş başlar ya da açık uygulamalarına göre önerilen bir şablondan doldurulur.
 */
@RestController
@RequestMapping("/api/roles")
@RequiredArgsConstructor
public class RoleController {
    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    private final Modules modules;

    public record RoleDto(Long id, String name, boolean admin, boolean builtIn, Map<String, Access.Level> permissions, Set<String> perms, long users) {}
    public record RoleInput(@NotBlank @Size(max = 80) String name, @NotNull Map<String, Access.Level> permissions, List<String> perms) {}
    private record Row(Long id, String name, String kind, boolean builtIn, long users) {}
    /** Rol ekranının çizdiği her şey: açık uygulamaların bölümleri, izinleri ve önerilen şablonlar. */
    public record Options(List<Access.Area> areas, List<Access.Perm> perms, List<Access.Template> templates) {}

    @GetMapping
    List<RoleDto> list() {
        Map<Long, Map<String, Access.Level>> saved = new LinkedHashMap<>();
        jdbc.sql("select role_id, area, level from access_role_area").query((rs, i) ->
                saved.computeIfAbsent(rs.getLong(1), k -> new LinkedHashMap<>()).put(rs.getString(2), Access.Level.valueOf(rs.getString(3)))).list();
        Map<Long, Set<String>> perms = new LinkedHashMap<>();
        jdbc.sql("select role_id, perm from access_role_perm").query((rs, i) -> perms.computeIfAbsent(rs.getLong(1), k -> new LinkedHashSet<>()).add(rs.getString(2))).list();
        return jdbc.sql("""
                select r.id, r.name, r.kind, r.built_in,
                       (select count(*) from app_user u where u.access_role_id = r.id or (u.access_role_id is null and r.kind = 'ADMIN' and u.role = 'ADMIN')) as users
                from access_role r order by r.built_in desc, r.name
                """).query(Row.class).list().stream().map(r -> {
            boolean admin = r.kind().equals("ADMIN");
            Map<String, Access.Level> p = new LinkedHashMap<>();
            Map<String, Access.Level> mine = saved.getOrDefault(r.id(), Map.of());
            Access.KEYS.forEach(a -> p.put(a, admin ? Access.Level.FULL : mine.getOrDefault(a, Access.Level.NONE)));
            Set<String> own = new LinkedHashSet<>();
            Access.PERMS.stream().filter(x -> admin || (perms.getOrDefault(r.id(), Set.of()).contains(x.key()) && p.get(x.area()) != Access.Level.NONE)).forEach(x -> own.add(x.key()));
            return new RoleDto(r.id(), r.name(), admin, r.builtIn(), p, own, r.users());
        }).toList();
    }

    @GetMapping("/options")
    Options options() {
        Set<String> open = modules.open();
        List<Access.Area> areas = Access.AREAS.stream().filter(a -> a.module() == null || open.contains(a.module())).toList();
        Set<String> keys = new LinkedHashSet<>(areas.stream().map(Access.Area::key).toList());
        List<Access.Perm> perms = Access.PERMS.stream().filter(p -> keys.contains(p.area())).toList();
        List<Access.Template> templates = Access.TEMPLATES.stream().filter(t -> t.module() == null || open.contains(t.module())).map(t -> {
            Map<String, Access.Level> levels = new LinkedHashMap<>();
            keys.forEach(k -> { if (t.levels().containsKey(k)) levels.put(k, t.levels().get(k)); });
            return new Access.Template(t.name(), t.module(), t.desc(), levels, perms.stream().map(Access.Perm::key).filter(k -> t.perms().contains(k) && levels.containsKey(k.substring(0, k.indexOf('.')))).toList());
        }).toList();
        return new Options(areas, perms, templates);
    }

    @PostMapping
    @Transactional
    public Map<String, Long> create(@Valid @RequestBody RoleInput in) {
        unique(in.name(), 0);
        Long id = jdbc.sql("insert into access_role (name, kind) values (:n, 'USER') returning id").param("n", in.name().trim()).query(Long.class).single();
        write(id, in);
        return Map.of("id", id);
    }

    @PutMapping("/{id}")
    @Transactional
    public void update(@PathVariable long id, @Valid @RequestBody RoleInput in) {
        custom(id);
        unique(in.name(), id);
        jdbc.sql("update access_role set name = :n where id = :id").param("n", in.name().trim()).param("id", id).update();
        // Kapalı uygulamaların bölümleri formda görünmez; onların kayıtlı düzeyi ve izni korunur (uygulama yeniden açılınca yetki geri gelir)
        Set<String> open = modules.open();
        List<String> hidden = Access.AREAS.stream().filter(a -> a.module() != null && !open.contains(a.module())).map(Access.Area::key).toList();
        jdbc.sql("delete from access_role_area where role_id = :id and not (area in (:h))").param("id", id).param("h", hidden.isEmpty() ? List.of("") : hidden).update();
        jdbc.sql("delete from access_role_perm where role_id = :id and not (split_part(perm, '.', 1) in (:h))").param("id", id).param("h", hidden.isEmpty() ? List.of("") : hidden).update();
        write(id, in);
    }

    @DeleteMapping("/{id}")
    @Transactional
    public void delete(@PathVariable long id) {
        custom(id);
        if (jdbc.sql("select count(*) from app_user where access_role_id = :id").param("id", id).query(Long.class).single() > 0)
            throw ApiException.rule("Bu rolde kullanıcı var. Önce kullanıcıların rolünü değiştirin");
        jdbc.sql("delete from access_role where id = :id").param("id", id).update();
    }

    /** Kullanıcının rol adı; hesap menüsünde gösterilir. */
    public String nameOf(AppUser u) {
        if (u.getAccessRoleId() == null) return u.getRole() == AppUser.Role.ADMIN ? "Yönetici" : "Rol verilmemiş";
        return jdbc.sql("select name from access_role where id = :id").param("id", u.getAccessRoleId()).query(String.class).optional().orElse("");
    }

    private void write(long id, RoleInput in) {
        Set<String> on = new LinkedHashSet<>();
        for (String a : Access.KEYS) {
            Access.Level l = in.permissions().get(a);
            if (l == null) continue;
            if (l != Access.Level.NONE) on.add(a);
            jdbc.sql("insert into access_role_area (role_id, area, level) values (:r, :a, :l) on conflict (role_id, area) do update set level = excluded.level").param("r", id).param("a", a).param("l", l.name()).update();
        }
        if (in.perms() != null)
            for (Access.Perm p : Access.PERMS)
                if (in.perms().contains(p.key()) && on.contains(p.area()))
                    jdbc.sql("insert into access_role_perm (role_id, perm) values (:r, :p) on conflict do nothing").param("r", id).param("p", p.key()).update();
    }

    private void custom(long id) {
        boolean builtIn = jdbc.sql("select built_in from access_role where id = :id").param("id", id).query(Boolean.class).optional().orElseThrow(() -> ApiException.notFound("Rol"));
        if (builtIn) throw ApiException.rule("Yönetici rolü değiştirilemez");
    }

    private void unique(String name, long except) {
        if (jdbc.sql("select count(*) from access_role where lower(name) = lower(:n) and id <> :id").param("n", name.trim()).param("id", except).query(Long.class).single() > 0)
            throw ApiException.rule("Bu adda bir rol zaten var");
    }
}
