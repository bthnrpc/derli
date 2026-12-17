package com.derli.plan;

import com.derli.plan.DetailData.*;
import com.derli.plan.DetailResult.*;
import com.derli.plan.PlanData.Params;
import com.derli.plan.PlanResult.Finding;
import com.derli.plan.PlanResult.Level;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;
import java.util.stream.Collectors;

/**
 * İş paketlerini kişilere dağıtıp takvimi çıkarır. Zamanı olaydan olaya ilerletir: biri boşa çıkınca, ekibine uygun
 * ve sırası gelmiş ilk işe verilir. Kişi başladığı işi bitirmeden bırakmaz. Aynı girdi hep aynı sonucu verir.
 */
public final class DetailEngine {
    private static final double EPS = 1e-7;
    private static final int STALL_DAYS = 1500;
    private static final int LONG_LEAVE_DAYS = 7;

    private final DetailData plan;
    private final WorkCalendar calendar;
    private final List<Task> tasks = new ArrayList<>();
    private final List<Worker> workers;
    private final Map<String, List<Task>> byItem = new LinkedHashMap<>();
    private final Map<String, Set<String>> waitsFor = new HashMap<>(); // iş -> bitmesi gereken işler
    private final List<Finding> findings = new ArrayList<>();

    private static final class Task {
        Item item;
        Stage stage;
        Params params;
        double planned, work, done, start = -1, finish = -1, rate;
        int order;
        double tail;
        List<Task> previous = List.of();
        final List<Worker> crew = new ArrayList<>();
        final Set<String> everyone = new LinkedHashSet<>();

        boolean finished() {
            return finish >= 0;
        }

        /** Önceki aşama sürerken yapılabilecek kadarı. */
        double limit() {
            return previous.stream().allMatch(Task::finished) ? work : work * params.overlap();
        }
    }

    private static final class Worker {
        Person person;
        Task task;
        int taskCount;
        final Set<LocalDate> busy = new HashSet<>();
    }

    private DetailEngine(DetailData plan) {
        this.plan = plan;
        this.calendar = new WorkCalendar(plan.calendar());
        this.workers = plan.people().stream().map(p -> {
            Worker w = new Worker();
            w.person = p;
            return w;
        }).toList();
    }

    public static DetailResult calculate(DetailData plan) {
        return new DetailEngine(plan).run();
    }

    private DetailResult run() {
        buildTasks();
        double end = simulate();
        tasks.stream().filter(t -> !t.finished()).collect(Collectors.groupingBy(t -> t.item, LinkedHashMap::new, Collectors.toList()))
                .forEach((item, left) -> findings.add(new Finding(Level.ERROR, item.key(), whyStuck(left))));

        List<ItemResult> items = new ArrayList<>();
        byItem.forEach((key, list) -> {
            List<Task> ok = list.stream().filter(Task::finished).toList();
            if (!ok.isEmpty() && ok.size() == list.size())
                items.add(new ItemResult(key, day(ok.stream().mapToDouble(t -> t.start).min().getAsDouble()),
                        lastDay(ok.stream().mapToDouble(t -> t.finish).max().getAsDouble()),
                        ok.stream().map(t -> new TaskResult(t.stage.key(), day(t.start), lastDay(t.finish), List.copyOf(t.everyone))).toList()));
        });
        LocalDate start = items.stream().map(ItemResult::start).min(Comparator.naturalOrder()).orElse(null);
        LocalDate finish = items.stream().map(ItemResult::finish).max(Comparator.naturalOrder()).orElse(null);
        List<PersonLoad> loads = start == null ? List.of() : loads(start, finish);
        findings.sort(Comparator.comparing(Finding::level));
        return new DetailResult(start, finish, plan.items().stream().flatMap(i -> i.effort().values().stream()).mapToDouble(x -> x).sum(),
                end < 0 || start == null ? 0 : (int) start.datesUntil(finish.plusDays(1)).filter(d -> calendar.hours(d) > 0).count(), items, loads, start == null ? List.of() : months(start, finish), findings);
    }

    private void buildTasks() {
        Map<String, Group> groups = plan.groups().stream().collect(Collectors.toMap(Group::key, g -> g, (a, b) -> a));
        Map<String, List<String>> itemsOfGroup = plan.items().stream().filter(i -> i.group() != null)
                .collect(Collectors.groupingBy(Item::group, Collectors.mapping(Item::key, Collectors.toList())));
        Set<String> known = plan.items().stream().map(Item::key).collect(Collectors.toSet());
        int order = 0;
        for (Item item : plan.items()) {
            Map<String, Task> own = new LinkedHashMap<>();
            for (Stage stage : plan.stages()) {
                double md = item.effort().getOrDefault(stage.key(), 0.0);
                if (md <= 0) continue;
                Task t = new Task();
                t.item = item;
                t.stage = stage;
                t.params = stage.params().over(new Params(1.0, 0.0, 0.0, 0.0));
                t.work = md * (1 + t.params.risk()) * (1 + t.params.drag());
                t.planned = md;
                t.order = order++;
                t.previous = previous(stage, own);
                own.put(stage.key(), t);
                tasks.add(t);
            }
            if (own.isEmpty()) findings.add(new Finding(Level.ERROR, item.key(), "Adam-gün girilmemiş"));
            byItem.put(item.key(), List.copyOf(own.values()));
            Set<String> wait = new LinkedHashSet<>(item.after().stream().filter(known::contains).toList());
            Group g = item.group() == null ? null : groups.get(item.group());
            if (g != null) for (String before : g.after()) if (!before.equals(g.key())) wait.addAll(itemsOfGroup.getOrDefault(before, List.of()));
            waitsFor.put(item.key(), wait);
        }
        if (plan.priority() == Priority.LONGEST) {
            Map<String, Double> memo = new HashMap<>();
            Map<String, List<String>> followers = new HashMap<>();
            waitsFor.forEach((k, v) -> v.forEach(x -> followers.computeIfAbsent(x, z -> new ArrayList<>()).add(k)));
            for (Task t : tasks) t.tail = withinItem(t) + after(t.item.key(), followers, memo, new HashSet<>());
            tasks.sort(Comparator.comparingDouble((Task t) -> -t.tail).thenComparingInt(t -> t.order));
        }
    }

    /** Adam-günü girilmemiş aşama atlanır, onun beklediği aşama beklenir. */
    private List<Task> previous(Stage stage, Map<String, Task> own) {
        Map<String, Stage> all = plan.stages().stream().collect(Collectors.toMap(Stage::key, s -> s));
        Set<Task> out = new LinkedHashSet<>();
        Deque<String> todo = new ArrayDeque<>(stage.after());
        while (!todo.isEmpty()) {
            String k = todo.pop();
            if (own.containsKey(k)) out.add(own.get(k));
            else if (all.containsKey(k)) todo.addAll(all.get(k).after());
        }
        return List.copyOf(out);
    }

    private double withinItem(Task t) {
        return t.work + byItem.get(t.item.key()).stream().filter(n -> n.previous.contains(t)).mapToDouble(this::withinItem).max().orElse(0);
    }

    private double after(String item, Map<String, List<String>> followers, Map<String, Double> memo, Set<String> path) {
        if (memo.containsKey(item)) return memo.get(item);
        if (!path.add(item)) return 0; // döngü ayrıca hata olarak bildirilir
        double best = 0;
        for (String f : followers.getOrDefault(item, List.of()))
            best = Math.max(best, byItem.get(f).stream().filter(t -> t.previous.isEmpty()).mapToDouble(this::withinItem).max().orElse(0)
                    + after(f, followers, memo, path));
        path.remove(item);
        memo.put(item, best);
        return best;
    }

    private double simulate() {
        double t = plan.start().toEpochDay();
        double lastProgress = t;
        List<Task> open = new ArrayList<>(tasks);
        Set<String> doneItems = byItem.entrySet().stream().filter(e -> e.getValue().isEmpty()).map(Map.Entry::getKey).collect(Collectors.toCollection(HashSet::new));
        while (!open.isEmpty() && t - lastProgress < STALL_DAYS) {
            long dayNo = (long) Math.floor(t + EPS);
            LocalDate date = LocalDate.ofEpochDay(dayNo);
            double factor = calendar.factor(date);
            if (factor <= 0) {
                t = dayNo + 1;
                continue;
            }
            release(date);
            double nextReady = assign(open, doneItems, date, t);

            double dt = Math.min(dayNo + 1 - t, nextReady / factor);
            for (Task x : open) if (x.rate > 0) dt = Math.min(dt, (x.limit() - x.done) / (x.rate * factor));
            dt = Math.max(dt, EPS);
            boolean finishedAny = false;
            for (Task x : open) {
                if (x.rate <= 0) continue;
                if (x.start < 0) x.start = t;
                x.done += x.rate * factor * dt;
                progress.merge(YearMonth.from(date), x.rate * factor * dt * x.planned / x.work, Double::sum);
                double present = x.crew.stream().filter(w -> power(w, x.stage.teamId(), date) > 0).count() * dt;
                presence.computeIfAbsent(YearMonth.from(date), k -> new HashMap<>()).merge(x.stage.key(), present, Double::sum);
                lastProgress = t;
                for (Worker w : x.crew) if (power(w, x.stage.teamId(), date) > 0) w.busy.add(date);
                if (x.done >= x.work - EPS * 10 && x.previous.stream().allMatch(Task::finished)) {
                    x.finish = t + dt;
                    x.crew.forEach(w -> w.task = null);
                    x.crew.clear();
                    x.rate = 0;
                    finishedAny = true;
                }
            }
            if (finishedAny) {
                open.removeIf(Task::finished);
                byItem.forEach((k, list) -> {
                    if (!doneItems.contains(k) && list.stream().allMatch(Task::finished)) doneItems.add(k);
                });
            }
            t += dt;
            if (Math.abs(t - Math.rint(t)) < EPS * 10) t = Math.rint(t);
        }
        return open.isEmpty() ? t : -1;
    }

    /** Ekipten ayrılan veya uzun izne çıkan kişi işini devreder; yapılan kısım kaybolmaz. */
    private void release(LocalDate date) {
        for (Worker w : workers) {
            if (w.task == null) continue;
            boolean gone = w.person.periodOn(date) == null;
            boolean longLeave = w.person.leaves().stream().anyMatch(r -> r.covers(date) && r.covers(date.plusDays(LONG_LEAVE_DAYS)));
            if (gone || longLeave) {
                w.task.crew.remove(w);
                w.task = null;
            }
        }
    }

    /** Boştaki kişileri sıradaki işlere verir; bekleyen bir işin hazır olmasına kalan en kısa süreyi (iş günü) döner. */
    private double assign(List<Task> open, Set<String> doneItems, LocalDate date, double now) {
        double nextReady = Double.MAX_VALUE;
        boolean changed = true;
        for (Task x : open) updateRate(x, date);
        while (changed) {
            changed = false;
            nextReady = Double.MAX_VALUE;
            // Önce her işe birer kişi, sonra izin verilen sayıya kadar takviye
            for (int size = 0; size < plan.maxCrew() && !changed; size++)
                for (Task x : open) {
                    if (x.crew.size() != size || x.done >= x.limit() - EPS && x.start >= 0) continue;
                    if (size == 0) {
                        double wait = wait(x, doneItems, date, now);
                        if (wait > EPS) {
                            nextReady = Math.min(nextReady, wait);
                            continue;
                        }
                    }
                    Worker best = free(x, date).findFirst().orElse(null);
                    if (best == null) continue;
                    best.task = x;
                    best.taskCount++;
                    x.crew.add(best);
                    x.everyone.add(best.person.key());
                    updateRate(x, date);
                    changed = true;
                }
        }
        return nextReady;
    }

    /** Bu işe verilebilecek boştaki kişiler: en güçlü, eşitse becerisi en dar, eşitse o güne kadar en az çalışmış olan. */
    private java.util.stream.Stream<Worker> free(Task x, LocalDate date) {
        return workers.stream().filter(w -> w.task == null && (x.item.people().isEmpty() || x.item.people().contains(w.person.key())))
                .filter(w -> power(w, x.stage.teamId(), date) > 0)
                .sorted(Comparator.comparingDouble((Worker w) -> -power(w, x.stage.teamId(), date))
                        .thenComparingInt(w -> w.person.skills().size()).thenComparingInt(w -> w.busy.size()));
    }

    /** 0 ise iş başlayabilir; sonsuz ise başka bir olay beklenir. */
    private double wait(Task x, Set<String> doneItems, LocalDate date, double now) {
        if (x.item.notBefore() != null && x.item.notBefore().toEpochDay() > now + EPS) return Double.MAX_VALUE;
        if (!doneItems.containsAll(waitsFor.get(x.item.key()))) return Double.MAX_VALUE;
        if (x.previous.stream().allMatch(Task::finished)) return 0;
        if (x.params.overlap() <= 0) return Double.MAX_VALUE;
        double remaining = 0;
        for (Task p : x.previous) {
            if (p.finished()) continue;
            if (p.rate <= 0) return Double.MAX_VALUE;
            remaining = Math.max(remaining, (p.work - p.done) / p.rate);
        }
        // Örtüşen kısım tam önceki aşama biterken tamamlanacak şekilde, olabildiğince geç başlanır
        double crew = PlanEngine.teamPower(free(x, date).limit(plan.maxCrew()).map(w -> power(w, x.stage.teamId(), date)).toList(), x.params.decay());
        return crew <= 0 ? Double.MAX_VALUE : Math.max(0, remaining - x.work * x.params.overlap() / crew);
    }

    private void updateRate(Task x, LocalDate date) {
        x.rate = x.crew.isEmpty() || x.done >= x.limit() - EPS ? 0
                : PlanEngine.teamPower(x.crew.stream().map(w -> power(w, x.stage.teamId(), date)).filter(p -> p > 0).toList(), x.params.decay());
    }

    private final Map<String, Double> leaveCache = new HashMap<>();

    private double power(Worker w, Long teamId, LocalDate d) {
        Person p = w.person;
        double skill = teamId == null ? 0 : p.power(teamId);
        double share = skill <= 0 ? 0 : p.shareOn(d);
        return share <= 0 ? 0 : skill * share * p.periodOn(d).factor() * (1 - leaveCache.computeIfAbsent(p.key() + "|" + d.getYear(),
                k -> calendar.unplannedLeave(p.leaves(), p.annualLeaveDays(), d.getYear())));
    }

    private String whyStuck(List<Task> left) {
        for (Task t : left) {
            if (t.stage.teamId() == null) return "%s aşamasını hangi ekibin yapacağı seçilmemiş".formatted(t.stage.name());
            boolean someone = workers.stream().anyMatch(w -> w.person.power(t.stage.teamId()) > 0
                    && (t.item.people().isEmpty() || t.item.people().contains(w.person.key())));
            if (!someone) return "%s için uygun kişi yok".formatted(t.stage.name());
        }
        return "Beklediği iş bitmiyor veya işler birbirini bekliyor";
    }

    private List<PersonLoad> loads(LocalDate start, LocalDate finish) {
        List<PersonLoad> out = new ArrayList<>();
        List<String> idle = new ArrayList<>(), noLeave = new ArrayList<>();
        for (Worker w : workers) {
            Workload l = Workload.of(calendar, plan.calendar().weeklyLimitHours(), start, finish, w.busy, w.person::shareOn);
            if (l.absent()) continue;
            out.add(new PersonLoad(w.person.key(), Math.round(l.busy() * 100) / 100.0, Math.round(l.overtime() * 10) / 10.0, w.taskCount));
            if (l.busy() < 0.4) idle.add("%s %%%d".formatted(w.person.name(), Math.round(l.busy() * 100)));
            if (w.person.annualLeaveDays() == 0 && w.person.leaves().isEmpty()) noLeave.add(w.person.name());
            l.overtimeByYear().forEach((y, h) -> {
                if (h > plan.calendar().yearlyOvertimeLimit())
                    findings.add(new Finding(Level.ERROR, null, "%s için %d yılında %d saat fazla mesai çıkıyor, yıllık sınır %d saat."
                            .formatted(w.person.name(), y, Math.round(h), Math.round(plan.calendar().yearlyOvertimeLimit()))));
            });
        }
        if (!idle.isEmpty()) findings.add(new Finding(Level.WARN, null, "Doluluğu %%40'ın altında kalanlar: %s".formatted(String.join(", ", idle))));
        if (!noLeave.isEmpty()) findings.add(new Finding(Level.WARN, null, "Yıllık izni girilmemiş kişiler var: %s".formatted(String.join(", ", noLeave))));
        if (!plan.calendar().officialHolidays())
            findings.add(new Finding(Level.WARN, null, "Resmî tatiller hesaba katılmıyor, bitiş tarihi olduğundan erken görünür."));
        else if (finish.getYear() > Holidays.VERIFIED_UNTIL)
            findings.add(new Finding(Level.INFO, null, "%d sonrasındaki dini bayramlar hesaplanan tarihlerdir, bir gün oynayabilir.".formatted(Holidays.VERIFIED_UNTIL)));
        return out;
    }

    private final Map<YearMonth, Double> progress = new TreeMap<>();
    private final Map<YearMonth, Map<String, Double>> presence = new TreeMap<>();

    private List<Month> months(LocalDate start, LocalDate finish) {
        List<Month> out = new ArrayList<>();
        double total = tasks.stream().mapToDouble(t -> t.planned).sum(), done = 0;
        for (YearMonth m = YearMonth.from(start); !m.isAfter(YearMonth.from(finish)); m = m.plusMonths(1)) {
            LocalDate from = m.atDay(1).isBefore(start) ? start : m.atDay(1), to = m.atEndOfMonth().isAfter(finish) ? finish : m.atEndOfMonth();
            long days = from.datesUntil(to.plusDays(1)).filter(d -> calendar.hours(d) > 0).count();
            done += progress.getOrDefault(m, 0.0);
            Map<String, Double> people = new LinkedHashMap<>();
            for (Stage s : plan.stages())
                people.put(s.key(), days == 0 ? 0 : Math.round(presence.getOrDefault(m, Map.of()).getOrDefault(s.key(), 0.0) / days * 10) / 10.0);
            out.add(new Month(m.toString(), people, Math.round(Math.min(1, done / total) * 1000) / 1000.0));
        }
        return out;
    }

    private static LocalDate day(double t) {
        return LocalDate.ofEpochDay((long) Math.floor(t + EPS * 10));
    }

    private static LocalDate lastDay(double t) {
        return LocalDate.ofEpochDay((long) Math.ceil(t - EPS * 10) - 1);
    }
}
