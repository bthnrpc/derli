package com.derli.plan;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.*;

/** Şirket takvimi: günün normal saati, tatil payı, izin günü sayısı ve n'inci iş günü. */
public final class WorkDays {
    private final PlanData.CalendarSpec spec;
    private final Map<LocalDate, Double> off = new HashMap<>();
    private final Set<Integer> years = new HashSet<>();

    public WorkDays(PlanData.CalendarSpec spec) {
        this.spec = spec;
        spec.extraDaysOff().forEach(d -> off.merge(d.date(), d.part(), Math::max));
    }

    public double holidayPart(LocalDate d) {
        if (spec.officialHolidays() && years.add(d.getYear()))
            Holidays.of(d.getYear()).forEach(h -> { if (!spec.workedHolidays().contains(h.date())) off.merge(h.date(), h.part(), Math::max); });
        return off.getOrDefault(d, 0.0);
    }

    public double hours(LocalDate d) {
        return hours(d, null);
    }

    public double hours(LocalDate d, List<Double> own) {
        return (own != null ? own : spec.week()).get(d.getDayOfWeek().getValue() - 1) * (1 - holidayPart(d));
    }

    /** İş Kanunu'na göre hafta tatili ve resmî tatil izinden sayılmaz; cumartesi çalışılmasa da sayılır. */
    public double leaveDays(LocalDate from, LocalDate to) {
        return from.datesUntil(to.plusDays(1)).filter(d -> d.getDayOfWeek() != DayOfWeek.SUNDAY && holidayPart(d) < 1).count();
    }

    /** from dahil n'inci iş günü; 0 ilk iş günüdür. */
    public LocalDate nth(LocalDate from, int n) {
        LocalDate d = from;
        for (int left = n, guard = 0; guard < 20_000; d = d.plusDays(1), guard++)
            if (hours(d) > 0 && left-- == 0) return d;
        return from.plusDays(n); // hiç çalışma günü tanımlı değilse
    }

    /** from'dan to'ya kadar geçen iş günü; nth'in tersidir. */
    public int between(LocalDate from, LocalDate to) {
        return to.isBefore(from) ? 0 : (int) from.datesUntil(to).filter(d -> hours(d) > 0).count();
    }
}
