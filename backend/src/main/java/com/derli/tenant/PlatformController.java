package com.derli.tenant;

import com.derli.common.ApiException;
import com.derli.security.AppUser;
import com.derli.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Ortak bulutun herkese açık küçük uçları: sertifika denetimi ve koşul metinleri. Metinler ana veritabanında durur,
 * hangi firmanın adresinden sorulursa sorulsun aynıdır.
 */
@RestController
@RequiredArgsConstructor
public class PlatformController {
    private final Tenants tenants;
    private final CurrentUser currentUser;

    /** sla: hizmet taahhüdü. dpa: veri işleme sözleşmesi. */
    /** terms: kullanım koşulları. privacy: kişisel verilerin korunması aydınlatma metni. email, phone: tanıtım sayfasındaki iletişim bilgisi. Boş olan gösterilmez. */
    public record Legal(@Size(max = 60000) String terms, @Size(max = 60000) String privacy, @Size(max = 200) String email, @Size(max = 40) String phone,
                        @Size(max = 60000) String sla, @Size(max = 60000) String dpa) {}

    private JdbcClient base() {
        return JdbcClient.create(tenants.base());
    }

    /**
     * Ters vekil (Caddy) bir alan adı için sertifika almadan önce sorar: yalnızca ana adrese ve açık bir firmanın adresine evet denir,
     * böylece uydurma alt alan adlarıyla sertifika sınırı tüketilemez. 200 evet, 404 hayır.
     */
    @GetMapping("/api/public/tls-check")
    ResponseEntity<Void> tlsCheck(@RequestParam String domain) {
        String host = domain.toLowerCase(java.util.Locale.ROOT);
        String root = tenants.domain();
        boolean ok = host.equals(root) || host.equals("www." + root)
                || (tenants.enabled() && host.endsWith("." + root) && !host.substring(0, host.length() - root.length() - 1).contains(".") && tenants.dbName(host.substring(0, host.length() - root.length() - 1)) != null);
        return ok ? ResponseEntity.ok().build() : ResponseEntity.notFound().build();
    }

    @GetMapping("/api/public/legal")
    Legal legal() {
        return base().sql("select terms_text, privacy_text, contact_email, contact_phone, sla_text, dpa_text from app_settings").query((rs, n) -> new Legal(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6))).optional().orElse(new Legal(null, null, null, null, null, null));
    }

    /** Metinleri ana adresin yöneticisi yazar. Hukuki metindir: taslağı bir hukukçu görmeden yayımlanmamalıdır. */
    @PutMapping("/api/firms/legal")
    Legal saveLegal(@Valid @RequestBody Legal in) {
        if (Tenants.current() != null || currentUser.get().getRole() != AppUser.Role.ADMIN) throw ApiException.notFound("Sayfa");
        base().sql("update app_settings set terms_text = :t, privacy_text = :p, contact_email = :e, contact_phone = :f, sla_text = :s, dpa_text = :d").param("s", blank(in.sla()), java.sql.Types.VARCHAR).param("d", blank(in.dpa()), java.sql.Types.VARCHAR).param("t", blank(in.terms()), java.sql.Types.VARCHAR).param("p", blank(in.privacy()), java.sql.Types.VARCHAR)
                .param("e", blank(in.email()), java.sql.Types.VARCHAR).param("f", blank(in.phone()), java.sql.Types.VARCHAR).update();
        return legal();
    }

    private static String blank(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }
}
