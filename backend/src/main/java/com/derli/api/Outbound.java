package com.derli.api;

import com.derli.common.ApiException;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Programın dışarıdaki bir adrese haber vermesi (otomasyonun "adrese haber ver" eylemi).
 * Adresi firma yazdığı için sunucunun kendi ağına istek attırılamamalıdır: yalnızca https, yalnızca dış ağdaki adresler, yönlendirme izlenmez.
 * Gövde, kuralın gizli anahtarıyla imzalanır (X-Derlip-Imza: sha256=...); alan taraf isteğin Derlip'ten geldiğini bununla doğrular.
 */
@Component
public class Outbound {
    private final boolean allowLocal;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();

    public Outbound(@Value("${derli.webhook.allow-local:false}") boolean allowLocal) {
        this.allowLocal = allowLocal;
    }

    /** Adres kurala yazılırken ve her gönderimden önce denetlenir. */
    public URI check(String url) {
        return check(url, allowLocal);
    }

    /** local: yerel ve şifresiz adrese izin verilir (yalnızca firmanın kendi sunucusundaki kurulumda, yöneticinin yazdığı adres için). */
    public URI check(String url, boolean local) {
        URI uri;
        try {
            uri = URI.create(url.trim());
        } catch (RuntimeException e) {
            throw ApiException.rule("Adres geçersiz");
        }
        if (uri.getHost() == null || uri.getUserInfo() != null) throw ApiException.rule("Adres geçersiz");
        if (local) {
            if (!"http".equalsIgnoreCase(uri.getScheme()) && !"https".equalsIgnoreCase(uri.getScheme())) throw ApiException.rule("Adres http:// ya da https:// ile başlamalı");
            return uri;
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())) throw ApiException.rule("Adres https:// ile başlamalı");
        if (uri.getPort() != -1 && uri.getPort() != 443) throw ApiException.rule("Adres standart https kapısını kullanmalı");
        try {
            for (InetAddress a : InetAddress.getAllByName(uri.getHost())) {
                byte[] b = a.getAddress();
                boolean shared = b.length == 4 && (b[0] & 0xff) == 100 && (b[1] & 0xc0) == 64, uniqueLocal = b.length == 16 && (b[0] & 0xfe) == 0xfc;
                if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress() || a.isMulticastAddress() || shared || uniqueLocal)
                    throw ApiException.rule("Bu adrese haber gönderilemez (iç ağ adresi)");
            }
        } catch (java.net.UnknownHostException e) {
            throw ApiException.rule("Adres bulunamadı");
        }
        return uri;
    }

    public static String sign(String secret, String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return "sha256=" + HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Gönderir; 2xx dönerse başarılıdır. Hata iş akışını durdurmaz, sonucu çağıran kaydeder. */
    public boolean post(String url, String secret, String body) {
        try {
            HttpRequest req = HttpRequest.newBuilder(check(url)).timeout(Duration.ofSeconds(8)).header("Content-Type", "application/json").header("User-Agent", "Derlip")
                    .header("X-Derlip-Imza", sign(secret == null ? "" : secret, body)).POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build();
            int status = http.send(req, HttpResponse.BodyHandlers.discarding()).statusCode();
            return status >= 200 && status < 300;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception e) {
            return false;
        }
    }
}
