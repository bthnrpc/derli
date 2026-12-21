package com.derli.settings;

import com.derli.common.ApiException;
import com.derli.common.TaxNumber;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;

/** Uygulama genelindeki ayarlar. Okumak ofise, değiştirmek yöneticiye açıktır (SecurityConfig). */
@RestController
@RequestMapping("/api/settings")
@RequiredArgsConstructor
public class SettingsController {
    private final JdbcClient jdbc;

    public record Settings(@NotNull @Size(max = 200) String companyName,
                           @NotNull @PositiveOrZero @Digits(integer = 13, fraction = 2) BigDecimal hourlyRate, @Min(0) @Max(100) int laborVatRate,
                           @NotNull @PositiveOrZero @Digits(integer = 12, fraction = 3) BigDecimal lowStockDefault,
                           @Min(0) @Max(365) int maintenanceNoticeDays, @Min(0) @Max(365) int chequeNoticeDays, @Min(0) @Max(365) int paymentDays,
                           @NotNull @Size(max = 11) String taxNo, @NotNull @Size(max = 80) String taxOffice, @NotNull @Size(max = 500) String address,
                           @NotNull @Size(max = 60) String district, @NotNull @Size(max = 60) String city, @NotNull @Size(max = 40) String phone, @NotNull @Size(max = 120) String email,
                           @NotNull @Pattern(regexp = "[A-Z0-9]{3}", message = "3 büyük harf veya rakam olmalı") String einvoicePrefix, @NotNull @Size(max = 40) String serviceAccountingCode,
                           @Min(0) @Max(365) int documentNoticeDays, @Min(0) @Max(365) int uncollectedDays, @NotNull @Size(max = 2000) String workshopTerms,
                           @Pattern(regexp = "\\s*\\d{1,3}(\\s*,\\s*\\d{1,3})*\\s*", message = "Oranları virgülle ayırarak yazın, örn. 0, 1, 10, 20") String vatRates,
                           @Pattern(regexp = "\\s*\\d{1,3}(\\s*,\\s*\\d{1,3})*\\s*", message = "Ayları virgülle ayırarak yazın, örn. 3, 12, 36") String agingMonths) {}

    @GetMapping
    public Settings get() {
        return jdbc.sql("""
                select company_name, hourly_rate, labor_vat_rate, low_stock_default, maintenance_notice_days, cheque_notice_days, payment_days, tax_no, tax_office,
                  address, district, city, phone, email, einvoice_prefix, service_accounting_code,
                  document_notice_days, uncollected_days, workshop_terms, vat_rates, aging_months
                from app_settings where id = 1
                """).query(Settings.class).single();
    }

    @PutMapping
    Settings update(@Valid @RequestBody Settings s) {
        if (!s.taxNo().isBlank() && !TaxNumber.isValid(s.taxNo())) throw ApiException.rule("Vergi/TC kimlik numarası hatalı");
        jdbc.sql("""
                update app_settings set company_name = :n, hourly_rate = :h, labor_vat_rate = :v, low_stock_default = :l,
                  maintenance_notice_days = :m, cheque_notice_days = :c, payment_days = :p, tax_no = :tn, tax_office = :tof, address = :ad, district = :di, city = :ci,
                  phone = :ph, email = :em, einvoice_prefix = :ep, service_accounting_code = :sc,
                  document_notice_days = :dn, uncollected_days = :ud, workshop_terms = :wt, vat_rates = coalesce(:vr, vat_rates), aging_months = coalesce(:am, aging_months) where id = 1
                """).param("n", s.companyName().trim()).param("h", s.hourlyRate()).param("v", s.laborVatRate()).param("l", s.lowStockDefault())
                .param("m", s.maintenanceNoticeDays()).param("c", s.chequeNoticeDays()).param("p", s.paymentDays())
                .param("tn", s.taxNo()).param("tof", s.taxOffice()).param("ad", s.address()).param("di", s.district()).param("ci", s.city()).param("ph", s.phone()).param("em", s.email())
                .param("ep", s.einvoicePrefix()).param("sc", s.serviceAccountingCode().trim())
                .param("dn", s.documentNoticeDays()).param("ud", s.uncollectedDays()).param("wt", s.workshopTerms()).param("vr", vatRates(s.vatRates()), java.sql.Types.VARCHAR)
                .param("am", agingMonths(s.agingMonths()), java.sql.Types.VARCHAR).update();
        return get();
    }

    /** "20, 10,1" gibi yazılanı sıralı ve tekrarsız "1,10,20" yapar; 100'den büyük oran kabul edilmez. */
    private static String vatRates(String raw) {
        if (raw == null || raw.isBlank()) return null;
        var rates = java.util.Arrays.stream(raw.split(",")).map(x -> Integer.parseInt(x.trim())).distinct().sorted().toList();
        if (rates.stream().anyMatch(r -> r > 100)) throw ApiException.rule("KDV oranı 100'den büyük olamaz");
        return rates.stream().map(String::valueOf).collect(java.util.stream.Collectors.joining(","));
    }

    /** "36, 3,12" gibi yazılanı sıralı ve tekrarsız "3,12,36" yapar. En az bir, en çok altı sınır; 0 ay ve 240 aydan uzunu kabul edilmez. */
    private static String agingMonths(String raw) {
        if (raw == null || raw.isBlank()) return null;
        var months = java.util.Arrays.stream(raw.split(",")).map(x -> Integer.parseInt(x.trim())).distinct().sorted().toList();
        if (months.size() > 6) throw ApiException.rule("En çok altı sınır yazılabilir");
        if (months.get(0) < 1 || months.get(months.size() - 1) > 240) throw ApiException.rule("Sınırlar 1 ile 240 ay arasında olmalı");
        return months.stream().map(String::valueOf).collect(java.util.stream.Collectors.joining(","));
    }

    // ---- KDV tevkifat kodları

    public record WithholdingCode(String code, String name, int tenths, boolean active, boolean used) {}
    public record WithholdingInput(@NotBlank @Pattern(regexp = "\\d{3}", message = "Kod 3 rakam olmalı") String code, @NotBlank @Size(max = 200) String name, @Min(1) @Max(10) int tenths, boolean active) {}

    @GetMapping("/withholding-codes")
    public java.util.List<WithholdingCode> withholdingCodes() {
        return jdbc.sql("""
                select w.code, w.name, w.tenths, w.active,
                       exists (select 1 from customer c where c.withholding_code = w.code) or exists (select 1 from invoice i where i.withholding_code = w.code) as used
                from withholding_code w order by w.code
                """).query(WithholdingCode.class).list();
    }

    @PostMapping("/withholding-codes")
    void addWithholding(@Valid @RequestBody WithholdingInput in) {
        if (jdbc.sql("select count(*) from withholding_code where code = :c").param("c", in.code()).query(Long.class).single() > 0) throw ApiException.rule("Bu kod zaten tanımlı");
        jdbc.sql("insert into withholding_code (code, name, tenths, active) values (:c, :n, :t, :a)").param("c", in.code()).param("n", in.name().trim()).param("t", in.tenths()).param("a", in.active()).update();
    }

    /** Oran değişikliği kesilmiş faturaları etkilemez; fatura kendi oranını saklar. */
    @PutMapping("/withholding-codes/{code}")
    void updateWithholding(@PathVariable String code, @Valid @RequestBody WithholdingInput in) {
        if (jdbc.sql("update withholding_code set name = :n, tenths = :t, active = :a where code = :c").param("c", code).param("n", in.name().trim()).param("t", in.tenths()).param("a", in.active()).update() == 0)
            throw ApiException.notFound("Tevkifat kodu");
    }

    @DeleteMapping("/withholding-codes/{code}")
    void deleteWithholding(@PathVariable String code) {
        if (withholdingCodes().stream().anyMatch(w -> w.code().equals(code) && w.used())) throw ApiException.rule("Bu kod müşteri ya da faturada kullanılıyor, silmek yerine pasife alın");
        jdbc.sql("delete from withholding_code where code = :c").param("c", code).update();
    }
}
