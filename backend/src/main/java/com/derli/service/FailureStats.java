package com.derli.service;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

/** Cihazın arıza sıklığı. avgDays: ardışık arızalar arası ortalama gün; en az iki arıza gerekir. */
public record FailureStats(int failures, LocalDate lastFailure, Long avgDays, LocalDate expectedNext) {
    public static FailureStats of(List<LocalDate> failureDates) {
        if (failureDates.isEmpty()) return new FailureStats(0, null, null, null);
        List<LocalDate> sorted = failureDates.stream().sorted().toList();
        LocalDate last = sorted.getLast();
        if (sorted.size() < 2) return new FailureStats(1, last, null, null);
        long avg = Math.round(ChronoUnit.DAYS.between(sorted.getFirst(), last) / (double) (sorted.size() - 1));
        return new FailureStats(sorted.size(), last, avg, last.plusDays(avg));
    }
}
