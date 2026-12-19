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
                           @Min(0) @Max(365) int documentNoticeDays, @Min(0) @Max(365) int uncollectedDays, @NotNull @Size(max = 2000) String workshopTerms) {}

    @GetMapping
    public Settings get() {
        return jdbc.sql("""
                select company_name, hourly_rate, labor_vat_rate, low_stock_default, maintenance_notice_days, cheque_notice_days, payment_days, tax_no, tax_office,
                  address, district, city, phone, email, einvoice_prefix, service_accounting_code,
                  document_notice_days, uncollected_days, workshop_terms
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
                  document_notice_days = :dn, uncollected_days = :ud, workshop_terms = :wt where id = 1
                """).param("n", s.companyName().trim()).param("h", s.hourlyRate()).param("v", s.laborVatRate()).param("l", s.lowStockDefault())
                .param("m", s.maintenanceNoticeDays()).param("c", s.chequeNoticeDays()).param("p", s.paymentDays())
                .param("tn", s.taxNo()).param("tof", s.taxOffice()).param("ad", s.address()).param("di", s.district()).param("ci", s.city()).param("ph", s.phone()).param("em", s.email())
                .param("ep", s.einvoicePrefix()).param("sc", s.serviceAccountingCode().trim())
                .param("dn", s.documentNoticeDays()).param("ud", s.uncollectedDays()).param("wt", s.workshopTerms()).update();
        return get();
    }
}
