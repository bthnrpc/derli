package com.derli.plan;

import java.time.LocalDate;
import java.time.temporal.IsoFields;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.ToDoubleFunction;

/** Bir kişinin doluluğu ve yıllara göre fazla mesaisi. share: o gün zamanının bu plana ayrılan oranı, yoksa 0. */
record Workload(double busy, Map<Integer, Double> overtimeByYear) {
    static Workload of(WorkCalendar calendar, double weeklyLimit, LocalDate start, LocalDate finish, Set<LocalDate> busyDays,
                       ToDoubleFunction<LocalDate> share) {
        int available = 0, busy = 0;
        Map<String, Double> weekly = new HashMap<>();
        Map<String, Integer> yearOfWeek = new HashMap<>();
        for (LocalDate d = start; !d.isAfter(finish); d = d.plusDays(1)) {
            double s = share.applyAsDouble(d);
            if (calendar.hours(d) <= 0 || s <= 0) continue;
            available++;
            if (!busyDays.contains(d)) continue;
            busy++;
            String week = d.get(IsoFields.WEEK_BASED_YEAR) + "-" + d.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR);
            weekly.merge(week, calendar.hours(d) * s, Double::sum);
            yearOfWeek.put(week, d.getYear());
        }
        Map<Integer, Double> yearly = new TreeMap<>();
        weekly.forEach((w, h) -> yearly.merge(yearOfWeek.get(w), Math.max(0, h - weeklyLimit), Double::sum));
        return new Workload(available == 0 ? -1 : busy / (double) available, yearly);
    }

    /** Kişi plan süresince hiç ekipte değil. */
    boolean absent() {
        return busy < 0;
    }

    double overtime() {
        return overtimeByYear.values().stream().mapToDouble(x -> x).sum();
    }
}
