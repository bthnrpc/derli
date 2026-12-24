package com.derli;

import com.derli.security.Access;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Testlerde kullanıcıya rol vermek için: adı verilen şablondan rol açar (varsa onu döner). Rolü olmayan kullanıcının yetkisi yoktur. */
final class TestRoles {
    private TestRoles() {}

    static long id(JdbcClient jdbc, String template) {
        var known = jdbc.sql("select id from access_role where name = :n").param("n", template).query(Long.class).optional();
        if (known.isPresent()) return known.get();
        // "Saha": servis, proje ve kendi mesaisinde her işi yapan ama yalnız kendi kaydını gören çalışan (eski teknisyen türünün karşılığı)
        Access.Template t = template.equals("Saha") ? new Access.Template("Saha", null, "", java.util.Map.of("servis", Access.Level.FULL, "proje", Access.Level.FULL, "ik", Access.Level.FULL, "talep", Access.Level.FULL, "bilgi", Access.Level.WRITE), java.util.List.of())
                : Access.TEMPLATES.stream().filter(x -> x.name().equals(template)).findFirst().orElseThrow();
        long id = jdbc.sql("insert into access_role (name, kind) values (:n, 'USER') returning id").param("n", template).query(Long.class).single();
        t.levels().forEach((a, l) -> jdbc.sql("insert into access_role_area (role_id, area, level) values (:r, :a, :l)").param("r", id).param("a", a).param("l", l.name()).update());
        t.perms().forEach(p -> jdbc.sql("insert into access_role_perm (role_id, perm) values (:r, :p)").param("r", id).param("p", p).update());
        return id;
    }
}
