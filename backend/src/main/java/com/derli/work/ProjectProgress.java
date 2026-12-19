package com.derli.work;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * Planlanan ve gerçekleşen ilerleme, adam-güne göre ağırlıklı. slipDays artıysa proje plana göre o kadar gün geride:
 * bugünkü ilerlemeye planda kaç gün önce ulaşılmış olması gerektiği. Plan tarihi yoksa planned ve slipDays boştur.
 */
public record ProjectProgress(double actual, Double planned, Long slipDays) {
    public record Task(double effort, LocalDate plannedStart, LocalDate plannedFinish, int progress) {}

    public static ProjectProgress of(List<Task> tasks, LocalDate today) {
        double total = tasks.stream().mapToDouble(Task::effort).sum();
        if (total <= 0) return new ProjectProgress(0, null, null);
        double actual = tasks.stream().mapToDouble(t -> t.effort() * t.progress() / 100).sum() / total;
        List<Task> dated = tasks.stream().filter(t -> t.plannedStart() != null && t.plannedFinish() != null).toList();
        double datedTotal = dated.stream().mapToDouble(Task::effort).sum();
        if (datedTotal <= 0) return new ProjectProgress(round(actual), null, null);

        double done = dated.stream().mapToDouble(t -> t.effort() * t.progress() / 100).sum() / datedTotal;
        double now = planned(dated, datedTotal, today);
        LocalDate first = dated.stream().map(Task::plannedStart).min(LocalDate::compareTo).orElseThrow();
        LocalDate last = dated.stream().map(Task::plannedFinish).max(LocalDate::compareTo).orElseThrow();
        if (done == 0 && today.isBefore(first)) return new ProjectProgress(0, 0.0, null); // henüz başlamadı
        long slip = 0;
        if (done < 0.9999) {
            LocalDate d = first.minusDays(1);
            while (d.isBefore(last) && planned(dated, datedTotal, d) < done - 1e-9) d = d.plusDays(1);
            slip = Math.max(0, ChronoUnit.DAYS.between(d, today));
            if (now <= done + 1e-9 && !today.isAfter(last)) slip = -Math.max(0, ChronoUnit.DAYS.between(today, d));
        }
        return new ProjectProgress(round(actual), round(now), slip);
    }

    private static double planned(List<Task> tasks, double total, LocalDate day) {
        double sum = 0;
        for (Task t : tasks) {
            double length = ChronoUnit.DAYS.between(t.plannedStart(), t.plannedFinish()) + 1;
            double passed = ChronoUnit.DAYS.between(t.plannedStart(), day) + 1;
            sum += t.effort() * Math.clamp(passed / length, 0, 1);
        }
        return sum / total;
    }

    private static double round(double v) {
        return Math.round(v * 1000) / 1000.0;
    }
}
