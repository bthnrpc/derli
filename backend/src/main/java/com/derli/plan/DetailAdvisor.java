package com.derli.plan;

import com.derli.plan.DetailData.*;
import com.derli.plan.DetailResult.Suggestion;
import com.derli.plan.PlanData.CalendarSpec;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Detaylı planda seçenekleri gerçekten deneyip bitişe etkisine göre sıralar. */
public final class DetailAdvisor {
    private DetailAdvisor() {}

    public static List<Suggestion> suggest(DetailData d, Map<Long, String> teamNames) {
        LocalDate now = DetailEngine.calculate(d).finish();
        if (now == null) return List.of();
        List<Suggestion> out = new ArrayList<>();
        if (d.priority() == Priority.ORDER)
            test(out, now, "Sırayı program belirlesin: arkasında çok iş bekleyen önce yapılsın", d.with(Priority.LONGEST, d.maxCrew(), d.calendar(), d.people(), d.groups()));
        if (d.groups().stream().anyMatch(g -> !g.after().isEmpty()))
            test(out, now, "Fazlar birbirini beklemesin, iç içe yürüsün", d.with(d.priority(), d.maxCrew(), d.calendar(), d.people(),
                    d.groups().stream().map(g -> new Group(g.key(), g.name(), List.of())).toList()));
        test(out, now, "Boşta kalan kişi aynı işe yardım edebilsin (bir işte en fazla %d kişi)".formatted(d.maxCrew() + 1),
                d.with(d.priority(), d.maxCrew() + 1, d.calendar(), d.people(), d.groups()));
        if (d.calendar().week().get(5) == 0) {
            CalendarSpec c = d.calendar();
            List<Double> week = new ArrayList<>(c.week());
            week.set(5, week.getFirst());
            test(out, now, "Cumartesi de tam gün çalışılsın (fazla mesaiyi kontrol edin)", d.with(d.priority(), d.maxCrew(),
                    new CalendarSpec(c.hoursPerManDay(), week, c.officialHolidays(), c.extraDaysOff(), c.workedHolidays(), c.overtime(),
                            c.weeklyLimitHours(), c.yearlyOvertimeLimit()), d.people(), d.groups()));
        }
        d.stages().stream().map(Stage::teamId).filter(Objects::nonNull).distinct().forEach(team -> {
            List<Person> more = new ArrayList<>(d.people());
            String name = teamNames.getOrDefault(team, "ekip");
            more.add(new Person("ek-" + team + "-" + more.size(), null, "Yeni kişi (" + name + ")", List.of(new Skill(team, 1)),
                    List.of(new Period(null, null, 1, 1)), List.of(), 14));
            test(out, now, "%s ekibine 1 kişi daha".formatted(name), d.with(d.priority(), d.maxCrew(), d.calendar(), more, d.groups()));
        });
        out.sort(Comparator.comparingLong(Suggestion::gainDays).reversed());
        return out;
    }

    private static void test(List<Suggestion> out, LocalDate now, String text, DetailData changed) {
        LocalDate finish = DetailEngine.calculate(changed).finish();
        long gain = finish == null ? 0 : ChronoUnit.DAYS.between(finish, now);
        if (gain > 0) out.add(new Suggestion(text, finish, gain, changed));
    }
}
