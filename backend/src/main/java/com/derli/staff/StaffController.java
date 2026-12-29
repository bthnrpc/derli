package com.derli.staff;

import com.derli.common.ApiException;
import com.derli.plan.PlanData;
import com.derli.plan.PlanDefaults;
import com.derli.plan.WorkDays;
import com.derli.security.AppUser;
import com.derli.security.CurrentUser;
import com.derli.settings.Definitions;
import com.derli.work.Notifier;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;

/** Puantaj, giriş-çıkış ve izin. Ofis ve yönetici herkesi, diğerleri yalnızca kendini görür. */
@RestController
@RequestMapping("/api/staff")
@RequiredArgsConstructor
@Transactional
public class StaffController {
    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    private final com.derli.security.Access access;
    private final Definitions definitions;
    private final Notifier notifier;
    private final ObjectMapper json;
    private final com.derli.request.RequestController requests;
    private final com.derli.settings.Modules modules;

    public record Rules(PlanData.CalendarSpec calendar, int breakMinutes, BigDecimal overtimeRate, BigDecimal extraRate, BigDecimal restDayRate, BigDecimal holidayRate, String overtimeMode) {}
    public record RulesInput(@NotNull @Valid PlanData.CalendarSpec calendar, @Min(0) @Max(600) int breakMinutes, @NotNull @DecimalMin("1") @DecimalMax("5") BigDecimal overtimeRate,
                             @NotNull @DecimalMin("1") @DecimalMax("5") BigDecimal extraRate, @NotNull @DecimalMin("1") @DecimalMax("5") BigDecimal restDayRate,
                             @NotNull @DecimalMin("0") @DecimalMax("5") BigDecimal holidayRate,
                             @NotNull @Pattern(regexp = "PAY|LEAVE") String overtimeMode) {}
    public record Person(Long id, String name, String title, LocalDate startedOn, LocalDate leftOn, int annualLeaveDays, List<Double> workWeek) {}
    public record Entry(Long id, Long personId, LocalDate day, LocalDateTime startedAt, LocalDateTime endedAt, int breakMinutes, String source, String note) {}
    public record EntryInput(@NotNull Long personId, @NotNull @PastOrPresent LocalDate day, @NotNull LocalTime start, LocalTime end, @Min(0) @Max(600) int breakMinutes, @Size(max = 300) String note) {}
    public record Leave(Long id, Long personId, String personName, Long typeId, String typeName, String behavior, LocalDate fromDay, LocalDate toDay, boolean halfDay, String status, String note,
                        String decidedBy, double days) {}
    public record LeaveInput(Long personId, @NotNull Long typeId, @NotNull LocalDate fromDay, @NotNull LocalDate toDay, boolean halfDay, @Size(max = 500) String note) {}
    /** logged: servis ve projeye yazılan süre (saat). paidEquivalent: katsayılarla çarpılmış fazla mesai karşılığı saat. */
    public record Sheet(Person person, List<TimesheetCalculator.Day> days, TimesheetCalculator.Totals totals, double logged, double paidEquivalent, double yearOvertime, double leaveUsed, double leaveLeft, int sgkDays, Settlement settled, double compLeft) {}
    /** Ay kapanışı. mode PAY: ücret, LEAVE: hours kadar mesai izni kazanılır. */
    public record Settlement(String mode, BigDecimal hours, String decidedBy) {}
    public record SettleInput(@NotNull Long personId, @NotNull @Pattern(regexp = "PAY|LEAVE") String mode) {}
    /** workDays ve workHours: haftalık düzen ve tatillerden o ay için hesaplanan iş günü ve normal çalışma saati. */
    public record Month(String month, int workDays, double workHours, Rules rules, List<Sheet> people) {}
    public record Me(Long personId, Entry open, List<Entry> today, double leaveLeft, double compLeft) {}
    public record Work(LocalDate date, String kind, String code, String title, String link, int minutes, String note) {}

    private boolean manager() {
        return access.has("ik.hepsi");
    }

    private Optional<Long> myPerson() {
        return jdbc.sql("select id from person where user_id = :u").param("u", currentUser.get().getId()).query(Long.class).optional();
    }

    private Long requireMe() {
        return myPerson().orElseThrow(() -> ApiException.rule("Hesabınız bir çalışan kaydına bağlı değil. Yönetici Çalışanlar ekranından bağlayabilir."));
    }

    private void access(Long person) {
        if (!manager() && !myPerson().filter(person::equals).isPresent()) throw ApiException.forbidden();
    }

    private void requireManager() {
        if (!manager()) throw ApiException.forbidden();
    }

    @GetMapping("/rules")
    public Rules rules() {
        return jdbc.sql("select work_calendar::text, break_minutes, overtime_rate, extra_rate, rest_day_rate, holiday_rate, overtime_mode from app_settings where id = 1").query((rs, i) -> new Rules(
                rs.getString(1) == null ? PlanDefaults.calendar() : json.readValue(rs.getString(1), PlanData.CalendarSpec.class), rs.getInt(2), rs.getBigDecimal(3), rs.getBigDecimal(4),
                rs.getBigDecimal(5), rs.getBigDecimal(6), rs.getString(7))).single();
    }

    public record MonthHours(String month, int workDays, double workHours, List<String> holidays) {}

    /** Haftalık düzen ve tatillerden her ayın iş günü ve normal çalışma saati. */
    @GetMapping("/year/{year}")
    List<MonthHours> year(@PathVariable @Min(2000) @Max(2070) int year) {
        WorkDays c = new WorkDays(rules().calendar());
        return java.util.stream.IntStream.rangeClosed(1, 12).mapToObj(i -> YearMonth.of(year, i)).map(m -> {
            List<LocalDate> days = m.atDay(1).datesUntil(m.atEndOfMonth().plusDays(1)).toList();
            return new MonthHours(m.toString(), (int) days.stream().filter(d -> c.hours(d) > 0).count(), r(days.stream().mapToDouble(c::hours).sum()),
                    days.stream().filter(d -> c.holidayPart(d) > 0).map(LocalDate::toString).toList());
        }).toList();
    }

    @PutMapping("/rules")
    Rules saveRules(@Valid @RequestBody RulesInput in) {
        if (currentUser.get().getRole() != AppUser.Role.ADMIN) throw ApiException.forbidden();
        jdbc.sql("update app_settings set work_calendar = cast(:c as jsonb), break_minutes = :b, overtime_rate = :o, extra_rate = :e, rest_day_rate = :r, holiday_rate = :h, overtime_mode = :om where id = 1")
                .param("c", json.writeValueAsString(in.calendar())).param("b", in.breakMinutes()).param("o", in.overtimeRate()).param("e", in.extraRate()).param("r", in.restDayRate())
                .param("h", in.holidayRate()).param("om", in.overtimeMode()).update();
        return rules();
    }

    // ---- giriş çıkış

    private static final String ENTRY = "select id, person_id, day, started_at, ended_at, break_minutes, source, note from attendance ";

    @GetMapping("/me")
    Me me() {
        Optional<Long> p = myPerson();
        if (p.isEmpty()) return new Me(null, null, List.of(), 0, 0);
        return new Me(p.get(), jdbc.sql(ENTRY + "where person_id = :p and ended_at is null").param("p", p.get()).query(Entry.class).optional().orElse(null),
                jdbc.sql(ENTRY + "where person_id = :p and day = :d order by started_at").param("p", p.get()).param("d", LocalDate.now()).query(Entry.class).list(), leaveLeft(person(p.get()), LocalDate.now().getYear()), compLeft(person(p.get()), new WorkDays(rules().calendar())));
    }

    /** Açık giriş varsa çıkış, yoksa giriş yapar. Mola, 6 saatten uzun çalışmada kurallardaki süre kadar düşülür. */
    @PostMapping("/clock")
    Me clock() {
        Long p = requireMe();
        LocalDateTime now = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS);
        Optional<Entry> open = jdbc.sql(ENTRY + "where person_id = :p and ended_at is null").param("p", p).query(Entry.class).optional();
        if (open.isEmpty()) jdbc.sql("insert into attendance (person_id, day, started_at, source) values (:p, :d, :n, 'CLOCK')").param("p", p).param("d", now.toLocalDate()).param("n", now).update();
        else {
            Duration length = Duration.between(open.get().startedAt(), now);
            if (length.toHours() >= 20) throw ApiException.rule("%s günü çıkış yapılmamış. Ofis o günün çıkış saatini düzeltmeli.".formatted(open.get().day()));
            if (length.toSeconds() < 1) throw ApiException.rule("Az önce giriş yaptınız");
            jdbc.sql("update attendance set ended_at = :n, break_minutes = :b where id = :id").param("n", now).param("b", length.toHours() >= 6 ? rules().breakMinutes() : 0).param("id", open.get().id()).update();
        }
        return me();
    }

    @GetMapping("/entries")
    List<Entry> entries(@RequestParam Long personId, @RequestParam String month) {
        access(personId);
        YearMonth m = parse(month);
        return jdbc.sql(ENTRY + "where person_id = :p and day between :f and :t order by started_at").param("p", personId).param("f", m.atDay(1)).param("t", m.atEndOfMonth()).query(Entry.class).list();
    }

    @PostMapping("/entries")
    void addEntry(@Valid @RequestBody EntryInput in) {
        requireManager();
        person(in.personId());
        requireOpen(in.personId(), in.day());
        saveEntry(null, in);
    }

    @PutMapping("/entries/{id}")
    void updateEntry(@PathVariable Long id, @Valid @RequestBody EntryInput in) {
        requireManager();
        requireOpen(in.personId(), in.day());
        requireOpen(in.personId(), jdbc.sql("select day from attendance where id = :id").param("id", id).query(LocalDate.class).optional().orElseThrow(() -> ApiException.notFound("Kayıt")));
        saveEntry(id, in);
    }

    private void saveEntry(Long id, EntryInput in) {
        LocalDateTime start = in.day().atTime(in.start());
        if (in.end() == null) throw ApiException.rule("Çıkış saati girilmeli");
        LocalDateTime end = in.end().isAfter(in.start()) ? in.day().atTime(in.end()) : in.day().plusDays(1).atTime(in.end()); // gece vardiyası
        if (Duration.between(start, end).toMinutes() <= in.breakMinutes()) throw ApiException.rule("Mola, çalışma süresinden uzun olamaz");
        if (jdbc.sql("select count(*) from attendance where person_id = :p and id <> :id and started_at < :e and coalesce(ended_at, 'infinity') > :s").param("p", in.personId())
                .param("id", id == null ? 0L : id).param("e", end).param("s", start).query(Long.class).single() > 0) throw ApiException.rule("Bu saatler başka bir kayıtla çakışıyor");
        var q = jdbc.sql(id == null ? "insert into attendance (person_id, day, started_at, ended_at, break_minutes, source, note) values (:p, :d, :s, :e, :b, 'MANUAL', :n)"
                        : "update attendance set day = :d, started_at = :s, ended_at = :e, break_minutes = :b, note = :n where id = :id and person_id = :p")
                .param("p", in.personId()).param("d", in.day()).param("s", start).param("e", end).param("b", in.breakMinutes()).param("n", in.note(), Types.VARCHAR);
        if (id != null) q = q.param("id", id);
        if (q.update() == 0) throw ApiException.notFound("Kayıt");
    }

    @DeleteMapping("/entries/{id}")
    void deleteEntry(@PathVariable Long id) {
        requireManager();
        jdbc.sql(ENTRY + "where id = :id").param("id", id).query(Entry.class).optional().ifPresent(e -> requireOpen(e.personId(), e.day()));
        if (jdbc.sql("delete from attendance where id = :id").param("id", id).update() == 0) throw ApiException.notFound("Kayıt");
    }

    // ---- ay kapanışı ve mesai izni

    /** Fazla mesainin karşılığını ücret ya da izin olarak kesinleştirir. */
    @PostMapping("/month/{month}/settle")
    void settle(@PathVariable String month, @Valid @RequestBody SettleInput in) {
        requireManager();
        YearMonth m = parse(month);
        if (!m.isBefore(YearMonth.now())) throw ApiException.rule("Ay bitmeden kapatılamaz");
        Sheet s = month(month, in.personId()).people().stream().findFirst().orElseThrow(() -> ApiException.notFound("Çalışan"));
        if (s.days().stream().anyMatch(TimesheetCalculator.Day::open)) throw ApiException.rule("Çıkışı yapılmamış gün var, önce düzeltin");
        if (settlement(in.personId(), m) != null) throw ApiException.rule("Bu ay zaten kapatılmış");
        jdbc.sql("insert into overtime_settlement (person_id, month, mode, hours, decided_by) values (:p, :m, :o, :h, :u)").param("p", in.personId()).param("m", m.toString()).param("o", in.mode())
                .param("h", s.paidEquivalent()).param("u", currentUser.get().getFullName()).update();
    }

    @DeleteMapping("/month/{month}/settle/{personId}")
    void reopen(@PathVariable String month, @PathVariable Long personId) {
        requireManager();
        YearMonth m = parse(month);
        Settlement s = settlement(personId, m);
        if (s == null) throw ApiException.notFound("Ay kapanışı");
        if (s.mode().equals("LEAVE") && compLeft(person(personId), new WorkDays(rules().calendar())) < s.hours().doubleValue()) throw ApiException.rule("Bu aydan kazanılan izin kullanılmış, kapanış geri alınamaz");
        jdbc.sql("delete from overtime_settlement where person_id = :p and month = :m").param("p", personId).param("m", m.toString()).update();
    }

    private Settlement settlement(Long person, YearMonth m) {
        return jdbc.sql("select mode, hours, decided_by from overtime_settlement where person_id = :p and month = :m").param("p", person).param("m", m.toString()).query(Settlement.class).optional().orElse(null);
    }

    private void requireOpen(Long person, LocalDate day) {
        if (settlement(person, YearMonth.from(day)) != null) throw ApiException.rule("%s ayı kapatılmış. Değiştirmek için önce kapanışı geri alın.".formatted(YearMonth.from(day)));
    }

    /** Kazanılan mesai izni - kullanılan, saat. */
    private double compLeft(Person p, WorkDays c) {
        double earned = jdbc.sql("select coalesce(sum(hours), 0) from overtime_settlement where person_id = :p and mode = 'LEAVE'").param("p", p.id()).query(BigDecimal.class).single().doubleValue();
        return r(earned - jdbc.sql(LEAVE + " where l.person_id = :p and l.status = 'APPROVED' and d.behavior = 'COMP'").param("p", p.id()).query(Leave.class).list().stream().mapToDouble(l -> compHours(p, l, c)).sum());
    }

    private static double compHours(Person p, Leave l, WorkDays c) {
        return l.fromDay().datesUntil(l.toDay().plusDays(1)).mapToDouble(d -> c.hours(d, p.workWeek())).sum() * (l.halfDay() ? 0.5 : 1);
    }

    private void requireComp(Leave l) {
        if (!l.behavior().equals("COMP")) return;
        WorkDays c = new WorkDays(rules().calendar());
        Person p = person(l.personId());
        double need = compHours(p, l, c), left = compLeft(p, c);
        if (need > left + 1e-6) throw ApiException.rule("Mesai izni yetmiyor: %s saat gerekli, %s saat var".formatted(text(need), text(left)));
    }

    private static String text(double v) {
        return BigDecimal.valueOf(v).stripTrailingZeros().toPlainString().replace('.', ',');
    }

    // ---- izin

    private static final String LEAVE = """
            select l.id, l.person_id, p.name as person_name, l.type_id, d.name as type_name, d.behavior, l.from_day, l.to_day, l.half_day, l.status, l.note, l.decided_by, 0 as days
            from leave_request l join person p on p.id = l.person_id join definition d on d.id = l.type_id
            """;

    @GetMapping("/leaves")
    List<Leave> leaves(@RequestParam(defaultValue = "0") long personId) {
        Long me = myPerson().orElse(-1L);
        if (!manager() && personId != 0 && personId != me) throw ApiException.forbidden();
        WorkDays c = new WorkDays(rules().calendar());
        return jdbc.sql(LEAVE + " where (:p = 0 or l.person_id = :p) and (:all or l.person_id = :me) order by (l.status = 'REQUESTED') desc, l.from_day desc limit 1000").param("p", personId).param("all", manager())
                .param("me", me).query(Leave.class).list().stream().map(l -> withDays(l, c)).toList();
    }

    private static Leave withDays(Leave l, WorkDays c) {
        return new Leave(l.id(), l.personId(), l.personName(), l.typeId(), l.typeName(), l.behavior(), l.fromDay(), l.toDay(), l.halfDay(), l.status(), l.note(), l.decidedBy(),
                l.halfDay() ? 0.5 : c.leaveDays(l.fromDay(), l.toDay()));
    }

    /** Ofis girerse doğrudan onaylı, çalışan girerse talep olur. */
    @PostMapping("/leaves")
    void addLeave(@Valid @RequestBody LeaveInput in) {
        boolean manager = manager();
        Long person = manager && in.personId() != null ? in.personId() : requireMe();
        Person p = person(person);
        Definitions.Definition type = definitions.require(Definitions.Kind.LEAVE_TYPE, in.typeId(), "İzin türü");
        if (in.toDay().isBefore(in.fromDay())) throw ApiException.rule("Son gün, ilk günden önce olamaz");
        if (in.fromDay().plusYears(1).isBefore(in.toDay())) throw ApiException.rule("İzin en fazla bir yıl olabilir");
        if (in.halfDay() && !in.fromDay().equals(in.toDay())) throw ApiException.rule("Yarım gün izin tek gün için girilir");
        if (jdbc.sql("select count(*) from leave_request where person_id = :p and status <> 'REJECTED' and from_day <= :t and to_day >= :f").param("p", person).param("f", in.fromDay()).param("t", in.toDay())
                .query(Long.class).single() > 0) throw ApiException.rule("Bu tarihlerde zaten izin var");
        requireComp(new Leave(null, person, p.name(), type.id(), type.name(), type.behavior(), in.fromDay(), in.toDay(), in.halfDay(), "REQUESTED", null, null, 0));
        jdbc.sql("insert into leave_request (person_id, type_id, from_day, to_day, half_day, status, note, decided_by) values (:p, :t, :f, :to, :h, :s, :n, :by)").param("p", person)
                .param("t", in.typeId()).param("f", in.fromDay()).param("to", in.toDay()).param("h", in.halfDay()).param("s", manager ? "APPROVED" : "REQUESTED").param("n", in.note(), Types.VARCHAR)
                .param("by", manager ? currentUser.get().getFullName() : null, Types.VARCHAR).update();
        if (manager) return;
        // Talep ve onay modülü açıksa izin ortak onay zincirinden geçer (amir, sonra tanımlı adımlar); değilse eskisi gibi ofise haber gider
        Long leave = jdbc.sql("select max(id) from leave_request where person_id = :p and from_day = :f and to_day = :t").param("p", person).param("f", in.fromDay()).param("t", in.toDay()).query(Long.class).single();
        java.time.format.DateTimeFormatter tr = java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy", new java.util.Locale("tr", "TR"));
        String when = in.fromDay().equals(in.toDay()) ? in.fromDay().format(tr) + (in.halfDay() ? " (yarım gün)" : "") : in.fromDay().format(tr) + " - " + in.toDay().format(tr);
        boolean sent = modules.has(com.derli.settings.Modules.TALEP)
                && requests.openFor("LEAVE", currentUser.get().getId(), person, type.name() + ": " + when, in.note() == null || in.note().isBlank() ? null : in.note().trim(), "LEAVE", leave, null, null).isPresent();
        if (!sent) notifier.send(jdbc.sql("select a.id from app_user a where a.active and " + com.derli.security.Access.sqlHas("a", "ik.hepsi")).query(Long.class).list(), "%s izin istedi: %s – %s".formatted(p.name(), in.fromDay(), in.toDay()), "/calisanlar?t=izin");
    }

    /** İzin talebi onay zincirinde karara bağlandı: izin kesinleşir, reddedilir ya da (çalışan vazgeçtiyse) silinir. */
    @org.springframework.context.event.EventListener
    public void on(com.derli.request.RequestController.Decided e) {
        if (!"LEAVE".equals(e.sourceKind()) || e.sourceId() == null) return;
        if (e.outcome().equals("CANCELLED")) {
            jdbc.sql("delete from leave_request where id = :id and status = 'REQUESTED'").param("id", e.sourceId()).update();
            return;
        }
        boolean approved = e.outcome().equals("APPROVED");
        // Mesai izni onaylanırken kazanılmış hak yeniden denetlenir; yetmiyorsa onay geri döner
        if (approved) jdbc.sql(LEAVE + " where l.id = :id and l.status <> 'APPROVED'").param("id", e.sourceId()).query(Leave.class).optional().ifPresent(this::requireComp);
        jdbc.sql("update leave_request set status = :s, decided_by = :by where id = :id").param("s", approved ? "APPROVED" : "REJECTED").param("by", currentUser.get().getFullName()).param("id", e.sourceId()).update();
    }

    @PostMapping("/leaves/{id}/{decision}")
    void decide(@PathVariable Long id, @PathVariable String decision) {
        requireManager();
        String status = switch (decision) {
            case "approve" -> "APPROVED";
            case "reject" -> "REJECTED";
            default -> throw ApiException.notFound("İşlem");
        };
        if (status.equals("APPROVED")) jdbc.sql(LEAVE + " where l.id = :id and l.status <> 'APPROVED'").param("id", id).query(Leave.class).optional().ifPresent(this::requireComp);
        if (jdbc.sql("update leave_request set status = :s, decided_by = :by where id = :id and status <> :s").param("s", status).param("by", currentUser.get().getFullName()).param("id", id).update() == 0)
            throw ApiException.notFound("İzin");
        // Ofis izni kendi ekranından karara bağladıysa onaydaki talep de kapanır
        requests.closeLinked("LEAVE", id, status);
        Leave l = jdbc.sql(LEAVE + " where l.id = :id").param("id", id).query(Leave.class).single();
        jdbc.sql("select user_id from person where id = :p and user_id is not null").param("p", l.personId()).query(Long.class).optional().ifPresent(u ->
                notifier.send(List.of(u), "İzniniz %s: %s – %s".formatted(status.equals("APPROVED") ? "onaylandı" : "reddedildi", l.fromDay(), l.toDay()), "/mesaim"));
    }

    @DeleteMapping("/leaves/{id}")
    void deleteLeave(@PathVariable Long id) {
        Leave l = jdbc.sql(LEAVE + " where l.id = :id").param("id", id).query(Leave.class).optional().orElseThrow(() -> ApiException.notFound("İzin"));
        access(l.personId());
        if (!manager() && !l.status().equals("REQUESTED")) throw ApiException.rule("Karara bağlanmış izin yalnızca ofis tarafından silinebilir");
        requests.closeLinked("LEAVE", id, "CANCELLED");
        jdbc.sql("delete from leave_request where id = :id").param("id", id).update();
    }

    // ---- puantaj

    /** Ay sonundan sonra hafta bitmediyse o haftanın fazla mesaisi gelecek ayın puantajına yazılır. */
    @GetMapping("/month/{month}")
    public Month month(@PathVariable String month, @RequestParam(defaultValue = "0") long personId) {
        Long only = manager() ? (personId == 0 ? null : personId) : requireMe();
        YearMonth m = parse(month);
        Rules rules = rules();
        WorkDays c = new WorkDays(rules.calendar());
        LocalDate today = LocalDate.now();
        List<Sheet> out = new ArrayList<>();
        for (Person p : jdbc.sql(PERSON + """
                where (cast(:p as bigint) is null or id = :p) and (active or id = :p) and (started_on is null or started_on <= :t) and (left_on is null or left_on >= :f) order by tr_norm(name)
                """).param("p", only, Types.BIGINT).param("f", m.atDay(1)).param("t", m.atEndOfMonth()).query(this::toPerson).list()) {
            YearData y = load(p, m.getYear());
            TimesheetCalculator.Totals t = totals(p, y, m, rules, c, today);
            double year = 0;
            for (int i = 1; i <= m.getMonthValue(); i++) year += totals(p, y, YearMonth.of(m.getYear(), i), rules, c, today).overtime();
            double logged = jdbc.sql("select coalesce(sum(w.minutes), 0) from work_log w join person q on q.user_id = w.user_id where q.id = :p and w.work_date between :f and :t").param("p", p.id())
                    .param("f", m.atDay(1)).param("t", m.atEndOfMonth()).query(Long.class).single() / 60.0;
            double equivalent = t.overtime() * rules.overtimeRate().doubleValue() + t.extra() * rules.extraRate().doubleValue() + t.restDay() * rules.restDayRate().doubleValue() + t.holiday() * rules.holidayRate().doubleValue();
            double used = leaveUsed(p, m.getYear(), c);
            out.add(new Sheet(p, days(p, y, m.atDay(1), m.atEndOfMonth(), c), t, r(logged), r(equivalent), r(year), used, p.annualLeaveDays() - used,
                    sgkDays(p, y, m, t.absentDays()), settlement(p.id(), m), compLeft(p, c)));
        }
        double[] hours = m.atDay(1).datesUntil(m.atEndOfMonth().plusDays(1)).mapToDouble(c::hours).filter(h -> h > 0).toArray();
        return new Month(m.toString(), hours.length, r(Arrays.stream(hours).sum()), rules, out);
    }

    /** Servis ve projeye yazılan süreler, tek listede. */
    @GetMapping("/work")
    List<Work> work(@RequestParam Long personId, @RequestParam String month) {
        access(personId);
        YearMonth m = parse(month);
        return jdbc.sql("""
                select w.work_date as date, case when w.ticket_id is null then 'Proje' else 'Servis' end as kind, coalesce(k.no, t.code) as code, coalesce(c.title, t.title) as title,
                       case when w.ticket_id is null then '/isler/' || t.id else '/servis/' || k.id end as link, w.minutes, w.note
                from work_log w join person p on p.user_id = w.user_id left join ticket k on k.id = w.ticket_id left join customer c on c.id = k.customer_id left join task_row t on t.id = w.task_id
                where p.id = :p and w.work_date between :f and :t order by w.work_date desc, w.id desc
                """).param("p", personId).param("f", m.atDay(1)).param("t", m.atEndOfMonth()).query(Work.class).list();
    }

    private record YearData(Map<LocalDate, Double> worked, Set<LocalDate> open, List<Leave> leaves) {}

    private YearData load(Person p, int year) {
        Map<LocalDate, Double> worked = new HashMap<>();
        Set<LocalDate> open = new HashSet<>();
        for (Entry e : jdbc.sql(ENTRY + "where person_id = :p and day between :f and :t").param("p", p.id()).param("f", LocalDate.of(year, 1, 1).minusDays(7)).param("t", LocalDate.of(year, 12, 31)).query(Entry.class).list()) {
            if (e.endedAt() == null) open.add(e.day());
            else worked.merge(e.day(), Math.max(0, Duration.between(e.startedAt(), e.endedAt()).toSeconds() / 3600.0 - e.breakMinutes() / 60.0), Double::sum);
        }
        return new YearData(worked, open, jdbc.sql(LEAVE + " where l.person_id = :p and l.status = 'APPROVED' and l.to_day >= :f and l.from_day <= :t").param("p", p.id())
                .param("f", LocalDate.of(year, 1, 1).minusDays(7)).param("t", LocalDate.of(year, 12, 31)).query(Leave.class).list());
    }

    private static List<TimesheetCalculator.Day> days(Person p, YearData y, LocalDate from, LocalDate to, WorkDays c) {
        return from.datesUntil(to.plusDays(1)).map(d -> {
            boolean employed = (p.startedOn() == null || !d.isBefore(p.startedOn())) && (p.leftOn() == null || !d.isAfter(p.leftOn()));
            Leave l = y.leaves().stream().filter(x -> !d.isBefore(x.fromDay()) && !d.isAfter(x.toDay())).findFirst().orElse(null);
            return new TimesheetCalculator.Day(d, employed ? c.hours(d, p.workWeek()) : 0, r(y.worked().getOrDefault(d, 0.0)), c.holidayPart(d), l == null ? null : l.typeName(), l == null ? 0 : l.halfDay() ? 0.5 : 1, y.open().contains(d));
        }).toList();
    }

    private static TimesheetCalculator.Totals totals(Person p, YearData y, YearMonth m, Rules rules, WorkDays c, LocalDate today) {
        LocalDate first = m.atDay(1), monday = first.with(java.time.temporal.TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        return TimesheetCalculator.month(days(p, y, monday, m.atEndOfMonth(), c), first, m.atEndOfMonth(), weekly(p, rules), rules.calendar().weeklyLimitHours(), today);
    }

    private double leaveUsed(Person p, int year, WorkDays c) {
        return jdbc.sql(LEAVE + " where l.person_id = :p and l.status = 'APPROVED' and d.behavior = 'ANNUAL' and l.from_day <= :t and l.to_day >= :f").param("p", p.id()).param("f", LocalDate.of(year, 1, 1))
                .param("t", LocalDate.of(year, 12, 31)).query(Leave.class).list().stream().mapToDouble(l -> l.halfDay() ? 0.5 : c.leaveDays(l.fromDay().getYear() < year ? LocalDate.of(year, 1, 1) : l.fromDay(),
                        l.toDay().getYear() > year ? LocalDate.of(year, 12, 31) : l.toDay())).sum();
    }

    private double leaveLeft(Person p, int year) {
        return p.annualLeaveDays() - leaveUsed(p, year, new WorkDays(rules().calendar()));
    }

    private static final String PERSON = "select id, name, title, started_on, left_on, annual_leave_days, work_week::text from person ";

    private Person toPerson(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new Person(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getObject(4, LocalDate.class), rs.getObject(5, LocalDate.class), rs.getInt(6),
                rs.getString(7) == null ? null : json.readValue(rs.getString(7), new tools.jackson.core.type.TypeReference<List<Double>>() {}));
    }

    /**
     * SGK gün önerisi: eksiksiz ay 30 gündür; ücretsiz izin, devamsızlık veya ay içinde giriş-çıkış varsa ayın takvim gününden düşülür.
     * Rapor gibi özel durumları mali müşavir değerlendirir.
     */
    private static int sgkDays(Person p, YearData y, YearMonth m, int absentDays) {
        long employed = m.atDay(1).datesUntil(m.atEndOfMonth().plusDays(1)).filter(d -> (p.startedOn() == null || !d.isBefore(p.startedOn())) && (p.leftOn() == null || !d.isAfter(p.leftOn()))).count();
        long unpaid = m.atDay(1).datesUntil(m.atEndOfMonth().plusDays(1)).filter(d -> y.leaves().stream().anyMatch(l -> "UNPAID".equals(l.behavior()) && !l.halfDay() && !d.isBefore(l.fromDay()) && !d.isAfter(l.toDay()))).count();
        long missing = m.lengthOfMonth() - employed + unpaid + absentDays;
        return missing == 0 ? 30 : (int) Math.max(0, Math.min(30, m.lengthOfMonth() - missing));
    }

    private static double weekly(Person p, Rules rules) {
        return (p.workWeek() != null ? p.workWeek() : rules.calendar().week()).stream().mapToDouble(x -> x).sum();
    }

    private Person person(Long id) {
        return jdbc.sql(PERSON + " where id = :p").param("p", id).query(this::toPerson).optional().orElseThrow(() -> ApiException.notFound("Çalışan"));
    }

    private static YearMonth parse(String month) {
        try {
            return YearMonth.parse(month);
        } catch (DateTimeException e) {
            throw ApiException.rule("Ay YYYY-AA biçiminde olmalı");
        }
    }

    private static double r(double v) {
        return Math.round(v * 100) / 100.0;
    }
}
