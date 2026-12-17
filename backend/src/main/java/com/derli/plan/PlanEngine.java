package com.derli.plan;

import com.derli.plan.PlanData.*;
import com.derli.plan.PlanResult.*;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Planı gün gün yürütür: her gün işte kim varsa onun gücü, zamanı ve ekip kaybıyla o günün üretimi bulunur,
 * kalan adam-günden düşülür. Veritabanı ve Spring bilmez; aynı girdi hep aynı sonucu verir.
 *
 * <p>Zaman, epoch günü + günün kesri olarak taşınır (ör. 20500,25 = günün dörtte biri geçmiş).
 */
public final class PlanEngine {
    private static final double EPS = 1e-9;
    private static final int HORIZON_DAYS = 40 * 366;

    private final PlanData plan;
    private final WorkCalendar calendar;
    private final Map<String, Team> teams;
    private final Map<String, Stage> stages;
    private final List<Finding> findings = new ArrayList<>();
    private final Map<String, Map<LocalDate, Integer>> roleDays = new HashMap<>(); // ekip|rol -> gün -> aynı anda süren iş

    private PlanEngine(PlanData plan) {
        this.plan = plan;
        this.calendar = new WorkCalendar(plan.calendar());
        this.teams = index(plan.teams(), Team::key);
        this.stages = index(plan.stages(), Stage::key);
    }

    public static PlanResult calculate(PlanData plan) {
        return new PlanEngine(plan).run();
    }

    /**
     * Ekibin o günkü gerçek gücü. En güçlü kişi tam sayılır, sonraki her kişi bir öncekinin decay katı
     * kadar katkı verir. Kişi arttıkça süre giderek daha az kısalır, hiç uzamaz.
     */
    static double teamPower(List<Double> powers, double decay) {
        double total = 0, weight = 1;
        for (double p : powers.stream().sorted(Comparator.reverseOrder()).toList()) {
            total += p * weight;
            weight *= decay;
        }
        return total;
    }

    private record Span(double start, double finish) {}
    private static final class NoCapacity extends RuntimeException {
        NoCapacity(String message) {
            super(message, null, false, false);
        }
    }

    private PlanResult run() {
        double planStart = plan.start().toEpochDay();
        Map<String, Span> done = new HashMap<>();
        Map<String, Double> teamFree = new HashMap<>();
        Map<String, Double> roleFree = new HashMap<>();
        List<ItemResult> results = new ArrayList<>();

        for (Item item : order()) {
            try {
                Team team = teams.get(item.team());
                if (team == null) throw new NoCapacity("Ekip seçilmemiş, bu iş hesaba katılmadı");
                double ready = planStart;
                if (item.notBefore() != null) ready = Math.max(ready, item.notBefore().toEpochDay());
                for (String dep : item.after()) {
                    if (!done.containsKey(dep)) throw new NoCapacity("Beklediği iş hesaplanamadığı için bu iş de hesaplanamadı");
                    ready = Math.max(ready, done.get(dep).finish());
                }
                boolean byTeam = plan.flow() == Flow.TEAM;
                if (byTeam) ready = Math.max(ready, teamFree.getOrDefault(team.key(), planStart));

                Map<String, Span> spans = new LinkedHashMap<>();
                for (Stage stage : plan.stages()) {
                    double free = byTeam ? ready : Math.max(ready, roleFree.getOrDefault(team.key() + "|" + stage.key(), ready));
                    spans.put(stage.key(), schedule(item, team, stage, spans, ready, free));
                }
                List<StageResult> out = new ArrayList<>();
                double start = Double.MAX_VALUE, finish = ready;
                for (var e : spans.entrySet()) {
                    Span s = e.getValue();
                    if (effort(item, e.getKey()) <= 0) continue;
                    start = Math.min(start, s.start());
                    finish = Math.max(finish, s.finish());
                    roleFree.put(team.key() + "|" + e.getKey(), s.finish());
                    occupy(team.key() + "|" + e.getKey(), s);
                    out.add(new StageResult(e.getKey(), startDay(s.start()), finishDay(s), round(workDays(s))));
                }
                if (out.isEmpty()) throw new NoCapacity("Adam-gün girilmemiş");
                Span whole = new Span(start, finish);
                done.put(item.key(), whole);
                teamFree.merge(team.key(), finish, Math::max);
                results.add(new ItemResult(item.key(), startDay(start), finishDay(whole), round(workDays(whole)), out));
            } catch (NoCapacity e) {
                findings.add(new Finding(Level.ERROR, item.key(), e.getMessage()));
            }
        }
        LocalDate start = results.stream().map(ItemResult::start).min(Comparator.naturalOrder()).orElse(null);
        LocalDate finish = results.stream().map(ItemResult::finish).max(Comparator.naturalOrder()).orElse(null);
        List<MemberLoad> loads = start == null ? List.of() : loads(start, finish);
        if (start != null) generalFindings(finish, loads);
        findings.sort(Comparator.comparing(Finding::level));
        // Sonuç, kullanıcının satır sırasıyla döner
        Map<String, ItemResult> byKey = index(results, ItemResult::key);
        return new PlanResult(start, finish, plan.items().stream().flatMap(i -> i.effort().values().stream()).mapToDouble(d -> d).sum(),
                start == null ? 0 : (int) start.datesUntil(finish.plusDays(1)).filter(d -> calendar.hours(d) > 0).count(),
                plan.items().stream().map(i -> byKey.get(i.key())).filter(Objects::nonNull).toList(), loads, findings);
    }

    /**
     * Aşamanın "overlap" kadarlık işi önceki aşama sürerken, kalanı önceki bittikten sonra yapılır.
     * Örtüşme önceki aşamanın süresine sığmazsa sığdığı kadarı sayılır; sonuç asla imkânsız kısalmaz.
     */
    private Span schedule(Item item, Team team, Stage stage, Map<String, Span> spans, double ready, double free) {
        double prevStart = ready, prevFinish = ready;
        List<Span> previous = stage.after().stream().filter(k -> effort(item, k) > 0).map(spans::get).filter(Objects::nonNull).toList();
        // Boş bırakılan ara aşama, zinciri koparmasın diye kendi öncülünün bitişini taşır
        for (String k : stage.after()) if (spans.containsKey(k)) prevFinish = Math.max(prevFinish, spans.get(k).finish());
        if (!previous.isEmpty()) prevStart = previous.stream().mapToDouble(Span::start).min().getAsDouble();

        double md = effort(item, stage.key());
        if (md <= 0) return new Span(prevFinish, prevFinish);
        Params p = params(item, stage);
        double work = md * (1 + p.risk()) * (1 + p.drag());

        if (previous.isEmpty()) {
            double s = advanceToWork(Math.max(prevFinish, free), team, stage, p);
            return new Span(s, forward(s, work, team, stage, p));
        }
        double floor = Math.max(prevStart, free);
        double[] back = backward(prevFinish, work * p.overlap(), floor, team, stage, p);
        double finish = forward(Math.max(prevFinish, free), work - back[1], team, stage, p);
        double start = back[1] > EPS ? back[0] : advanceToWork(Math.max(prevFinish, free), team, stage, p);
        if (plan.flow() == Flow.TEAM && back[1] < work * p.overlap() * 0.98)
            findings.add(new Finding(Level.WARN, item.key(), "%s: %%%d'i önceki aşamayla birlikte yürüsün denmiş ama en fazla %%%d'i sığıyor. Hesapta sığan kadarı kullanıldı."
                    .formatted(stage.name(), Math.round(p.overlap() * 100), Math.round(back[1] / work * 100))));
        return new Span(start, finish);
    }

    private double forward(double t, double work, Team team, Stage stage, Params p) {
        long limit = (long) t + HORIZON_DAYS;
        while (work > EPS) {
            long day = (long) Math.floor(t + EPS);
            if (day > limit) throw new NoCapacity("%s için %s ekibinde yeterli kişi yok".formatted(stage.name(), team.name()));
            double left = 1 - Math.max(0, t - day);
            double rate = rate(team, stage, p, LocalDate.ofEpochDay(day));
            if (rate * left >= work - EPS && rate > 0) return t + work / rate;
            work -= rate * left;
            t = day + 1;
        }
        return t;
    }

    /** [başlangıç, yapılabilen iş]; floor'dan geriye gidilmez. */
    private double[] backward(double t, double work, double floor, Team team, Stage stage, Params p) {
        double doneWork = 0, start = t;
        while (work - doneWork > EPS && t > floor + EPS) {
            long day = (long) Math.ceil(t - EPS) - 1;
            double from = Math.max(floor, day);
            double rate = rate(team, stage, p, LocalDate.ofEpochDay(day));
            double possible = rate * (t - from);
            if (possible > 0) start = from;
            if (possible >= work - doneWork) return new double[] {t - (work - doneWork) / rate, work};
            doneWork += possible;
            t = from;
        }
        return new double[] {start, doneWork};
    }

    /** Başlangıç tarihi tatile veya ekipte kimsenin olmadığı güne düşmesin. */
    private double advanceToWork(double t, Team team, Stage stage, Params p) {
        long day = (long) Math.floor(t + EPS);
        for (int i = 0; i < HORIZON_DAYS; i++, day++)
            if (rate(team, stage, p, LocalDate.ofEpochDay(day)) > 0) return Math.max(t, day);
        throw new NoCapacity("%s için %s ekibinde kimse yok".formatted(stage.name(), team.name()));
    }

    private double rate(Team team, Stage stage, Params p, LocalDate d) {
        double factor = calendar.factor(d);
        if (factor <= 0) return 0;
        List<Double> powers = new ArrayList<>();
        for (Member m : team.members()) {
            double power = m.role().equals(stage.key()) ? power(m, d) : 0;
            if (power > 0) powers.add(power);
        }
        return factor * teamPower(powers, p.decay());
    }

    /** Kişinin o günkü katkısı: güç x zaman x (tarihi belli olmayan izinlerin yıla yayılan payı). */
    private double power(Member m, LocalDate d) {
        if (m.leaves().stream().anyMatch(r -> r.covers(d))) return 0;
        // Dönemler çakışırsa sonra yazılan geçerlidir
        for (int i = m.periods().size() - 1; i >= 0; i--) {
            Period period = m.periods().get(i);
            if (period.covers(d)) return period.power() * period.allocation() * (1 - unplannedLeave(m, d.getYear()));
        }
        return 0;
    }

    private final Map<String, Double> leaveCache = new HashMap<>();

    private double unplannedLeave(Member m, int year) {
        return leaveCache.computeIfAbsent(m.key() + "|" + year, k -> calendar.unplannedLeave(m.leaves(), m.annualLeaveDays(), year));
    }

    private List<MemberLoad> loads(LocalDate start, LocalDate finish) {
        List<MemberLoad> out = new ArrayList<>();
        for (Team team : plan.teams())
            for (Member m : team.members()) {
                Set<LocalDate> busyDays = roleDays.getOrDefault(team.key() + "|" + m.role(), Map.of()).keySet();
                Workload l = Workload.of(calendar, plan.calendar().weeklyLimitHours(), start, finish, busyDays, d -> share(m, d));
                if (l.absent()) continue;
                l.overtimeByYear().forEach((y, h) -> {
                    if (h > plan.calendar().yearlyOvertimeLimit())
                        findings.add(new Finding(Level.ERROR, null, "%s için %d yılında %d saat fazla mesai çıkıyor, yıllık sınır %d saat."
                                .formatted(m.name(), y, Math.round(h), Math.round(plan.calendar().yearlyOvertimeLimit()))));
                });
                out.add(new MemberLoad(team.key(), m.key(), round(l.busy()), round(l.overtime())));
            }
        return out;
    }

    private static double share(Member m, LocalDate d) {
        if (m.leaves().stream().anyMatch(r -> r.covers(d))) return 0;
        for (int i = m.periods().size() - 1; i >= 0; i--) if (m.periods().get(i).covers(d)) return m.periods().get(i).allocation();
        return 0;
    }

    private void generalFindings(LocalDate finish, List<MemberLoad> loads) {
        if (!plan.calendar().officialHolidays())
            findings.add(new Finding(Level.WARN, null, "Resmî tatiller hesaba katılmıyor, bitiş tarihi olduğundan erken görünür."));
        else if (finish.getYear() > Holidays.VERIFIED_UNTIL)
            findings.add(new Finding(Level.INFO, null, "%d sonrasındaki dini bayramlar hesaplanan tarihlerdir, bir gün oynayabilir.".formatted(Holidays.VERIFIED_UNTIL)));

        List<String> noLeave = plan.teams().stream().flatMap(t -> t.members().stream())
                .filter(m -> m.annualLeaveDays() == 0 && m.leaves().isEmpty()).map(Member::name).toList();
        if (!noLeave.isEmpty())
            findings.add(new Finding(Level.WARN, null, "Yıllık izni girilmemiş kişiler var: %s".formatted(String.join(", ", noLeave))));

        for (Team team : plan.teams())
            for (Stage stage : plan.stages()) {
                String key = team.key() + "|" + stage.key();
                if (!roleDays.containsKey(key)) continue;
                List<Member> crew = team.members().stream().filter(m -> m.role().equals(stage.key())).toList();
                if (roleDays.get(key).values().stream().anyMatch(n -> n > 1))
                    findings.add(new Finding(Level.ERROR, null, "%s ekibinde %s aynı günlerde birden fazla işte görünüyor.".formatted(team.name(), stage.name())));
                Params p = stage.params();
                if (crew.size() > 1) {
                    // Herkesin aynı anda ekipte olduğu varsayımıyla: son kişi gücü artırıyor mu?
                    List<Double> powers = crew.stream().map(m -> m.periods().getLast()).map(x -> x.power() * x.allocation())
                            .sorted(Comparator.reverseOrder()).toList();
                    double all = teamPower(powers, p.decay());
                    double less = teamPower(powers.subList(0, powers.size() - 1), p.decay());
                    if (all - less < 0.15)
                        findings.add(new Finding(Level.WARN, null, "%s ekibinde %s için %d kişi var ama sonuncusunun katkısı yalnızca %%%d kişilik."
                                .formatted(team.name(), stage.name(), crew.size(), Math.round((all - less) * 100))));
                }
            }
        Map<String, String> names = plan.teams().stream().flatMap(t -> t.members().stream().map(m -> Map.entry(t.key() + "|" + m.key(), m.name())))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (a, b) -> a));
        List<String> idle = loads.stream().filter(l -> l.busy() < 0.4)
                .map(l -> "%s %%%d".formatted(names.get(l.team() + "|" + l.member()), Math.round(l.busy() * 100))).toList();
        if (!idle.isEmpty()) findings.add(new Finding(Level.WARN, null, "Doluluğu %%40'ın altında kalanlar: %s".formatted(String.join(", ", idle))));
    }

    // ---- yardımcılar

    /** Bağımlılıklara uyan, kullanıcının sırasını olabildiğince koruyan sıra. Döngüdeki işler hata olarak bildirilir. */
    private List<Item> order() {
        List<Item> out = new ArrayList<>(), left = new ArrayList<>(plan.items());
        Set<String> known = plan.items().stream().map(Item::key).collect(Collectors.toSet());
        Set<String> placed = new HashSet<>();
        while (!left.isEmpty()) {
            Optional<Item> next = left.stream().filter(i -> i.after().stream().allMatch(a -> placed.contains(a) || !known.contains(a))).findFirst();
            if (next.isEmpty()) {
                left.forEach(i -> findings.add(new Finding(Level.ERROR, i.key(), "İşler birbirini bekliyor, döngü var")));
                break;
            }
            out.add(next.get());
            placed.add(next.get().key());
            left.remove(next.get());
        }
        return out.stream().map(i -> i.after().stream().allMatch(known::contains) ? i : new Item(i.key(), i.group(), i.name(), i.team(),
                i.notBefore(), i.after().stream().filter(known::contains).toList(), i.effort(), i.overrides())).toList();
    }

    private void occupy(String key, Span s) {
        Map<LocalDate, Integer> days = roleDays.computeIfAbsent(key, k -> new HashMap<>());
        // Aynı gün içinde biten ve başlayan iki iş çakışma sayılmaz: yalnızca tam dolu günler sayılır
        for (long d = (long) Math.floor(s.start() + EPS); d < s.finish() - EPS; d++) {
            boolean partial = d < s.start() - EPS || d + 1 > s.finish() + EPS;
            LocalDate date = LocalDate.ofEpochDay(d);
            if (partial) days.putIfAbsent(date, 1);
            else if (calendar.hours(date) > 0) days.merge(date, 1, Integer::sum);
        }
    }

    private Params params(Item item, Stage stage) {
        Params own = item.overrides().get(stage.key());
        Params p = own == null ? stage.params() : own.over(stage.params());
        return p.over(new Params(1.0, 0.0, 0.0, 0.0));
    }

    private static double effort(Item item, String stage) {
        return item.effort().getOrDefault(stage, 0.0);
    }

    private double workDays(Span s) {
        double n = 0;
        for (long d = (long) Math.floor(s.start() + EPS); d < s.finish() - EPS; d++)
            if (calendar.hours(LocalDate.ofEpochDay(d)) > 0) n += Math.min(d + 1, s.finish()) - Math.max(d, s.start());
        return n;
    }

    private static LocalDate startDay(double t) {
        return LocalDate.ofEpochDay((long) Math.floor(t + EPS));
    }

    private static LocalDate finishDay(Span s) {
        return LocalDate.ofEpochDay(Math.max((long) Math.floor(s.start() + EPS), (long) Math.ceil(s.finish() - EPS) - 1));
    }

    private static double round(double v) {
        return Math.round(v * 100) / 100.0;
    }

    private static <T> Map<String, T> index(List<T> list, java.util.function.Function<T, String> key) {
        Map<String, T> m = new LinkedHashMap<>();
        list.forEach(x -> m.put(key.apply(x), x));
        return m;
    }
}
