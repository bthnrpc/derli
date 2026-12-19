package com.derli.work;

import com.derli.plan.DetailController;
import com.derli.plan.DetailData;
import com.derli.plan.DetailEngine;
import com.derli.plan.DetailResult;
import com.derli.security.CurrentUser;
import com.derli.settings.Definitions;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Detaylı planı işlere döker: her paket bir iş, her aşaması alt iş olur; aşama sırası ve paket bağları "blokluyor" bağına dönüşür.
 * Tekrar çalıştırılınca yeni paketleri ekler, mevcut işlerin yalnızca plan tarihlerini ve büyüklüğünü yeniler; kullanıcının değişikliklerine dokunmaz.
 * Sahipsiz iş, plandaki kişiye sonradan giriş hesabı bağlanınca ona atanır.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class PlanToTasks {
    private final JdbcClient jdbc;
    private final DetailController plans;
    private final ProjectService projects;
    private final Definitions definitions;
    private final CurrentUser currentUser;

    public record Result(int created, int updated, int withoutUser) {}

    public Result sync(Long projectId, Long planId) {
        DetailData plan = plans.get(planId).data();
        DetailResult result = DetailEngine.calculate(plan);
        Map<String, DetailResult.ItemResult> dates = result.items().stream().collect(Collectors.toMap(DetailResult.ItemResult::key, r -> r));
        Map<String, String> groups = plan.groups().stream().collect(Collectors.toMap(DetailData.Group::key, DetailData.Group::name));
        Map<Long, Long> userOf = jdbc.sql("select p.id, p.user_id from person p join app_user u on u.id = p.user_id and u.active").query((rs, i) -> Map.entry(rs.getLong(1), rs.getLong(2))).list()
                .stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        Map<String, Long> personUser = new HashMap<>();
        plan.people().forEach(p -> { if (p.personId() != null && userOf.containsKey(p.personId())) personUser.put(p.key(), userOf.get(p.personId())); });
        List<Definitions.Definition> types = definitions.all().stream().filter(d -> d.kind() == Definitions.Kind.TASK_TYPE && d.active()).toList();
        Long packageType = types.stream().filter(d -> d.name().equals("İş paketi")).findFirst().orElse(types.getFirst()).id();
        Long taskType = types.getFirst().id();

        int[] count = new int[3];
        Map<String, Long> parents = new HashMap<>();
        for (DetailData.Item item : plan.items()) {
            DetailResult.ItemResult r = dates.get(item.key());
            if (r == null) continue; // hesaplanamayan paket dökülmez
            Long parent = upsert(projectId, null, item.key(), null, item.name(), packageType, groups.get(item.group()), null, null, r.start(), r.finish(), count);
            parents.put(item.key(), parent);
            Map<String, Long> stages = new LinkedHashMap<>();
            for (DetailResult.TaskResult t : r.tasks()) {
                DetailData.Stage stage = plan.stages().stream().filter(s -> s.key().equals(t.stage())).findFirst().orElseThrow();
                Long user = t.people().stream().map(personUser::get).filter(Objects::nonNull).findFirst().orElse(null);
                if (user == null) count[2]++;
                stages.put(t.stage(), upsert(projectId, parent, item.key(), t.stage(), item.name() + ": " + stage.name(), taskType, groups.get(item.group()),
                        BigDecimal.valueOf(item.effort().get(t.stage())), user, t.start(), t.finish(), count));
            }
            for (DetailData.Stage stage : plan.stages())
                if (stages.containsKey(stage.key())) for (String before : stage.after()) if (stages.containsKey(before)) block(stages.get(before), stages.get(stage.key()));
        }
        for (DetailData.Item item : plan.items())
            for (String before : item.after()) if (parents.containsKey(before) && parents.containsKey(item.key())) block(parents.get(before), parents.get(item.key()));
        jdbc.sql("update project set start_on = :s, due_on = :f where id = :p").param("s", result.start(), Types.DATE).param("f", result.finish(), Types.DATE).param("p", projectId).update();
        return new Result(count[0], count[1], count[2]);
    }

    private Long upsert(Long project, Long parent, String item, String stage, String title, Long type, String label, BigDecimal effort, Long user, LocalDate start, LocalDate finish, int[] count) {
        Optional<Long> existing = jdbc.sql("select id from task where project_id = :p and plan_item = :i and coalesce(plan_stage, '') = :s").param("p", project).param("i", item)
                .param("s", stage == null ? "" : stage).query(Long.class).optional();
        if (user != null) projects.addMember(project, user);
        if (existing.isPresent()) {
            // Son tarih elle değiştirilmediyse planı izler
            int n = jdbc.sql("""
                    update task set version = version + 1, due_on = case when due_on is null or due_on = planned_finish then :f else due_on end, planned_start = :s, planned_finish = :f,
                      effort = coalesce(:e, effort), assignee_id = coalesce(assignee_id, :u)
                    where id = :id and ((planned_start, planned_finish) is distinct from (cast(:s as date), cast(:f as date)) or (assignee_id is null and cast(:u as bigint) is not null))
                    """).param("f", finish).param("s", start).param("e", effort, Types.NUMERIC).param("u", user, Types.BIGINT).param("id", existing.get()).update();
            count[1] += n;
            return existing.get();
        }
        count[0]++;
        return jdbc.sql("""
                insert into task (project_id, no, parent_id, title, type_id, status_id, assignee_id, reporter_id, start_on, due_on, effort, labels, sort, plan_item, plan_stage, planned_start, planned_finish)
                values (:p, :no, :parent, :title, :type, :status, :u, :me, :s, :f, :e, :label, (select coalesce(max(sort), 0) + 1 from task where project_id = :p), :item, :stage, :s, :f) returning id
                """).param("p", project).param("no", projects.nextNo(project)).param("parent", parent, Types.BIGINT).param("title", title.length() > 300 ? title.substring(0, 300) : title)
                .param("type", type).param("status", projects.first(project, "TODO").id()).param("u", user, Types.BIGINT).param("me", currentUser.get().getId()).param("s", start).param("f", finish)
                .param("e", effort, Types.NUMERIC).param("label", label == null ? "" : label.replace(',', ' ')).param("item", item).param("stage", stage, Types.VARCHAR).query(Long.class).single();
    }

    private void block(Long from, Long to) {
        jdbc.sql("insert into task_link (from_id, to_id, kind) values (:f, :t, 'BLOCKS') on conflict do nothing").param("f", from).param("t", to).update();
    }
}
