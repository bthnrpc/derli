package com.derli.staff;

import com.derli.common.ApiException;
import com.derli.plan.WorkDays;
import com.derli.security.Access;
import com.derli.security.CurrentUser;
import com.derli.settings.Definitions;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.sql.Types;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Çalışma planı: kim hangi gün nerede çalışıyor (ofis, uzaktan, sahada). Yerler tanım listesidir (WORK_PLACE), firma değiştirir.
 * Her çalışanın haftalık düzeni vardır (person_place_default); belli bir gün için yazılan kayıt (work_place_plan) düzeni ezer.
 * Herkes herkesin planını görür (amaç kimin nerede olduğunun bilinmesidir); çalışan yalnızca kendi gününü, "bütün çalışanları yönetir"
 * izni olan herkesinkini değiştirir. Plan puantajı, izni ve mesaiyi etkilemez; yalnızca bilgidir.
 */
@RestController
@RequestMapping("/api/staff/places")
@RequiredArgsConstructor
@Transactional
public class PlaceController {
    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    private final Access access;
    private final Definitions definitions;
    private final StaffController staff;
    private final ObjectMapper json;

    public record Place(Long id, String name) {}
    /** own: o gün için ayrıca yazılmış (haftalık düzenden gelmiyor). off: çalışılmayan gün (hafta sonu, resmî tatil). leave: onaylı iznin türü. */
    public record Cell(LocalDate day, Long placeId, boolean own, boolean off, String leave, String note) {}
    public record Row(Long personId, String name, String title, String department, boolean me, List<Cell> days, List<Long> week) {}
    public record Plan(LocalDate from, List<LocalDate> days, List<Place> places, List<Row> people, Long myPerson, boolean manager) {}
    public record SetInput(@NotNull Long personId, @NotEmpty @Size(max = 62) List<@NotNull LocalDate> days, Long placeId, @Size(max = 120) String note) {}
    public record WeekInput(@NotNull Long personId, @NotNull @Size(min = 7, max = 7) List<Long> week) {}
    public record Group(Long placeId, String place, List<String> people) {}
    public record Today(LocalDate day, List<Group> groups, List<String> onLeave, List<String> unknown) {}

    private record P(Long id, String name, String title, String department, List<Double> workWeek, Long userId) {}

    private List<Place> places() {
        return jdbc.sql("select id, name from definition where kind = 'WORK_PLACE' and active order by sort, name").query(Place.class).list();
    }

    private Optional<Long> myPerson() {
        return jdbc.sql("select id from person where user_id = :u").param("u", currentUser.get().getId()).query(Long.class).optional();
    }

    private List<P> people(LocalDate from, LocalDate to) {
        return jdbc.sql("""
                select p.id, p.name, p.title, d.name, p.work_week::text, p.user_id from person p left join department d on d.id = p.department_id
                where p.active and (p.started_on is null or p.started_on <= :t) and (p.left_on is null or p.left_on >= :f) order by tr_norm(coalesce(d.name, 'zzz')), tr_norm(p.name) limit 1000
                """).param("f", from).param("t", to).query((rs, n) -> new P(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getString(5) == null ? null : json.readValue(rs.getString(5), new TypeReference<List<Double>>() {}), (Long) rs.getObject(6))).list();
    }

    /** from verilmezse bu hafta; hafta pazartesiden başlar. days: 7 (hafta) ya da 1-31 arası gün sayısı. */
    @GetMapping
    @Transactional(readOnly = true)
    public Plan plan(@RequestParam(required = false) LocalDate from, @RequestParam(defaultValue = "7") @Min(1) @Max(31) int days) {
        LocalDate start = from == null ? LocalDate.now() : from;
        if (days == 7) start = start.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate end = start.plusDays(days - 1);
        List<LocalDate> range = start.datesUntil(end.plusDays(1)).toList();
        WorkDays cal = new WorkDays(staff.rules().calendar());
        Map<Long, Map<LocalDate, Object[]>> set = new HashMap<>();
        jdbc.sql("select person_id, day, place_id, note from work_place_plan where day between :f and :t").param("f", start).param("t", end)
                .query((rs, n) -> set.computeIfAbsent(rs.getLong(1), k -> new HashMap<>()).put(rs.getObject(2, LocalDate.class), new Object[] {rs.getLong(3), rs.getString(4)})).list();
        Map<Long, Long[]> weeks = weeks();
        Map<Long, List<Object[]>> leaves = new HashMap<>();
        jdbc.sql("select l.person_id, l.from_day, l.to_day, d.name from leave_request l join definition d on d.id = l.type_id where l.status = 'APPROVED' and l.from_day <= :t and l.to_day >= :f").param("f", start).param("t", end)
                .query((rs, n) -> leaves.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(new Object[] {rs.getObject(2, LocalDate.class), rs.getObject(3, LocalDate.class), rs.getString(4)})).list();
        Long me = myPerson().orElse(null);
        List<Row> rows = new ArrayList<>();
        for (P p : people(start, end)) {
            Long[] week = weeks.getOrDefault(p.id(), new Long[7]);
            List<Cell> cells = new ArrayList<>();
            for (LocalDate d : range) {
                Object[] own = set.getOrDefault(p.id(), Map.of()).get(d);
                String leave = leaves.getOrDefault(p.id(), List.of()).stream().filter(l -> !d.isBefore((LocalDate) l[0]) && !d.isAfter((LocalDate) l[1])).map(l -> (String) l[2]).findFirst().orElse(null);
                boolean off = cal.hours(d, p.workWeek()) <= 0;
                Long place = own != null ? (Long) own[0] : off || leave != null ? null : week[d.getDayOfWeek().getValue() - 1];
                cells.add(new Cell(d, place, own != null, off, leave, own == null ? null : (String) own[1]));
            }
            rows.add(new Row(p.id(), p.name(), p.title(), p.department(), p.id().equals(me), cells, Arrays.asList(week)));
        }
        return new Plan(start, range, places(), rows, me, access.has("ik.hepsi"));
    }

    private Map<Long, Long[]> weeks() {
        Map<Long, Long[]> out = new HashMap<>();
        jdbc.sql("select person_id, weekday, place_id from person_place_default").query((rs, n) -> out.computeIfAbsent(rs.getLong(1), k -> new Long[7])[rs.getInt(2) - 1] = rs.getLong(3)).list();
        return out;
    }

    /** Bugün kim nerede: ana ekrandaki kutu ve Mesaim sayfası için. */
    @GetMapping("/today")
    @Transactional(readOnly = true)
    public Today today() {
        Plan p = plan(LocalDate.now(), 1);
        Map<Long, List<String>> by = new LinkedHashMap<>();
        p.places().forEach(x -> by.put(x.id(), new ArrayList<>()));
        List<String> leave = new ArrayList<>(), unknown = new ArrayList<>();
        for (Row r : p.people()) {
            Cell c = r.days().get(0);
            if (c.leave() != null && c.placeId() == null) leave.add(r.name());
            else if (c.placeId() != null) by.computeIfAbsent(c.placeId(), k -> new ArrayList<>()).add(r.name());
            else if (!c.off()) unknown.add(r.name());
        }
        Map<Long, String> names = definitions.names();
        return new Today(LocalDate.now(), by.entrySet().stream().map(e -> new Group(e.getKey(), names.getOrDefault(e.getKey(), ""), e.getValue())).toList(), leave, unknown);
    }

    private void own(Long person) {
        if (jdbc.sql("select count(*) from person where id = :p").param("p", person).query(Long.class).single() == 0) throw ApiException.notFound("Çalışan");
        if (!access.has("ik.hepsi") && !myPerson().filter(person::equals).isPresent()) throw new ApiException(org.springframework.http.HttpStatus.FORBIDDEN, "Yalnızca kendi çalışma planınızı değiştirebilirsiniz");
    }

    /** Seçilen günlere yer yazar; placeId boşsa o günlerin kaydı silinir ve haftalık düzene dönülür. */
    @PutMapping
    Plan set(@Valid @RequestBody SetInput in) {
        own(in.personId());
        if (in.placeId() != null) definitions.require(Definitions.Kind.WORK_PLACE, in.placeId(), "Çalışma yeri");
        LocalDate today = LocalDate.now();
        for (LocalDate d : in.days()) {
            if (d.isBefore(today.minusYears(1)) || d.isAfter(today.plusYears(1))) throw ApiException.rule("Plan en çok bir yıl ileriye ve geriye yazılır");
            if (in.placeId() == null) jdbc.sql("delete from work_place_plan where person_id = :p and day = :d").param("p", in.personId()).param("d", d).update();
            else jdbc.sql("insert into work_place_plan (person_id, day, place_id, note) values (:p, :d, :pl, :n) on conflict (person_id, day) do update set place_id = excluded.place_id, note = excluded.note")
                    .param("p", in.personId()).param("d", d).param("pl", in.placeId()).param("n", in.note() == null || in.note().isBlank() ? null : in.note().trim(), Types.VARCHAR).update();
        }
        LocalDate first = in.days().stream().min(Comparator.naturalOrder()).orElse(today);
        return plan(first, 7);
    }

    /** Haftalık düzen: pazartesiden pazara yedi yer (boş: belirtilmedi). Gün için ayrıca yazılmamış her gün bu düzenden okunur. */
    @PutMapping("/default")
    Plan week(@Valid @RequestBody WeekInput in) {
        own(in.personId());
        jdbc.sql("delete from person_place_default where person_id = :p").param("p", in.personId()).update();
        for (int i = 0; i < 7; i++) {
            Long place = in.week().get(i);
            if (place == null) continue;
            definitions.require(Definitions.Kind.WORK_PLACE, place, "Çalışma yeri");
            jdbc.sql("insert into person_place_default (person_id, weekday, place_id) values (:p, :w, :pl)").param("p", in.personId()).param("w", i + 1).param("pl", place).update();
        }
        return plan(LocalDate.now(), 7);
    }
}
