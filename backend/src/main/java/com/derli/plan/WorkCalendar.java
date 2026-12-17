package com.derli.plan;

import com.derli.plan.PlanData.CalendarSpec;
import com.derli.plan.PlanData.DayOff;
import com.derli.plan.PlanData.Overtime;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Bir günde kaç saat çalışıldığını söyler: hafta düzeni + tatiller + fazla mesai dönemleri. */
class WorkCalendar {
    private final CalendarSpec spec;
    private final Set<LocalDate> worked;
    private final Map<LocalDate, Double> off = new HashMap<>();
    private final Set<Integer> loadedYears = new HashSet<>();
    private final Map<LocalDate, Double> hours = new HashMap<>();
    private final Map<Integer, Integer> workDaysByYear = new HashMap<>();

    WorkCalendar(CalendarSpec spec) {
        this.spec = spec;
        this.worked = new HashSet<>(spec.workedHolidays());
        for (DayOff d : spec.extraDaysOff()) off.merge(d.date(), d.part(), Math::max);
    }

    double hours(LocalDate d) {
        return hours.computeIfAbsent(d, this::compute);
    }

    /** Günün adam-gün karşılığı; 8 saatlik düzende 8 saat = 1. */
    double factor(LocalDate d) {
        return hours(d) / spec.hoursPerManDay();
    }

    int workDaysIn(int year) {
        Integer known = workDaysByYear.get(year);
        if (known != null) return known;
        int n = 0;
        for (LocalDate d = LocalDate.of(year, 1, 1); d.getYear() == year; d = d.plusDays(1)) if (hours(d) > 0) n++;
        workDaysByYear.put(year, n);
        return n;
    }

    /** Tarihi belli olmayan izin günlerinin yıla yayılan payı (0-0,9). */
    double unplannedLeave(List<PlanData.Range> leaves, int annualDays, int year) {
        long planned = leaves.stream().filter(r -> !r.from().isAfter(r.to())).flatMap(r -> r.from().datesUntil(r.to().plusDays(1))).distinct()
                .filter(d -> d.getYear() == year && hours(d) > 0).count();
        int workDays = workDaysIn(year);
        return workDays == 0 ? 0 : Math.min(0.9, Math.max(0, annualDays - planned) / (double) workDays);
    }

    private double compute(LocalDate d) {
        if (spec.officialHolidays() && loadedYears.add(d.getYear()))
            for (DayOff h : Holidays.of(d.getYear()))
                if (!worked.contains(h.date())) off.merge(h.date(), h.part(), Math::max);
        double h = spec.week().get(d.getDayOfWeek().getValue() - 1);
        for (Overtime o : spec.overtime())
            if (!d.isBefore(o.from()) && !d.isAfter(o.to()))
                h += d.getDayOfWeek() == DayOfWeek.SATURDAY ? o.saturday() : d.getDayOfWeek() == DayOfWeek.SUNDAY ? o.sunday() : o.weekdayExtra();
        return Math.min(24, h) * (1 - off.getOrDefault(d, 0.0));
    }
}
