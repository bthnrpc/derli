package com.derli.tenant;

import com.derli.common.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Ortak buluttaki firmaların yönetimi; yalnızca ana adreste ve yalnızca yönetici (SecurityConfig). Kayıt onay beklemez, denetim buradadır:
 * kim kaydoldu, ne zaman girdi, denemesi ne zaman bitiyor; süre uzatılır, firma ücretliye alınır, kapatılır, kapalı firma silinir.
 */
@Slf4j
@RestController
@RequestMapping("/api/firms")
@RequiredArgsConstructor
public class FirmController {
    private final Tenants tenants;
    @Value("${derli.files-dir}") private String filesDir;

    /** Firmanın içinden sayılar: kaç kullanıcı, kaç müşteri, kaç belge (satış, fatura, servis kaydı). */
    public record Usage(long users, long customers, long documents) {}
    public record Detail(Tenants.Firm firm, Usage usage) {}
    public record Input(@NotNull @Pattern(regexp = "TRIAL|PAID|CLOSED") String status, LocalDate trialUntil, @Size(max = 500) String note,
                        @jakarta.validation.constraints.Min(0) @jakarta.validation.constraints.Max(100000) Integer aiDaily, @jakarta.validation.constraints.Min(1) @jakarta.validation.constraints.Max(100000) Integer userLimit) {}
    public record Summary(long trial, long expired, long paid, long closed, long waiting) {}
    public record Listing(List<Tenants.Firm> firms, Summary summary, int trialDays) {}

    private void host() {
        if (!tenants.enabled() || Tenants.current() != null) throw ApiException.notFound("Sayfa");
    }

    @GetMapping
    Listing list() {
        host();
        List<Tenants.Firm> all = tenants.firms();
        long waiting = org.springframework.jdbc.core.simple.JdbcClient.create(tenants.base())
                .sql("select count(*) from signup_request where confirmed_at is null and created_at > now() - interval '48 hours'").query(Long.class).single();
        return new Listing(all, new Summary(all.stream().filter(f -> f.status().equals("TRIAL") && !f.expired()).count(), all.stream().filter(Tenants.Firm::expired).count(),
                all.stream().filter(f -> f.status().equals("PAID")).count(), all.stream().filter(f -> f.status().equals("CLOSED")).count(), waiting), tenants.trialDays());
    }

    @GetMapping("/{slug}")
    Detail get(@PathVariable String slug) {
        host();
        Tenants.Firm f = tenants.firms().stream().filter(x -> x.slug().equals(slug)).findFirst().orElseThrow(() -> ApiException.notFound("Firma"));
        Usage usage;
        try {
            usage = tenants.inFirm(slug, db -> new Usage(db.sql("select count(*) from app_user where active").query(Long.class).single(), db.sql("select count(*) from customer").query(Long.class).single(),
                    db.sql("select (select count(*) from sale_order) + (select count(*) from invoice) + (select count(*) from ticket)").query(Long.class).single()));
        } catch (RuntimeException e) {
            log.warn("Firma sayıları okunamadı ({}): {}", slug, e.getMessage());
            usage = new Usage(0, 0, 0);
        }
        return new Detail(f, usage);
    }

    /** Durumu, deneme bitişini, notu, günlük yapay zekâ soru hakkını ve kullanıcı sayısı sınırını değiştirir (son ikisi boşsa varsayılan ve sınırsız). Deneme seçilip gün verilmezse bugünden deneme süresi kadar verilir. */
    @PutMapping("/{slug}")
    Detail update(@PathVariable String slug, @Valid @RequestBody Input in) {
        host();
        tenants.manage(slug, in.status(), in.status().equals("TRIAL") ? (in.trialUntil() != null ? in.trialUntil() : LocalDate.now().plusDays(Math.max(0, tenants.trialDays() - 1))) : null, in.note(), in.aiDaily(), in.userLimit());
        return get(slug);
    }

    /**
     * Kapalı firmayı kalıcı olarak siler: veritabanı ve dosya klasörü. Yanlışlıkla silinmesin diye firmanın adresi ayrıca yazılır.
     * Geri alınamaz; silmeden önce yedek almak yönetenin işidir.
     */
    @DeleteMapping("/{slug}")
    void delete(@PathVariable String slug, @RequestParam String confirm) {
        host();
        if (!slug.equals(confirm)) throw ApiException.rule("Silmek için firmanın adresini aynen yazın");
        tenants.destroy(slug);
        Path dir = Path.of(filesDir).resolve("firmalar").resolve(slug).toAbsolutePath().normalize();
        if (slug.matches("[a-z][a-z0-9-]{2,39}") && Files.isDirectory(dir)) {
            try (var walk = Files.walk(dir)) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            } catch (java.io.IOException e) {
                log.warn("Firma dosyaları silinemedi ({}): {}", slug, e.getMessage());
            }
        }
    }
}
