package com.derli.service;

import com.derli.common.ApiException;
import com.derli.common.BranchScope;
import com.derli.security.Access;
import com.derli.security.CurrentUser;
import com.derli.work.Notifier;
import jakarta.validation.Valid;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * Saha planlama takvimi: açık servis kayıtlarının hangi gün, hangi teknisyende olduğu. Plan ayrı bir kayıt değildir; servis kaydının günü ve saatidir,
 * teknisyen kaydın kendi alanıdır (atama kuralı TicketService'tedir). "Bütün servis kayıtlarını görür" izni olmayan yalnızca kendi ve atanmamış
 * kayıtları görür, kaydı yalnızca kendi üstüne planlar.
 */
@RestController
@RequestMapping("/api/tickets/plan")
@RequiredArgsConstructor
@Transactional
public class PlanningController {
    private static final String COLS = """
            select t.id, t.no, c.title as customer, left(t.complaint, 160) as complaint, t.place, t.priority, t.status, st.name as state, t.technician_id, t.planned_on, t.planned_at,
                   concat_ws(', ', coalesce(cs.district, c.district), coalesce(cs.city, c.city)) as area, concat_ws(' ', d.brand, d.model) as device
            from ticket t join customer c on c.id = t.customer_id left join ticket_state st on st.id = t.state_id left join device d on d.id = t.device_id left join customer_site cs on cs.id = t.site_id
            """;
    private static final String OPEN = "t.status in ('OPEN','IN_PROGRESS','WAITING_PART')";

    private final JdbcClient jdbc;
    private final Access access;
    private final CurrentUser currentUser;
    private final TicketService tickets;
    private final Notifier notifier;

    public record Job(Long id, String no, String customer, String complaint, String place, String priority, String status, String state, Long technicianId, LocalDate plannedOn, LocalTime plannedAt, String area, String device) {}
    public record Person(Long id, String name) {}
    public record Board(List<Person> technicians, List<Job> planned, List<Job> unplanned, boolean all) {}
    public record Input(Long technicianId, LocalDate plannedOn, LocalTime plannedAt) {}

    /** Verilen tarih aralığında planlı kayıtlar (kapananlar dahil, o günün işi görünsün diye) ve günü belli olmayan açık kayıtlar. */
    @GetMapping
    @Transactional(readOnly = true)
    Board board(@RequestParam LocalDate from, @RequestParam LocalDate to) {
        if (to.isBefore(from) || to.isAfter(from.plusDays(62))) throw ApiException.rule("Tarih aralığı en çok iki ay olabilir");
        boolean all = access.has("servis.hepsi");
        Long me = currentUser.get().getId();
        String scope = " and (:all or t.technician_id is null or t.technician_id = :me) and (:allBranches or t.branch_id in (:branches))";
        List<Job> planned = jdbc.sql(COLS + " where t.planned_on between :f and :t and t.status <> 'CANCELLED'" + scope + " order by t.planned_on, t.planned_at nulls last, t.id limit 2000").param("f", from).param("t", to)
                .param("all", all).param("me", me).param("allBranches", BranchScope.all()).param("branches", BranchScope.ids()).query(Job.class).list();
        List<Job> unplanned = jdbc.sql(COLS + " where t.planned_on is null and " + OPEN + scope + " order by (t.priority = 'URGENT') desc, t.opened_at limit 300")
                .param("all", all).param("me", me).param("allBranches", BranchScope.all()).param("branches", BranchScope.ids()).query(Job.class).list();
        List<Person> people = jdbc.sql("select a.id, a.full_name as name from app_user a where a.active and (:all or a.id = :me) and exists (select 1 from access_role_area ax where ax.role_id = a.access_role_id and ax.area = 'servis' and ax.level in ('WRITE','FULL')) "
                + "union select a.id, a.full_name from app_user a where a.id in (select technician_id from ticket t where t.planned_on between :f and :t" + scope + ") order by 2")
                .param("f", from).param("t", to).param("all", all).param("me", me).param("allBranches", BranchScope.all()).param("branches", BranchScope.ids()).query(Person.class).list();
        return new Board(people, planned, unplanned, all);
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    Job get(@PathVariable Long id) {
        tickets.find(id);
        return jdbc.sql(COLS + " where t.id = :id").param("id", id).query(Job.class).single();
    }

    /** Kaydı bir güne (ve istenirse teknisyene) planlar; gün boş gönderilirse plan kalkar. Teknisyen değişirse atama da değişir ve yeni teknisyene bildirim gider. */
    @PutMapping("/{id}")
    Job plan(@PathVariable Long id, @Valid @RequestBody Input in) {
        Job before = get(id);
        if (before.status().equals("COMPLETED") || before.status().equals("CANCELLED")) throw ApiException.rule("Kapanmış kayıt planlanmaz");
        if (!Objects.equals(before.technicianId(), in.technicianId())) tickets.assign(id, in.technicianId());
        else if (!access.has("servis.hepsi") && !Objects.equals(before.technicianId(), currentUser.get().getId()) && before.technicianId() != null) throw ApiException.forbidden();
        LocalTime at = in.plannedOn() == null ? null : in.plannedAt();
        jdbc.sql("update ticket set planned_on = :d, planned_at = :t where id = :id").param("d", in.plannedOn(), Types.DATE).param("t", at, Types.TIME).param("id", id).update();
        if (!Objects.equals(before.plannedOn(), in.plannedOn()) || !Objects.equals(before.plannedAt(), at)) {
            String when = in.plannedOn() == null ? null : DateTimeFormatter.ofPattern("d MMMM EEEE", Locale.forLanguageTag("tr-TR")).format(in.plannedOn()) + (at == null ? "" : ", " + at.toString().substring(0, 5));
            tickets.note(id, when == null ? "Plan kaldırıldı" : "Planlandı: " + when);
            if (when != null && in.technicianId() != null) notifier.send(List.of(in.technicianId()), before.no() + " size planlandı: " + when + " (" + before.customer() + ")", "/servis/" + id);
        }
        return get(id);
    }
}
