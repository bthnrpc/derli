package com.derli.api;

import com.derli.common.ApiException;
import com.derli.security.AppUser;
import com.derli.security.CurrentUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Yapay zekâ araçlarının (claude.ai, ChatGPT, masaüstü araçları) anahtar kopyalamadan bağlanması: OAuth 2.1, yetki kodu akışı ve PKCE (S256).
 * Kullanıcı kendi Derlip hesabıyla girer, aracın ne yapabileceğini görüp onaylar; araç o kullanıcının yetkisiyle ve yalnızca MCP ucunda çalışır.
 * Araç kendini kaydeder (RFC 7591), sır verilmez. Erişim anahtarı bir saat, yenileme anahtarı 60 gün geçerlidir ve her yenilemede değişir;
 * anahtarların yalnızca özeti saklanır. Firma başına açılır (Ayarlar > API ve yapay zekâ); bağlantıyı kullanıcı ya da yönetici istediği an keser.
 */
@RestController
public class OAuth {
    static final long ACCESS_SECONDS = 3600, REFRESH_DAYS = 60, CODE_SECONDS = 300;
    private static final String LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";

    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    /** Herkese açık kayıt ve anahtar uçlarına adres başına sınır: 10 dakikada 60 istek. */
    private final Map<String, long[]> hits = new ConcurrentHashMap<>();

    OAuth(JdbcClient jdbc, CurrentUser currentUser) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
    }

    static String random(int n) {
        SecureRandom r = new SecureRandom();
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < n; i++) out.append(LETTERS.charAt(r.nextInt(LETTERS.length())));
        return out.toString();
    }

    /** İsteğin geldiği adres: firma kendi adresinden bağlanır, belgeler o adresi gösterir. */
    public static String origin(HttpServletRequest req) {
        int port = req.getServerPort();
        boolean standard = ("https".equals(req.getScheme()) && port == 443) || ("http".equals(req.getScheme()) && port == 80);
        return req.getScheme() + "://" + req.getServerName() + (standard ? "" : ":" + port);
    }

    private void limit(HttpServletRequest req) {
        long now = System.currentTimeMillis();
        long[] slot = hits.compute(com.derli.tenant.Tenants.current() + "|" + req.getRemoteAddr(), (k, v) -> v == null || now - v[0] > 600_000 ? new long[] {now, 1} : new long[] {v[0], v[1] + 1});
        if (hits.size() > 5000) hits.entrySet().removeIf(e -> now - e.getValue()[0] > 600_000);
        if (slot[1] > 60) throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Çok fazla istek; biraz sonra yeniden deneyin");
    }

    private boolean enabled() {
        return jdbc.sql("select oauth_enabled from assistant_config where id = 1").query(Boolean.class).single();
    }

    private static <T> ResponseEntity<T> open(T body) {
        return ResponseEntity.ok().header("Access-Control-Allow-Origin", "*").cacheControl(CacheControl.noStore()).body(body);
    }

    // ---- Keşif belgeleri (RFC 9728, RFC 8414)

    @GetMapping({"/.well-known/oauth-protected-resource", "/.well-known/oauth-protected-resource/api/mcp"})
    ResponseEntity<Map<String, Object>> resource(HttpServletRequest req) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("resource", origin(req) + "/api/mcp");
        out.put("authorization_servers", List.of(origin(req)));
        out.put("bearer_methods_supported", List.of("header"));
        out.put("scopes_supported", List.of("oku", "yaz"));
        out.put("resource_name", "Derlip");
        return open(out);
    }

    @GetMapping({"/.well-known/oauth-authorization-server", "/.well-known/oauth-authorization-server/api/mcp", "/.well-known/openid-configuration"})
    ResponseEntity<Map<String, Object>> server(HttpServletRequest req) {
        String o = origin(req);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("issuer", o);
        out.put("authorization_endpoint", o + "/baglan");
        out.put("token_endpoint", o + "/api/public/oauth/token");
        out.put("registration_endpoint", o + "/api/public/oauth/register");
        out.put("response_types_supported", List.of("code"));
        out.put("grant_types_supported", List.of("authorization_code", "refresh_token"));
        out.put("code_challenge_methods_supported", List.of("S256"));
        out.put("token_endpoint_auth_methods_supported", List.of("none"));
        out.put("scopes_supported", List.of("oku", "yaz"));
        return open(out);
    }

    // ---- Aracın kendini kaydetmesi

    /** Dönüş adresi https olmalıdır; yalnızca kullanıcının kendi bilgisayarında çalışan araç için yerel adres (localhost) kabul edilir. */
    static boolean validRedirect(String uri) {
        try {
            URI u = URI.create(uri);
            if (u.getHost() == null || u.getFragment() != null || u.getUserInfo() != null || uri.length() > 500) return false;
            boolean local = u.getHost().equals("localhost") || u.getHost().equals("127.0.0.1") || u.getHost().equals("[::1]");
            return "https".equals(u.getScheme()) || ("http".equals(u.getScheme()) && local);
        } catch (RuntimeException e) {
            return false;
        }
    }

    @PostMapping("/api/public/oauth/register")
    @Transactional
    @SuppressWarnings("unchecked")
    ResponseEntity<Map<String, Object>> register(HttpServletRequest req, @RequestBody Map<String, Object> in) {
        limit(req);
        if (!enabled()) return ResponseEntity.status(403).header("Access-Control-Allow-Origin", "*").body(Map.of("error", "access_denied", "error_description", "Bu firmada yapay zekâ araçlarının bağlanması açık değil"));
        List<String> uris = in.get("redirect_uris") instanceof List<?> l ? (List<String>) l.stream().map(String::valueOf).toList() : List.of();
        if (uris.isEmpty() || uris.size() > 10 || !uris.stream().allMatch(OAuth::validRedirect))
            return ResponseEntity.badRequest().header("Access-Control-Allow-Origin", "*").body(Map.of("error", "invalid_redirect_uri", "error_description", "Dönüş adresi https olmalı"));
        String name = in.get("client_name") == null ? "Yapay zekâ aracı" : String.valueOf(in.get("client_name")).replaceAll("[\\p{Cntrl}<>]", "").trim();
        if (name.isEmpty()) name = "Yapay zekâ aracı";
        if (name.length() > 120) name = name.substring(0, 120);
        // Hiç bağlantı kurmamış eski kayıtlar silinir; sayı sınırı kayıt ucunun doldurulmasını önler
        jdbc.sql("delete from oauth_client c where c.created_at < now() - interval '7 days' and not exists (select 1 from oauth_grant g where g.client_id = c.client_id)").update();
        if (jdbc.sql("select count(*) from oauth_client").query(Long.class).single() >= 300) throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Çok fazla araç kaydı var");
        String id = "dc_" + random(24);
        jdbc.sql("insert into oauth_client (client_id, name, redirect_uris) values (:c, :n, :r)").param("c", id).param("n", name).param("r", String.join("\n", uris)).update();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("client_id", id);
        out.put("client_name", name);
        out.put("redirect_uris", uris);
        out.put("grant_types", List.of("authorization_code", "refresh_token"));
        out.put("response_types", List.of("code"));
        out.put("token_endpoint_auth_method", "none");
        return ResponseEntity.status(201).header("Access-Control-Allow-Origin", "*").cacheControl(CacheControl.noStore()).body(out);
    }

    // ---- Onay ekranı (oturum açmış kullanıcı)

    public record ClientInfo(String name, String host, boolean enabled, boolean canWrite) {}
    public record Approve(@NotBlank @Size(max = 60) String clientId, @NotBlank @Size(max = 500) String redirectUri, @NotBlank @Size(min = 43, max = 128) String codeChallenge,
                          @Size(max = 500) String state, Boolean allowWrite, Boolean deny, Boolean showPersonal) {}
    public record Redirect(String url) {}

    private String client(String clientId, String redirectUri) {
        record C(String name, String uris) {}
        C c = jdbc.sql("select name, redirect_uris as uris from oauth_client where client_id = :c").param("c", clientId).query(C.class).optional()
                .orElseThrow(() -> ApiException.rule("Bu bağlantı isteği tanınmıyor; aracı yeniden bağlamayı deneyin"));
        if (!List.of(c.uris().split("\n")).contains(redirectUri)) throw ApiException.rule("Bağlantı isteğinin dönüş adresi kayıtlı adresle uyuşmuyor");
        return c.name();
    }

    /** Onay ekranının göstereceği bilgi: aracın adı ve kullanıcıyı geri göndereceği adresin sahibi. */
    @GetMapping("/api/oauth/client")
    ClientInfo info(@RequestParam String clientId, @RequestParam String redirectUri) {
        String name = client(clientId, redirectUri);
        AppUser me = currentUser.get();
        return new ClientInfo(name, URI.create(redirectUri).getHost(), enabled(), !me.isService());
    }

    @PostMapping("/api/oauth/approve")
    @Transactional
    Redirect approve(@Valid @RequestBody Approve in) {
        client(in.clientId(), in.redirectUri());
        AppUser me = currentUser.get();
        String sep = in.redirectUri().contains("?") ? "&" : "?";
        String state = in.state() == null || in.state().isBlank() ? "" : "&state=" + java.net.URLEncoder.encode(in.state(), StandardCharsets.UTF_8);
        if (Boolean.TRUE.equals(in.deny())) return new Redirect(in.redirectUri() + sep + "error=access_denied" + state);
        if (!enabled()) throw ApiException.rule("Bu firmada yapay zekâ araçlarının bağlanması açık değil; yöneticiniz Ayarlar, API ve yapay zekâ'dan açabilir");
        if (me.isService()) throw ApiException.rule("Bu hesapla bağlantı kurulamaz");
        String code = random(48);
        jdbc.sql("delete from oauth_code where expires_at < now()").update();
        jdbc.sql("insert into oauth_code (code_hash, client_id, user_id, redirect_uri, challenge, can_write, hide_personal, expires_at) values (:h, :c, :u, :r, :ch, :w, :hide, now() + make_interval(secs => :s))")
                .param("h", KeyAuth.hash(code)).param("c", in.clientId()).param("u", me.getId()).param("r", in.redirectUri()).param("ch", in.codeChallenge()).param("w", Boolean.TRUE.equals(in.allowWrite())).param("hide", !Boolean.TRUE.equals(in.showPersonal())).param("s", CODE_SECONDS).update();
        return new Redirect(in.redirectUri() + sep + "code=" + code + state);
    }

    // ---- Anahtar ucu

    private static ResponseEntity<Map<String, Object>> refuse(String error, String description) {
        return ResponseEntity.badRequest().header("Access-Control-Allow-Origin", "*").cacheControl(CacheControl.noStore()).body(Map.of("error", error, "error_description", description));
    }

    private static String challengeOf(String verifier) {
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private ResponseEntity<Map<String, Object>> issue(Long grantId, String clientId, String clientName, long userId, boolean writes, boolean hide) {
        String access = "da_" + random(40), refresh = "dr_" + random(40);
        if (grantId == null)
            jdbc.sql("insert into oauth_grant (client_id, client_name, user_id, can_write, hide_personal, access_hash, access_expires, refresh_hash, refresh_expires) values (:c, :n, :u, :w, :hide, :a, now() + make_interval(secs => :as), :r, now() + make_interval(days => :rd))")
                    .param("c", clientId).param("n", clientName).param("u", userId).param("w", writes).param("hide", hide).param("a", KeyAuth.hash(access)).param("as", ACCESS_SECONDS).param("r", KeyAuth.hash(refresh)).param("rd", (int) REFRESH_DAYS).update();
        else
            jdbc.sql("update oauth_grant set access_hash = :a, access_expires = now() + make_interval(secs => :as), refresh_hash = :r, refresh_expires = now() + make_interval(days => :rd) where id = :id")
                    .param("a", KeyAuth.hash(access)).param("as", ACCESS_SECONDS).param("r", KeyAuth.hash(refresh)).param("rd", (int) REFRESH_DAYS).param("id", grantId).update();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("access_token", access);
        out.put("token_type", "Bearer");
        out.put("expires_in", ACCESS_SECONDS);
        out.put("refresh_token", refresh);
        out.put("scope", writes ? "oku yaz" : "oku");
        return open(out);
    }

    @PostMapping(value = "/api/public/oauth/token", consumes = "application/x-www-form-urlencoded")
    @Transactional
    ResponseEntity<Map<String, Object>> token(HttpServletRequest req, @RequestParam Map<String, String> in) {
        limit(req);
        String grant = in.getOrDefault("grant_type", ""), clientId = in.getOrDefault("client_id", "");
        if (grant.equals("authorization_code")) {
            record Code(String clientId, long userId, String redirectUri, String challenge, boolean canWrite, boolean hidePersonal, boolean live) {}
            String code = in.getOrDefault("code", ""), verifier = in.getOrDefault("code_verifier", "");
            // Kod tek kullanımlıktır: okunurken silinir
            Code c = jdbc.sql("delete from oauth_code where code_hash = :h returning client_id, user_id, redirect_uri, challenge, can_write, hide_personal, expires_at > now() as live")
                    .param("h", KeyAuth.hash(code)).query(Code.class).optional().orElse(null);
            if (c == null || !c.live() || !c.clientId().equals(clientId) || !c.redirectUri().equals(in.getOrDefault("redirect_uri", "")))
                return refuse("invalid_grant", "Kod geçersiz ya da süresi dolmuş");
            if (!verifier.matches("[A-Za-z0-9._~-]{43,128}") || !MessageDigest.isEqual(challengeOf(verifier).getBytes(StandardCharsets.US_ASCII), c.challenge().getBytes(StandardCharsets.US_ASCII)))
                return refuse("invalid_grant", "Doğrulama değeri uyuşmuyor");
            String name = jdbc.sql("select name from oauth_client where client_id = :c").param("c", clientId).query(String.class).optional().orElse("Yapay zekâ aracı");
            return issue(null, clientId, name, c.userId(), c.canWrite(), c.hidePersonal());
        }
        if (grant.equals("refresh_token")) {
            record G(long id, String clientId, String clientName, long userId, boolean canWrite) {}
            G g = jdbc.sql("select id, client_id, client_name, user_id, can_write from oauth_grant where refresh_hash = :h and refresh_expires > now()")
                    .param("h", KeyAuth.hash(in.getOrDefault("refresh_token", ""))).query(G.class).optional().orElse(null);
            if (g == null || (!clientId.isEmpty() && !g.clientId().equals(clientId)) || !enabled()) return refuse("invalid_grant", "Bağlantı geçersiz ya da kesilmiş; yeniden bağlanın");
            return issue(g.id(), g.clientId(), g.clientName(), g.userId(), g.canWrite(), true);
        }
        return refuse("unsupported_grant_type", "Desteklenmeyen istek türü");
    }

    // ---- Bağlantıların yönetimi

    public record GrantRow(Long id, String client, String user, boolean canWrite, Instant createdAt, Instant lastUsedAt, boolean mine, boolean hidePersonal) {}

    private boolean admin(AppUser me) {
        return me.getRole() == AppUser.Role.ADMIN;
    }

    /** Yönetici bütün bağlantıları, diğer kullanıcı yalnızca kendisininkileri görür ve keser. */
    @GetMapping("/api/oauth/grants")
    List<GrantRow> grants() {
        AppUser me = currentUser.get();
        return jdbc.sql("select g.id, g.client_name, u.full_name, g.can_write, g.created_at, g.last_used_at, g.user_id, g.hide_personal from oauth_grant g join app_user u on u.id = g.user_id where g.refresh_expires > now() and (:all or g.user_id = :me) order by g.id desc")
                .param("all", admin(me)).param("me", me.getId())
                .query((rs, n) -> new GrantRow(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getBoolean(4), rs.getTimestamp(5).toInstant(), rs.getTimestamp(6) == null ? null : rs.getTimestamp(6).toInstant(), rs.getLong(7) == me.getId(), rs.getBoolean(8))).list();
    }

    @DeleteMapping("/api/oauth/grants/{id}")
    void revoke(@PathVariable Long id) {
        AppUser me = currentUser.get();
        if (jdbc.sql("delete from oauth_grant where id = :id and (:all or user_id = :me)").param("id", id).param("all", admin(me)).param("me", me.getId()).update() == 0) throw ApiException.notFound("Bağlantı");
    }
}
