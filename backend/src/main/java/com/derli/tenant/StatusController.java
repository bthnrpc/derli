package com.derli.tenant;

import com.derli.common.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Durum sayfası (/durum, herkese açık): sistem şu an çalışıyor mu, son doksan günde ne kadar çalıştı, duyurular (kesinti, planlı bakım).
 * Çalışma oranı dakikada bir atılan işaretten hesaplanır: program ya da veritabanı çalışmıyorsa işaret atılamaz, o dakikalar eksik kalır.
 * Kayıtlar ana veritabanında durur; firma seçmeden çalışan kod zaten yalnızca ana veritabanını görür.
 * SINIR: sayfa programın içindedir; program tümüyle kapalıyken sayfa da açılmaz, kesinti ancak sonradan oranın düşmesiyle görünür.
 * Kesinti anında haber vermek için dışarıdan bakan bir izleme gerekir (sunucudaki Netdata uyarıları bu işi görür).
 * Duyuruları ana adresin yöneticisi yazar (Firmalar > Durum duyuruları).
 */
@RestController
@RequiredArgsConstructor
public class StatusController {
    private final Tenants tenants;
    private final com.derli.security.CurrentUser currentUser;
    private static final ZoneId ZONE = ZoneId.of("Europe/Istanbul");

    public record Day(LocalDate day, Double percent) {}
    public record Notice(Long id, String kind, String title, String body, Instant startsAt, Instant endsAt) {}
    /** percent: dönemin çalışma oranı. days: eskiden yeniye; kaydı olmayan gün null. open: süren kesinti ya da bakım var mı. */
    public record Status(boolean open, Double percent, List<Day> days, List<Notice> notices, Instant since) {}
    public record NoticeInput(@NotBlank @Size(max = 12) String kind, @NotBlank @Size(max = 160) String title, @Size(max = 2000) String body, Instant startsAt, Instant endsAt) {}

    private JdbcClient base() {
        return JdbcClient.create(tenants.base());
    }

    /** Dakikada bir: bugünün sayacı bir artar. Veritabanına yazabildiyse program da veritabanı da çalışıyordur. */
    @Scheduled(fixedRate = 60_000, initialDelay = 20_000)
    public void beat() {
        try {
            base().sql("insert into uptime_day (day, beats) values (cast(:d as date), 1) on conflict (day) do update set beats = uptime_day.beats + 1").param("d", LocalDate.now(ZONE).toString()).update();
        } catch (RuntimeException ignored) {
            // Yazılamayan dakika eksik kalır; oran bunu gösterir
        }
    }

    @GetMapping("/api/public/status")
    Status status() {
        JdbcClient db = base();
        LocalDate today = LocalDate.now(ZONE);
        Map<LocalDate, long[]> seen = new HashMap<>();
        db.sql("select day, beats, extract(epoch from first_at) from uptime_day where day > cast(:f as date)").param("f", today.minusDays(90).toString())
                .query((rs, n) -> seen.put(rs.getDate(1).toLocalDate(), new long[] {rs.getLong(2), rs.getLong(3)})).list();
        List<Day> days = new ArrayList<>();
        long beats = 0, expected = 0;
        Instant since = null;
        long now = Instant.now().getEpochSecond();
        for (LocalDate d = today.minusDays(89); !d.isAfter(today); d = d.plusDays(1)) {
            long[] v = seen.get(d);
            if (v == null) { days.add(new Day(d, since == null ? null : 0.0)); if (since != null) expected += 1440; continue; }
            long start = Math.max(v[1], d.atStartOfDay(ZONE).toEpochSecond());
            long end = Math.min(now, d.plusDays(1).atStartOfDay(ZONE).toEpochSecond());
            // İlk kayıt gününde beklenen süre ilk işaretten başlar; bugünde şu ana kadardır
            long want = Math.max(1, (end - start) / 60);
            long got = Math.min(v[0], want);
            if (since == null) since = Instant.ofEpochSecond(v[1]);
            beats += got;
            expected += want;
            days.add(new Day(d, Math.round(got * 10000.0 / want) / 100.0));
        }
        List<Notice> notices = db.sql("select id, kind, title, body, starts_at, ends_at from status_notice where starts_at > now() - interval '90 days' order by starts_at desc limit 50")
                .query((rs, n) -> new Notice(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getTimestamp(5).toInstant(), rs.getTimestamp(6) == null ? null : rs.getTimestamp(6).toInstant())).list();
        boolean open = notices.stream().anyMatch(x -> !x.kind().equals("NOTE") && !x.startsAt().isAfter(Instant.now()) && (x.endsAt() == null || x.endsAt().isAfter(Instant.now())));
        return new Status(open, expected == 0 ? null : Math.round(beats * 10000.0 / expected) / 100.0, days, notices, since);
    }

    private void admin() {
        if (Tenants.current() != null || currentUser.get().getRole() != com.derli.security.AppUser.Role.ADMIN) throw ApiException.notFound("Sayfa");
    }

    private static void check(NoticeInput in) {
        if (!List.of("INCIDENT", "MAINTENANCE", "NOTE").contains(in.kind())) throw ApiException.rule("Duyuru türünü seçin");
        if (in.startsAt() != null && in.endsAt() != null && in.endsAt().isBefore(in.startsAt())) throw ApiException.rule("Bitiş başlangıçtan önce olamaz");
    }

    @PostMapping("/api/firms/status")
    void add(@Valid @RequestBody NoticeInput in) {
        admin();
        check(in);
        base().sql("insert into status_notice (kind, title, body, starts_at, ends_at) values (:k, :t, :b, coalesce(cast(:s as timestamptz), now()), cast(:e as timestamptz))").param("k", in.kind()).param("t", in.title().trim()).param("b", in.body(), java.sql.Types.VARCHAR)
                .param("s", in.startsAt() == null ? null : in.startsAt().toString(), java.sql.Types.VARCHAR).param("e", in.endsAt() == null ? null : in.endsAt().toString(), java.sql.Types.VARCHAR).update();
    }

    @PutMapping("/api/firms/status/{id}")
    void edit(@PathVariable long id, @Valid @RequestBody NoticeInput in) {
        admin();
        check(in);
        base().sql("update status_notice set kind = :k, title = :t, body = :b, starts_at = coalesce(cast(:s as timestamptz), starts_at), ends_at = cast(:e as timestamptz) where id = :i").param("i", id).param("k", in.kind()).param("t", in.title().trim()).param("b", in.body(), java.sql.Types.VARCHAR)
                .param("s", in.startsAt() == null ? null : in.startsAt().toString(), java.sql.Types.VARCHAR).param("e", in.endsAt() == null ? null : in.endsAt().toString(), java.sql.Types.VARCHAR).update();
    }

    /** "Giderildi": süren kesinti ya da bakım şimdi biter. */
    @PostMapping("/api/firms/status/{id}/end")
    void end(@PathVariable long id) {
        admin();
        base().sql("update status_notice set ends_at = now() where id = :i and ends_at is null").param("i", id).update();
    }

    @DeleteMapping("/api/firms/status/{id}")
    void remove(@PathVariable long id) {
        admin();
        base().sql("delete from status_notice where id = :i").param("i", id).update();
    }
}
