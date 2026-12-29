package com.derli.security;

import com.derli.common.ApiException;
import com.derli.common.Vault;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * İki adımlı giriş: şifreden sonra telefondaki doğrulama uygulamasının (Google Authenticator, Microsoft Authenticator ve benzerleri)
 * ürettiği altı haneli kod sorulur. Yöntem herkese açık standarttır (zamana bağlı tek kullanımlık kod, 30 saniyelik adım, SHA-1);
 * SMS ya da e-posta gerektirmez, bu yüzden firmanın e-posta hesabı olmasa da çalışır.
 * Anahtar şifreli saklanır ve yalnızca kurulum sırasında bir kez gösterilir. Telefon kaybolursa on yedek koddan biri kullanılır ya da
 * yönetici kullanıcının iki adımlı girişini sıfırlar. Firma isterse herkes için zorunlu tutar: kurmamış kullanıcı girişten sonra
 * yalnızca kurulum ekranını görür (oturumdaki işaret, {@link #pending}).
 * Anahtarla çalışan dış bağlantılar (API, MCP) oturum açmadığı için bu adımdan geçmez; onların güvenliği anahtarın kendisidir.
 */
@RestController
@RequiredArgsConstructor
public class TwoFactor {
    private final JdbcClient jdbc;
    private final Vault vault;
    private final CurrentUser currentUser;
    private final PasswordEncoder encoder;
    private final Audit audit;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    /** Oturum işareti: firma zorunlu tutuyor ve bu kullanıcı henüz kurmadı. */
    static final String PENDING = "derli.ikiadim";

    public record Status(boolean on, boolean required, int codesLeft) {}
    public record Setup(String secret, String uri) {}
    public record Code(@NotBlank @Size(max = 20) String code) {}
    public record Password(@NotBlank @Size(max = 72) String password) {}
    public record Codes(List<String> codes) {}
    public record Policy(boolean required, long users, long withTwoFactor) {}
    public record PolicyInput(boolean required) {}

    public boolean on(long userId) {
        return jdbc.sql("select totp_on from app_user where id = :u").param("u", userId).query(Boolean.class).single();
    }

    public boolean required() {
        return jdbc.sql("select two_factor_required from app_settings").query(Boolean.class).optional().orElse(false);
    }

    /** Girişte yazılan kod: doğrulama uygulamasının kodu ya da kullanılmamış bir yedek kod. Kabul edilen kod bir daha geçmez. */
    public boolean accept(long userId, String typed) {
        String code = typed == null ? "" : typed.replaceAll("[\\s-]", "");
        if (code.matches("\\d{6}")) {
            byte[] key = base32(vault.decrypt(jdbc.sql("select totp_secret from app_user where id = :u").param("u", userId).query(byte[].class).single()));
            Long last = jdbc.sql("select totp_step from app_user where id = :u").param("u", userId).query(Long.class).optional().orElse(null);
            long now = System.currentTimeMillis() / 30_000;
            // Telefonun saati biraz ileri ya da geri olabilir: bir önceki ve bir sonraki adım da kabul edilir
            for (long step = now - 1; step <= now + 1; step++) {
                if ((last == null || step > last) && totp(key, step).equals(code)) {
                    jdbc.sql("update app_user set totp_step = :s where id = :u").param("s", step).param("u", userId).update();
                    return true;
                }
            }
            return false;
        }
        if (code.length() < 8) return false;
        return jdbc.sql("update login_code set used_at = now() where user_id = :u and code_hash = :h and used_at is null").param("u", userId).param("h", hash(code.toLowerCase(java.util.Locale.ROOT))).update() == 1;
    }

    /** Girişten hemen sonra: firma zorunlu tutuyor ve kullanıcı kurmadıysa oturum işaretlenir. */
    void mark(long userId) {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes a) a.getRequest().getSession().setAttribute(PENDING, required() && !on(userId));
    }

    /** Bu oturumda iki adımlı girişi kurmadan başka iş yapılamaz mı? */
    public static boolean pending() {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes a)) return false;
        var session = a.getRequest().getSession(false);
        return session != null && Boolean.TRUE.equals(session.getAttribute(PENDING));
    }

    @GetMapping("/api/auth/two-factor")
    Status status() {
        long id = currentUser.get().getId();
        return new Status(on(id), required(), jdbc.sql("select count(*) from login_code where user_id = :u and used_at is null").param("u", id).query(Integer.class).single());
    }

    /** Kurulumu başlatır: yeni anahtar üretilir, kullanıcı kodu doğrulayana kadar iki adımlı giriş açılmaz. */
    @PostMapping("/api/auth/two-factor/start")
    Setup start() {
        AppUser u = currentUser.get();
        if (on(u.getId())) throw ApiException.rule("İki adımlı giriş zaten açık");
        byte[] raw = new byte[20];
        RANDOM.nextBytes(raw);
        String secret = base32(raw);
        jdbc.sql("update app_user set totp_secret = :s, totp_step = null where id = :u").param("s", vault.encrypt(secret)).param("u", u.getId()).update();
        String label = java.net.URLEncoder.encode("Derlip:" + u.getUsername(), StandardCharsets.UTF_8).replace("+", "%20");
        return new Setup(secret, "otpauth://totp/" + label + "?secret=" + secret + "&issuer=Derlip&digits=6&period=30");
    }

    /** Uygulamanın ürettiği ilk kod yazılınca açılır ve yedek kodlar bir kez gösterilir. */
    @PostMapping("/api/auth/two-factor/confirm")
    Codes confirm(@Valid @RequestBody Code body) {
        AppUser u = currentUser.get();
        if (on(u.getId())) throw ApiException.rule("İki adımlı giriş zaten açık");
        if (jdbc.sql("select totp_secret is null from app_user where id = :u").param("u", u.getId()).query(Boolean.class).single()) throw ApiException.rule("Önce kurulumu başlatın");
        if (!body.code().replaceAll("\\s", "").matches("\\d{6}") || !accept(u.getId(), body.code())) throw ApiException.rule("Kod hatalı. Uygulamadaki güncel kodu yazın; telefonunuzun saatinin doğru olduğundan emin olun");
        jdbc.sql("update app_user set totp_on = true where id = :u").param("u", u.getId()).update();
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes a) a.getRequest().getSession().setAttribute(PENDING, false);
        audit.log("Güvenlik", "İki adımlı giriş açıldı");
        return fresh(u.getId());
    }

    /** Yedek kodları yeniler; eskileri geçersiz olur. Şifre yeniden sorulur. */
    @PostMapping("/api/auth/two-factor/codes")
    Codes codes(@Valid @RequestBody Password body) {
        AppUser u = currentUser.get();
        if (!encoder.matches(body.password(), u.getPasswordHash())) throw ApiException.rule("Şifre hatalı");
        if (!on(u.getId())) throw ApiException.rule("İki adımlı giriş açık değil");
        audit.log("Güvenlik", "Yedek kodlar yenilendi");
        return fresh(u.getId());
    }

    @PostMapping("/api/auth/two-factor/off")
    void off(@Valid @RequestBody Password body) {
        AppUser u = currentUser.get();
        if (!encoder.matches(body.password(), u.getPasswordHash())) throw ApiException.rule("Şifre hatalı");
        if (required()) throw ApiException.rule("Firmanız iki adımlı girişi zorunlu tutuyor; kapatılamaz");
        clear(u.getId());
        audit.log("Güvenlik", "İki adımlı giriş kapatıldı");
    }

    /** Yönetici, telefonunu kaybeden kullanıcının iki adımlı girişini sıfırlar; kullanıcı şifresiyle girer ve yeniden kurar. */
    @PostMapping("/api/users/{id}/two-factor/reset")
    void reset(@PathVariable long id) {
        String name = jdbc.sql("select username from app_user where id = :u").param("u", id).query(String.class).optional().orElseThrow(() -> ApiException.notFound("Kullanıcı"));
        clear(id);
        audit.log("Güvenlik", name + " kullanıcısının iki adımlı girişi sıfırlandı");
    }

    @GetMapping("/api/auth/two-factor/policy")
    Policy policy() {
        return jdbc.sql("select count(*), count(*) filter (where totp_on) from app_user where active and not service").query((rs, n) -> new Policy(required(), rs.getLong(1), rs.getLong(2))).single();
    }

    /** Firma herkes için zorunlu tutar ya da serbest bırakır. Zorunlu tutan yönetici önce kendisi kurmuş olmalıdır, yoksa kendini dışarıda bırakabilir. */
    @PutMapping("/api/auth/two-factor/policy")
    Policy setPolicy(@RequestBody PolicyInput in) {
        AppUser u = currentUser.get();
        if (u.getRole() != AppUser.Role.ADMIN) throw ApiException.forbidden();
        if (in.required() && !on(u.getId())) throw ApiException.rule("Önce kendi hesabınızda iki adımlı girişi açın, sonra herkes için zorunlu tutun");
        jdbc.sql("update app_settings set two_factor_required = :r").param("r", in.required()).update();
        audit.log("Güvenlik", in.required() ? "İki adımlı giriş herkes için zorunlu tutuldu" : "İki adımlı giriş zorunluluğu kaldırıldı");
        return policy();
    }

    private void clear(long userId) {
        jdbc.sql("update app_user set totp_on = false, totp_secret = null, totp_step = null where id = :u").param("u", userId).update();
        jdbc.sql("delete from login_code where user_id = :u").param("u", userId).update();
    }

    private Codes fresh(long userId) {
        jdbc.sql("delete from login_code where user_id = :u").param("u", userId).update();
        List<String> codes = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            StringBuilder s = new StringBuilder();
            for (int k = 0; k < 10; k++) s.append("abcdefghjkmnpqrstuvwxyz23456789".charAt(RANDOM.nextInt(31)));
            jdbc.sql("insert into login_code (user_id, code_hash) values (:u, :h)").param("u", userId).param("h", hash(s.toString())).update();
            codes.add(s.substring(0, 5) + "-" + s.substring(5));
        }
        return new Codes(codes);
    }

    private static String hash(String v) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(v.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Zamana bağlı tek kullanımlık kod (RFC 6238): adım sayısının anahtarla özetinden altı hane. */
    public static String totp(byte[] key, long step) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(key, "HmacSHA1"));
            byte[] h = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
            int o = h[h.length - 1] & 0xf;
            int bin = ((h[o] & 0x7f) << 24) | ((h[o + 1] & 0xff) << 16) | ((h[o + 2] & 0xff) << 8) | (h[o + 3] & 0xff);
            return String.format("%06d", bin % 1_000_000);
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    static String base32(byte[] data) {
        StringBuilder out = new StringBuilder();
        int buffer = 0, bits = 0;
        for (byte b : data) {
            buffer = (buffer << 8) | (b & 0xff);
            bits += 8;
            while (bits >= 5) {
                out.append(ALPHABET.charAt((buffer >> (bits - 5)) & 31));
                bits -= 5;
            }
        }
        if (bits > 0) out.append(ALPHABET.charAt((buffer << (5 - bits)) & 31));
        return out.toString();
    }

    public static byte[] base32(String text) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        int buffer = 0, bits = 0;
        for (char c : text.toCharArray()) {
            int v = ALPHABET.indexOf(Character.toUpperCase(c));
            if (v < 0) continue;
            buffer = (buffer << 5) | v;
            bits += 5;
            if (bits >= 8) {
                out.write((buffer >> (bits - 8)) & 0xff);
                bits -= 8;
            }
        }
        return out.toByteArray();
    }
}
