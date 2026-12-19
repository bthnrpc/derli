package com.derli.staff;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

/**
 * Puantaj hesabı. Saatler dört kaba ayrılır ve aynı saat iki kaba birden girmez:
 * <ul>
 *   <li>holiday: resmî tatilde çalışılan saat</li>
 *   <li>restDay: haftanın dinlenme gününde (pazar) çalışılan saat</li>
 *   <li>extra: haftalık sözleşme süresi ile yasal sınır (45) arası, "fazla sürelerle çalışma"</li>
 *   <li>overtime: haftalık yasal sınırı aşan saat, "fazla çalışma"</li>
 * </ul>
 * Haftalık hesap pazartesi-pazar yapılır; ay ortasında bölünen hafta, pazar gününün bulunduğu aya yazılır.
 */
public final class TimesheetCalculator {
    private TimesheetCalculator() {}

    /** expected: o günün normal çalışma saati. holidayPart: günün resmî tatil olan kısmı (0-1). leave: izin türü adı ya da boş. */
    public record Day(LocalDate date, double expected, double worked, double holidayPart, String leave, double leavePart, boolean open) {}
    public record Totals(double expected, double worked, double normal, double extra, double overtime, double restDay, double holiday, double missing, int absentDays) {}

    /** days: ayın ilk haftasının pazartesisinden başlayıp ay sonuna kadar gitmeli. */
    public static Totals month(List<Day> days, LocalDate first, LocalDate last, double contractWeekly, double legalWeekly, LocalDate today) {
        double expected = 0, worked = 0, normal = 0, rest = 0, holiday = 0, missing = 0, extra = 0, overtime = 0;
        int absent = 0;
        Map<LocalDate, Double> weeks = new TreeMap<>();
        for (Day d : days) {
            boolean inMonth = !d.date().isBefore(first) && !d.date().isAfter(last);
            boolean sunday = d.date().getDayOfWeek() == DayOfWeek.SUNDAY && d.expected() <= 0;
            // Yarım günlük arifede önce normal kısım dolar, kalanı tatil çalışmasıdır
            double onHoliday = d.holidayPart() <= 0 ? 0 : d.holidayPart() >= 1 ? d.worked() : Math.max(0, d.worked() - d.expected());
            double regular = sunday && onHoliday == 0 ? 0 : d.worked() - onHoliday;
            weeks.merge(d.date().with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY)), regular, Double::sum);
            if (!inMonth) continue;
            worked += d.worked();
            holiday += onHoliday;
            if (sunday && onHoliday == 0) rest += d.worked();
            normal += regular;
            double due = d.expected() * (1 - d.leavePart());
            expected += due;
            if (d.date().isBefore(today) && due > 0 && !d.open()) {
                missing += Math.max(0, due - d.worked());
                if (d.worked() == 0) absent++;
            }
        }
        double contract = Math.min(contractWeekly, legalWeekly);
        for (var w : weeks.entrySet()) {
            if (w.getKey().isBefore(first) || w.getKey().isAfter(last)) continue;
            overtime += Math.max(0, w.getValue() - legalWeekly);
            extra += Math.max(0, Math.min(w.getValue(), legalWeekly) - contract);
        }
        normal = Math.max(0, normal - extra - overtime);
        return new Totals(r(expected), r(worked), r(normal), r(extra), r(overtime), r(rest), r(holiday), r(missing), absent);
    }

    private static double r(double v) {
        return Math.round(v * 100) / 100.0;
    }
}
