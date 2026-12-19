package com.derli;

import static org.assertj.core.api.Assertions.assertThat;

import com.derli.billing.InvoiceTotals;
import com.derli.common.TaxNumber;
import com.derli.contract.MeterUsage;
import com.derli.service.FailureStats;
import com.derli.stock.AverageCost;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

class CalculationTests {
    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    @Test
    void ortalamaMaliyetAgirlikliHesaplanir() {
        assertThat(AverageCost.afterReceipt(d("10"), d("100"), d("5"), d("130"))).isEqualByComparingTo("110");
        assertThat(AverageCost.afterReceipt(d("0"), d("999"), d("5"), d("130"))).isEqualByComparingTo("130");
    }

    @Test
    void kdvOranBazindaBirKezYuvarlanir() {
        // Satır satır yuvarlansa 3 x 0,07 = 0,21 olurdu; doğrusu 1,02 x %20 = 0,20
        var lines = Collections.nCopies(3, new InvoiceTotals.Line(d("0.34"), 20));
        assertThat(InvoiceTotals.of(lines, 0).vat()).isEqualByComparingTo("0.20");
    }

    @Test
    void farkliOranlarVeTevkifat() {
        var t = InvoiceTotals.of(List.of(new InvoiceTotals.Line(d("1000"), 20), new InvoiceTotals.Line(d("100"), 10)), 7);
        assertThat(t.net()).isEqualByComparingTo("1100");
        assertThat(t.vat()).isEqualByComparingTo("210");
        assertThat(t.withheld()).isEqualByComparingTo("147");
        assertThat(t.payable()).isEqualByComparingTo("1163");
    }

    @Test
    void sayacYalnizcaDahilAdediAsaniFaturalar() {
        assertThat(MeterUsage.of(1000, 4500, 3000)).isEqualTo(new MeterUsage(3500, 500));
        assertThat(MeterUsage.of(1000, 2000, 3000)).isEqualTo(new MeterUsage(1000, 0));
    }

    @Test
    void vergiVeKimlikNoKontrolBasamagi() {
        assertThat(TaxNumber.isValid("4540536920")).isTrue();
        assertThat(TaxNumber.isValid("4540536921")).isFalse();
        assertThat(TaxNumber.isValid("17291716060")).isTrue();
        assertThat(TaxNumber.isValid("17291716050")).isFalse();
        assertThat(TaxNumber.isValid("07291716092")).isFalse();
        assertThat(TaxNumber.isValid("12a")).isFalse();
    }

    @Test
    void arizaSikligi() {
        var s = FailureStats.of(List.of(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 1, 1), LocalDate.of(2026, 2, 1)));
        assertThat(s.failures()).isEqualTo(3);
        assertThat(s.avgDays()).isEqualTo(30); // 59 gün / 2 aralık, yuvarlanmış
        assertThat(s.expectedNext()).isEqualTo(LocalDate.of(2026, 3, 31));
        assertThat(FailureStats.of(List.of()).avgDays()).isNull();
    }

    @Test
    void projePlanaGoreNeKadarGeride() {
        LocalDate t = LocalDate.of(2026, 1, 11);
        var a = new com.derli.work.ProjectProgress.Task(10, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 10), 50);
        var b = new com.derli.work.ProjectProgress.Task(10, LocalDate.of(2026, 1, 11), LocalDate.of(2026, 1, 20), 0);
        var p = com.derli.work.ProjectProgress.of(List.of(a, b), t);
        assertThat(p.actual()).isEqualTo(0.25);
        assertThat(p.planned()).isEqualTo(0.55);
        assertThat(p.slipDays()).isEqualTo(6); // %25'e planda 5 Ocak'ta ulaşılacaktı
        var ahead = com.derli.work.ProjectProgress.of(List.of(new com.derli.work.ProjectProgress.Task(10, t, t.plusDays(9), 50)), t);
        assertThat(ahead.slipDays()).isEqualTo(-4);
        assertThat(com.derli.work.ProjectProgress.of(List.of(b), t.minusDays(5)).slipDays()).as("başlamamış proje önde sayılmaz").isNull();
        assertThat(com.derli.work.ProjectProgress.of(List.of(new com.derli.work.ProjectProgress.Task(1, null, null, 40)), t).planned()).isNull();
    }
}
