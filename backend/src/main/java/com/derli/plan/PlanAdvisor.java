package com.derli.plan;

import com.derli.plan.PlanData.*;
import com.derli.plan.PlanResult.Suggestion;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Seçenekleri gerçekten deneyip bitiş tarihine etkisine göre sıralar. Planı değiştirmez, denenecek kopyayı döner. */
public final class PlanAdvisor {
    private PlanAdvisor() {}

    public static List<Suggestion> suggest(PlanData plan) {
        LocalDate now = PlanEngine.calculate(plan).finish();
        if (now == null) return List.of();
        List<Suggestion> out = new ArrayList<>();

        if (plan.flow() == Flow.TEAM)
            test(out, now, "Boşa çıkan kişi, ekibin geri kalanını beklemeden sonraki işe başlasın",
                    new PlanData(plan.start(), Flow.ROLE, plan.calendar(), plan.stages(), plan.teams(), plan.items()));
        if (plan.calendar().week().get(5) == 0) {
            List<Double> week = new ArrayList<>(plan.calendar().week());
            week.set(5, week.getFirst());
            CalendarSpec c = plan.calendar();
            test(out, now, "Cumartesi de tam gün çalışılsın (fazla mesaiyi kontrol edin)", new PlanData(plan.start(), plan.flow(),
                    new CalendarSpec(c.hoursPerManDay(), week, c.officialHolidays(), c.extraDaysOff(), c.workedHolidays(), c.overtime(),
                            c.weeklyLimitHours(), c.yearlyOvertimeLimit()), plan.stages(), plan.teams(), plan.items()));
        }
        for (Team team : plan.teams())
            for (Stage stage : plan.stages()) {
                boolean used = plan.items().stream().anyMatch(i -> team.key().equals(i.team()) && i.effort().getOrDefault(stage.key(), 0.0) > 0);
                if (!used) continue;
                List<Member> more = new ArrayList<>(team.members());
                more.add(new Member("ek-" + team.key() + "-" + stage.key() + "-" + more.size(), "Yeni " + stage.name(), stage.key(),
                        List.of(new Period(null, null, 1, 1)), List.of(), 14));
                test(out, now, "%s ekibine 1 kişi daha: %s".formatted(team.name(), stage.name()), withMembers(plan, team, more));
                List<Member> crew = team.members().stream().filter(m -> m.role().equals(stage.key())).toList();
                if (crew.size() > 1) {
                    Member last = crew.getLast();
                    PlanData less = withMembers(plan, team, team.members().stream().filter(m -> m != last).toList());
                    LocalDate f = PlanEngine.calculate(less).finish();
                    if (f != null && !f.isAfter(now))
                        out.add(new Suggestion("%s bu planda süreyi kısaltmıyor, başka işe verilebilir".formatted(last.name()), f, 0, less));
                }
            }
        out.sort(Comparator.comparingLong(Suggestion::gainDays).reversed());
        return out.stream().limit(8).toList();
    }

    private static void test(List<Suggestion> out, LocalDate now, String text, PlanData changed) {
        LocalDate finish = PlanEngine.calculate(changed).finish();
        long gain = finish == null ? 0 : ChronoUnit.DAYS.between(finish, now);
        if (gain > 0) out.add(new Suggestion(text, finish, gain, changed));
    }

    private static PlanData withMembers(PlanData p, Team team, List<Member> members) {
        return new PlanData(p.start(), p.flow(), p.calendar(), p.stages(),
                p.teams().stream().map(t -> t == team ? new Team(t.key(), t.name(), members) : t).toList(), p.items());
    }
}
