package com.derli.tenant;

import com.derli.common.ApiException;
import com.derli.mail.MailController;
import com.derli.settings.Modules;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Yeni firma kaydı; yalnızca çok firmalı kullanım açıkken ve ana alan adında çalışır. Girişsiz çağrılır.
 * Kayıt onay beklemez ama e-postayla doğrulanır: form bekleyen kayıt açar, adrese giden bağlantıya tıklanınca firma deneme olarak kurulur.
 * Kötüye kullanıma karşı: aynı adresten ve aynı e-postadan kısa sürede sınırlı sayıda kayıt, istenirse kayıt kodu. Doğrulama kapalıysa
 * (yalnızca kapalı ortam) firma hemen açılır.
 */
@RestController
@RequestMapping("/api/signup")
@RequiredArgsConstructor
public class SignupController {
    private final Tenants tenants;
    private final PasswordEncoder encoder;
    private final MailController mail;
    private final com.derli.work.Notifier notifier;
    @Value("${derli.tenancy.signup-code}") private String code;
    @Value("${derli.tenancy.verify-email}") private boolean verify;

    /** open: bu adreste kayıt yapılabilir. domain: firmaların adresinin sonu. verify: kayıt e-postayla doğrulanır. trialDays: deneme süresi. */
    public record Info(boolean open, String domain, boolean needsCode, List<Modules.Pack> packs, boolean verify, int trialDays) {}
    public record Input(@NotBlank @Size(max = 200) String company, @NotBlank @Pattern(regexp = "[a-z][a-z0-9-]{2,39}") String slug, @NotBlank @Size(max = 120) String fullName,
                        @NotBlank @Pattern(regexp = "[a-z0-9._-]{3,60}") String username, @NotBlank @Size(min = 8, max = 72) String password, @Size(max = 100) String code, @Size(max = 40) String pack,
                        @Email @Size(max = 160) String email, @Size(max = 40) String phone) {}
    /** pending: firma henüz açılmadı, e-postadaki bağlantı bekleniyor. */
    public record Created(String slug, String host, boolean pending) {}
    private record Pending(Long id, String slug, String company, String fullName, String username, String passwordHash, String email, String phone, String pack, boolean confirmed, boolean stale) {}

    private JdbcClient base() {
        return JdbcClient.create(tenants.base());
    }

    private boolean open() {
        return tenants.enabled() && Tenants.current() == null;
    }

    @GetMapping("/info")
    Info info() {
        return new Info(open(), tenants.domain(), !code.isBlank(), Modules.PACKS, verify, tenants.trialDays());
    }

    @PostMapping
    Created create(@Valid @RequestBody Input in, HttpServletRequest req) {
        if (!open()) throw ApiException.notFound("Sayfa");
        if (!code.isBlank() && !code.equals(in.code())) throw ApiException.rule("Kayıt kodu hatalı");
        String pack = in.pack() == null || in.pack().isBlank() ? null : in.pack();
        if (pack != null) Modules.pack(pack);
        String email = in.email() == null || in.email().isBlank() ? null : in.email().trim().toLowerCase(java.util.Locale.ROOT);
        String phone = in.phone() == null || in.phone().isBlank() ? null : in.phone().trim();
        if (!verify) {
            build(in.slug(), in.company().trim(), in.username(), in.fullName().trim(), encoder.encode(in.password()), pack, email, phone);
            return new Created(in.slug(), in.slug() + "." + tenants.domain(), false);
        }
        if (email == null) throw ApiException.rule("E-posta adresinizi yazın; kayıt o adrese gelen bağlantıyla tamamlanır");
        if (tenants.dbName(in.slug()) != null || base().sql("select count(*) from tenant where slug = :s").param("s", in.slug()).query(Long.class).single() > 0)
            throw ApiException.rule("Bu adres alınmış, başka bir ad seçin");
        String ip = req.getRemoteAddr();
        // Sınır: bir adresten saatte 5, bir e-postaya günde 3 kayıt isteği
        if (base().sql("select count(*) from signup_request where ip = :ip and created_at > now() - interval '1 hour'").param("ip", ip).query(Long.class).single() >= 5
                || base().sql("select count(*) from signup_request where email = :e and created_at > now() - interval '1 day'").param("e", email).query(Long.class).single() >= 3)
            throw ApiException.rule("Kısa sürede çok fazla kayıt isteği geldi. Lütfen biraz sonra yeniden deneyin");
        if (!mail.platformReady()) throw ApiException.rule("Şu anda kayıt alınamıyor. Lütfen bizimle iletişime geçin");
        byte[] raw = new byte[24];
        new SecureRandom().nextBytes(raw);
        String token = HexFormat.of().formatHex(raw);
        base().sql("insert into signup_request (token, slug, company, full_name, username, password_hash, email, phone, pack, ip) values (:t, :s, :c, :f, :u, :p, :e, :ph, :pk, :ip)")
                .param("t", token).param("s", in.slug()).param("c", in.company().trim()).param("f", in.fullName().trim()).param("u", in.username()).param("p", encoder.encode(in.password()))
                .param("e", email).param("ph", phone, java.sql.Types.VARCHAR).param("pk", pack, java.sql.Types.VARCHAR).param("ip", ip).update();
        String link = org.springframework.web.servlet.support.ServletUriComponentsBuilder.fromCurrentContextPath().path("/kayit-onay/" + token).build().toUriString();
        boolean sent = mail.sendFromPlatform(email, "Derlip kaydınızı tamamlayın", "Merhaba " + in.fullName().trim() + ",\n\n" + in.company().trim() + " için Derlip kaydını tamamlamak üzere aşağıdaki bağlantıya tıklayın. "
                + "Bağlantı 48 saat geçerlidir.\n\n" + link + "\n\nBu kaydı siz yapmadıysanız bu iletiyi dikkate almayın.");
        if (!sent) throw ApiException.rule("Doğrulama iletisi gönderilemedi. E-posta adresinizi kontrol edip yeniden deneyin");
        return new Created(in.slug(), in.slug() + "." + tenants.domain(), true);
    }

    /** E-postadaki bağlantı: bekleyen kaydı firmaya çevirir. Bağlantı bir kez çalışır ve 48 saat geçerlidir. */
    @PostMapping("/confirm/{token}")
    Created confirm(@PathVariable String token) {
        if (!open()) throw ApiException.notFound("Sayfa");
        Pending p = base().sql("""
                select id, slug, company, full_name, username, password_hash, email, phone, pack, confirmed_at is not null as confirmed, created_at < now() - interval '48 hours' as stale
                from signup_request where token = :t
                """).param("t", token).query(Pending.class).optional().orElseThrow(() -> ApiException.rule("Bu bağlantı geçersiz. Kaydı yeniden başlatın"));
        if (p.confirmed()) return new Created(p.slug(), p.slug() + "." + tenants.domain(), false);
        if (p.stale()) throw ApiException.rule("Bu bağlantının süresi dolmuş. Kaydı yeniden başlatın");
        // Önce işaretlenir: aynı bağlantıya iki kez basılırsa firma iki kez kurulmaya çalışılmaz
        if (base().sql("update signup_request set confirmed_at = now() where id = :id and confirmed_at is null").param("id", p.id()).update() == 0)
            return new Created(p.slug(), p.slug() + "." + tenants.domain(), false);
        try {
            build(p.slug(), p.company(), p.username(), p.fullName(), p.passwordHash(), p.pack(), p.email(), p.phone());
        } catch (RuntimeException e) {
            base().sql("update signup_request set confirmed_at = null where id = :id").param("id", p.id()).update();
            throw e;
        }
        return new Created(p.slug(), p.slug() + "." + tenants.domain(), false);
    }

    /** Firmayı deneme olarak kurar (sektör paketi seçildiyse yalnızca o paketin uygulamalarıyla) ve platform yöneticilerine haber verir. */
    private void build(String slug, String company, String username, String fullName, String passwordHash, String pack, String email, String phone) {
        tenants.create(slug, company, username, fullName, passwordHash, pack, pack == null ? Map.of() : Modules.choiceFor(pack), pack == null ? List.of() : Modules.seedsFor(pack), email, phone, true);
        List<Long> admins = base().sql("select id from app_user where role = 'ADMIN' and active").query(Long.class).list();
        notifier.sendFromOutside(admins, "Yeni firma kaydı: " + company + " (" + slug + ")", "/firmalar");
    }
}
