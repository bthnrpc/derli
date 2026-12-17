package com.derli.settings;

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
                           @Min(0) @Max(365) int maintenanceNoticeDays, @Min(0) @Max(365) int chequeNoticeDays, @Min(0) @Max(365) int paymentDays) {}

    @GetMapping
    public Settings get() {
        return jdbc.sql("""
                select company_name, hourly_rate, labor_vat_rate, low_stock_default, maintenance_notice_days, cheque_notice_days, payment_days
                from app_settings where id = 1
                """).query(Settings.class).single();
    }

    @PutMapping
    Settings update(@Valid @RequestBody Settings s) {
        jdbc.sql("""
                update app_settings set company_name = :n, hourly_rate = :h, labor_vat_rate = :v, low_stock_default = :l,
                  maintenance_notice_days = :m, cheque_notice_days = :c, payment_days = :p where id = 1
                """).param("n", s.companyName().trim()).param("h", s.hourlyRate()).param("v", s.laborVatRate()).param("l", s.lowStockDefault())
                .param("m", s.maintenanceNoticeDays()).param("c", s.chequeNoticeDays()).param("p", s.paymentDays()).update();
        return get();
    }
}
