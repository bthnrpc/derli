package com.derli.work;

import com.derli.common.ApiException;
import com.derli.security.AppUser;
import com.derli.security.CurrentUser;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Proje erişimi, numara ve durum akışı. Yönetici ve ofis her projeyi, diğerleri yalnızca üyesi olduklarını görür. */
@Service
@RequiredArgsConstructor
@Transactional
public class ProjectService {
    private final JdbcClient jdbc;
    private final CurrentUser currentUser;

    public record Project(Long id, long version, String key, String name, String kind, String status, Long customerId, String customerTitle, String description,
                          LocalDate startOn, LocalDate dueOn, Long planId, String planName, Long sourceId) {}
    public record Status(Long id, String name, String category, int sort) {}
    private static final String SELECT = """
            select p.id, p.version, p.key, p.name, p.kind, p.status, p.customer_id, c.title as customer_title, p.description, p.start_on, p.due_on, p.plan_id,
                   pl.name as plan_name, p.source_id from project p left join customer c on c.id = p.customer_id left join plan pl on pl.id = p.plan_id
            """;

    public boolean manager() {
        AppUser.Role r = currentUser.get().getRole();
        return r == AppUser.Role.ADMIN || r == AppUser.Role.OFFICE;
    }

    public void requireManager() {
        if (!manager()) throw ApiException.forbidden();
    }

    @Transactional(readOnly = true)
    public List<Project> visible() {
        return jdbc.sql(SELECT + " where (:all or exists (select 1 from project_member m where m.project_id = p.id and m.user_id = :me)) order by p.status, p.name")
                .param("all", manager()).param("me", currentUser.get().getId()).query(Project.class).list();
    }

    @Transactional(readOnly = true)
    public Project find(Long id) {
        Project p = jdbc.sql(SELECT + " where p.id = :id").param("id", id).query(Project.class).optional().orElseThrow(() -> ApiException.notFound("Proje"));
        if (!manager() && !isMember(id, currentUser.get().getId())) throw ApiException.forbidden();
        return p;
    }

    public boolean isMember(Long project, Long user) {
        return jdbc.sql("select count(*) from project_member where project_id = :p and user_id = :u").param("p", project).param("u", user).query(Long.class).single() > 0;
    }

    /** Atanan kişi projeyi görebilsin diye üye yapılır. */
    public void addMember(Long project, Long user) {
        jdbc.sql("insert into project_member (project_id, user_id) values (:p, :u) on conflict do nothing").param("p", project).param("u", user).update();
    }

    public List<Status> statuses(Long project) {
        return jdbc.sql("select id, name, category, sort from project_status where project_id = :p order by sort, id").param("p", project).query(Status.class).list();
    }

    public Status status(Long project, Long id) {
        return statuses(project).stream().filter(s -> s.id().equals(id)).findFirst().orElseThrow(() -> ApiException.notFound("Durum"));
    }

    public Status first(Long project, String category) {
        List<Status> all = statuses(project);
        return all.stream().filter(s -> s.category().equals(category)).findFirst().orElse(all.getFirst());
    }

    /** Projede kullanılabilecek iş türleri; boşsa hepsi. */
    public List<Long> typeIds(Long project) {
        return jdbc.sql("select cast(x as bigint) from project p, jsonb_array_elements_text(p.type_ids) x where p.id = :p").param("p", project).query(Long.class).list();
    }

    public static void checkStatuses(List<String> names, List<String> categories) {
        if (!categories.contains("TODO") || !categories.contains("DONE")) throw ApiException.rule("En az bir bekleyen ve bir biten durum olmalı");
        if (names.stream().map(String::trim).distinct().count() != names.size()) throw ApiException.rule("Aynı adda iki durum olamaz");
    }

    public int nextNo(Long project) {
        return jdbc.sql("update project set next_no = next_no + 1 where id = :p returning next_no - 1").param("p", project).query(Integer.class).single();
    }

    public Long create(String key, String name, String kind, Long customerId, String description, LocalDate start, LocalDate due, Long planId, Long sourceId, List<String[]> flow) {
        String k = key.trim().toUpperCase(java.util.Locale.ROOT);
        if (!k.matches("[A-Z][A-Z0-9]{1,9}")) throw ApiException.rule("Kısa kod 2-10 İngilizce harf veya rakam olmalı, harfle başlamalı");
        Long id = jdbc.sql("""
                insert into project (key, name, kind, customer_id, description, start_on, due_on, plan_id, source_id)
                values (:k, :n, :kind, :c, :d, :s, :e, :plan, :src) returning id
                """).param("k", k).param("n", name.trim()).param("kind", kind).param("c", customerId, java.sql.Types.BIGINT).param("d", description, java.sql.Types.VARCHAR)
                .param("s", start, java.sql.Types.DATE).param("e", due, java.sql.Types.DATE).param("plan", planId, java.sql.Types.BIGINT)
                .param("src", sourceId, java.sql.Types.BIGINT).query(Long.class).single();
        int i = 0;
        for (String[] s : flow)
            jdbc.sql("insert into project_status (project_id, name, category, sort) values (:p, :n, :c, :s)").param("p", id).param("n", s[0]).param("c", s[1]).param("s", ++i).update();
        addMember(id, currentUser.get().getId());
        return id;
    }
}
