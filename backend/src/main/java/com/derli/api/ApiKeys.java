package com.derli.api;

import com.derli.common.ApiException;
import com.derli.security.AppUser;
import com.derli.security.AppUserRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * API anahtarları (Ayarlar > API ve yapay zekâ, yalnız yönetici). Anahtar bir role bağlanır: o rolün gördüğünü görür, yaptığını yapar.
 * Anahtarın kendisi yalnızca oluşturulurken bir kez gösterilir; veritabanında özeti durur. "Yalnızca okur" anahtar hiçbir kayıt açamaz.
 */
@RestController
@RequestMapping("/api/keys")
public class ApiKeys {
    private static final String LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";

    public record KeyRow(Long id, String name, String prefix, Long roleId, String roleName, boolean canWrite, boolean urlOk, java.time.LocalDate expiresOn, Instant createdAt, Instant lastUsedAt, boolean hidePersonal) {}
    public record Created(KeyRow key, String token) {}
    /** days: kaç gün geçerli; boşsa süresiz. urlOk: anahtarın adresin içinde gelmesine izin (yalnızca okuyan anahtarda). */
    public record Input(@NotBlank @Size(max = 120) String name, @NotNull Long roleId, Boolean canWrite, Boolean urlOk, Boolean hidePersonal, @jakarta.validation.constraints.Min(1) @jakarta.validation.constraints.Max(3650) Integer days) {}
    public record Named(Long id, String name) {}
    public record Options(List<Named> roles) {}

    private final JdbcClient jdbc;
    private final AppUserRepository users;
    private final PasswordEncoder encoder;

    ApiKeys(JdbcClient jdbc, AppUserRepository users, PasswordEncoder encoder) {
        this.jdbc = jdbc;
        this.users = users;
        this.encoder = encoder;
    }

    private static final String SELECT = """
            select k.id, k.name, k.prefix, u.access_role_id, (select r.name from access_role r where r.id = u.access_role_id), k.can_write, k.created_at, k.last_used_at, k.url_ok, k.expires_on, k.hide_personal
            from api_key k join app_user u on u.id = k.user_id
            """;

    private static KeyRow row(java.sql.ResultSet rs) throws java.sql.SQLException {
        java.sql.Timestamp used = rs.getTimestamp(8);
        return new KeyRow(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getString(5), rs.getBoolean(6), rs.getBoolean(9), rs.getObject(10, java.time.LocalDate.class), rs.getTimestamp(7).toInstant(), used == null ? null : used.toInstant(), rs.getBoolean(11));
    }

    @GetMapping
    List<KeyRow> list() {
        return jdbc.sql(SELECT + " order by k.id").query((rs, n) -> row(rs)).list();
    }

    /** Anahtara verilebilecek roller. Yönetici rolü verilmez: anahtar ayarları, kullanıcıları ve rolleri değiştiremez. */
    @GetMapping("/options")
    Options options() {
        return new Options(jdbc.sql("select id, name from access_role where kind <> 'ADMIN' order by name").query(Named.class).list());
    }

    private static String random(int n) {
        SecureRandom r = new SecureRandom();
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < n; i++) out.append(LETTERS.charAt(r.nextInt(LETTERS.length())));
        return out.toString();
    }

    @PostMapping
    @Transactional
    Created create(@Valid @RequestBody Input in) {
        if (jdbc.sql("select count(*) from access_role where id = :r and kind <> 'ADMIN'").param("r", in.roleId()).query(Long.class).single() == 0) throw ApiException.rule("Anahtar için yönetici olmayan bir rol seçin");
        if (jdbc.sql("select count(*) from api_key").query(Long.class).single() >= 50) throw ApiException.rule("En çok 50 anahtar açılabilir; kullanılmayanları silin");
        boolean writes = Boolean.TRUE.equals(in.canWrite()), urlOk = Boolean.TRUE.equals(in.urlOk());
        if (writes && urlOk) throw ApiException.rule("Kayıt açabilen anahtar adresin içinde gönderilemez; yalnızca okuyan anahtarda açın");
        String token = "dk_" + random(40);
        AppUser u = new AppUser();
        u.setUsername("api-" + random(12).toLowerCase(java.util.Locale.ROOT));
        u.setFullName("Bağlantı: " + in.name().trim());
        u.setPasswordHash(encoder.encode(random(40)));
        u.setRole(AppUser.Role.USER);
        u.setAccessRoleId(in.roleId());
        u.setActive(false);
        u.setService(true);
        u = users.save(u);
        Long id = jdbc.sql("insert into api_key (name, prefix, token_hash, user_id, can_write, url_ok, expires_on, hide_personal) values (:n, :p, :h, :u, :w, :url, :exp, :hide) returning id")
                .param("n", in.name().trim()).param("p", token.substring(0, 8)).param("h", KeyAuth.hash(token)).param("u", u.getId()).param("w", writes).param("url", urlOk)
                // Söylenmezse gizlidir: kişisel alanı isteyen bağlantı bunu açıkça ister
                .param("hide", !Boolean.FALSE.equals(in.hidePersonal()))
                .param("exp", in.days() == null ? null : java.time.LocalDate.now().plusDays(in.days()), java.sql.Types.DATE).query(Long.class).single();
        return new Created(jdbc.sql(SELECT + " where k.id = :id").param("id", id).query((rs, n) -> row(rs)).single(), token);
    }

    /** Anahtar silinince o anda geçersiz olur. Bağlantı kullanıcısı durur: yaptığı işler geçmişte adıyla görünmeye devam eder. */
    @DeleteMapping("/{id}")
    @Transactional
    void delete(@PathVariable Long id) {
        if (jdbc.sql("delete from api_key where id = :id").param("id", id).update() == 0) throw ApiException.notFound("Anahtar");
    }
}
