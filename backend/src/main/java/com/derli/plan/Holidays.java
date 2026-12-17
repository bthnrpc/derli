package com.derli.plan;

import com.derli.plan.PlanData.DayOff;
import java.time.LocalDate;
import java.time.Month;
import java.time.chrono.HijrahDate;
import java.time.temporal.ChronoField;
import java.util.ArrayList;
import java.util.List;

/**
 * Türkiye resmî tatilleri. Dini bayramlar hicri takvimden hesaplanır; 2026 ve 2027 Diyanet takvimiyle doğrulandı.
 * Sonraki yıllar bir gün oynayabilir, kullanıcıya "tahmini" diye gösterilir.
 */
public final class Holidays {
    public static final int VERIFIED_UNTIL = 2027;

    private Holidays() {}

    public static List<DayOff> of(int year) {
        List<DayOff> out = new ArrayList<>();
        out.add(new DayOff(LocalDate.of(year, 1, 1), "Yılbaşı", 1));
        out.add(new DayOff(LocalDate.of(year, 4, 23), "Ulusal Egemenlik ve Çocuk Bayramı", 1));
        out.add(new DayOff(LocalDate.of(year, 5, 1), "Emek ve Dayanışma Günü", 1));
        out.add(new DayOff(LocalDate.of(year, 5, 19), "Gençlik ve Spor Bayramı", 1));
        out.add(new DayOff(LocalDate.of(year, 7, 15), "Demokrasi ve Millî Birlik Günü", 1));
        out.add(new DayOff(LocalDate.of(year, 8, 30), "Zafer Bayramı", 1));
        out.add(new DayOff(LocalDate.of(year, 10, 28), "Cumhuriyet Bayramı arifesi", 0.5));
        out.add(new DayOff(LocalDate.of(year, 10, 29), "Cumhuriyet Bayramı", 1));
        for (LocalDate d = LocalDate.of(year, Month.JANUARY, 1).minusDays(5); d.getYear() <= year; d = d.plusDays(1)) {
            HijrahDate h = HijrahDate.from(d);
            int month = h.get(ChronoField.MONTH_OF_YEAR);
            int day = h.get(ChronoField.DAY_OF_MONTH);
            if (month == 10 && day == 1) feast(out, d, "Ramazan Bayramı", 3, year);
            if (month == 12 && day == 10) feast(out, d, "Kurban Bayramı", 4, year);
        }
        return out;
    }

    private static void feast(List<DayOff> out, LocalDate first, String name, int days, int year) {
        if (first.minusDays(1).getYear() == year) out.add(new DayOff(first.minusDays(1), name + " arifesi", 0.5));
        for (int i = 0; i < days; i++)
            if (first.plusDays(i).getYear() == year) out.add(new DayOff(first.plusDays(i), name, 1));
    }
}
