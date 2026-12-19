package com.derli.staff;

import static org.assertj.core.api.Assertions.assertThat;

import com.derli.staff.TimesheetCalculator.Day;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class TimesheetCalculatorTests {
    private static final LocalDate FIRST = LocalDate.of(2026, 6, 1), LAST = LocalDate.of(2026, 6, 30); // 1 Haziran 2026 pazartesi

    private static TimesheetCalculator.Totals run(double contract, Function<LocalDate, Day> f) {
        return TimesheetCalculator.month(FIRST.datesUntil(LAST.plusDays(1)).map(f).toList(), FIRST, LAST, contract, 45, LAST.plusDays(5));
    }

    private static double normal(LocalDate d) {
        return d.getDayOfWeek().getValue() <= 5 ? 8 : 0;
    }

    private static Day day(LocalDate d, double worked) {
        return new Day(d, normal(d), worked, 0, null, 0, false);
    }

    @Test
    void haftalikSinirinUstuFazlaMesaidir() {
        // İlk hafta 5 x 10 = 50 saat: 40-45 arası 5 saat fazla süreli, 45 üstü 5 saat fazla mesai
        var t = run(40, d -> day(d, d.getDayOfMonth() <= 5 ? 10 : normal(d)));
        assertThat(t.extra()).isEqualTo(5);
        assertThat(t.overtime()).isEqualTo(5);
        assertThat(t.worked()).isEqualTo(22 * 8 + 10);
        assertThat(t.normal() + t.extra() + t.overtime()).isEqualTo(t.worked());
        assertThat(t.missing()).isZero();
    }

    @Test
    void sozlesme45SaatseAraDilimYoktur() {
        var t = run(45, d -> day(d, d.getDayOfMonth() <= 5 ? 10 : normal(d)));
        assertThat(t.extra()).isZero();
        assertThat(t.overtime()).isEqualTo(5);
    }

    @Test
    void pazarVeResmiTatilAyriKabaYazilir() {
        var t = run(40, d -> d.getDayOfMonth() == 7 ? day(d, 6) : d.getDayOfMonth() == 10 ? new Day(d, 0, 8, 1, null, 0, false) : day(d, normal(d)));
        assertThat(t.restDay()).isEqualTo(6);
        assertThat(t.holiday()).isEqualTo(8);
        assertThat(t.overtime()).isZero(); // aynı saat iki kez sayılmaz
        assertThat(t.normal() + t.restDay() + t.holiday()).isEqualTo(t.worked());
    }

    @Test
    void arifedeOncelikNormalSaattedir() {
        var t = run(40, d -> d.getDayOfMonth() == 3 ? new Day(d, 4, 7, 0.5, null, 0, false) : day(d, normal(d)));
        assertThat(t.holiday()).isEqualTo(3);
    }

    @Test
    void izinVeDevamsizlik() {
        var t = run(40, d -> switch (d.getDayOfMonth()) {
            case 2 -> new Day(d, 8, 0, 0, "Yıllık izin", 1, false);
            case 3 -> new Day(d, 8, 4, 0, "Mazeret izni", 0.5, false);
            case 4 -> day(d, 0);
            case 5 -> day(d, 6);
            default -> day(d, normal(d));
        });
        assertThat(t.absentDays()).isEqualTo(1);
        assertThat(t.missing()).isEqualTo(10);
        assertThat(t.expected()).isEqualTo(22 * 8 - 12);
    }

    @Test
    void bolunenHaftaPazarininAyinaYazilir() {
        // 29-30 Haziran haftası 5 Temmuz pazar biter; fazla mesaisi temmuza aittir
        var june = run(40, d -> day(d, d.getDayOfMonth() >= 29 ? 12 : normal(d)));
        assertThat(june.overtime() + june.extra()).isZero();
        LocalDate monday = LocalDate.of(2026, 6, 29), last = LocalDate.of(2026, 7, 31);
        var july = TimesheetCalculator.month(monday.datesUntil(last.plusDays(1)).map(d -> day(d, d.isBefore(LocalDate.of(2026, 7, 4)) ? 12 : normal(d))).toList(), LocalDate.of(2026, 7, 1), last, 40, 45, last.plusDays(1));
        assertThat(july.overtime()).isEqualTo(15);
        assertThat(july.extra()).isEqualTo(5);
        assertThat(monday.getDayOfWeek()).isEqualTo(DayOfWeek.MONDAY);
    }
}
