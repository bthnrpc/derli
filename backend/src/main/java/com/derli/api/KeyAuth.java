package com.derli.api;

import com.derli.tenant.Tenants;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Dışarıya açık uçlar (/api/v1 ve /api/mcp) yalnızca anahtarla çalışır: "Authorization: Bearer dk_..." başlığı,
 * başlık gönderemeyen yapay zekâ araçları için adresin içinde anahtar (/api/mcp/k/dk_...).
 * Tarayıcı oturumu bu uçlarda geçmez (oturum çerezi kendiliğinden gittiği için sahte istek tehlikesi olurdu).
 * Anahtarın özeti saklanır; istek, anahtarın bağlantı kullanıcısı adına yürür ve oturuma yazılmaz.
 */
public class KeyAuth extends OncePerRequestFilter {
    public static final String WRITES = "derli.api.yazar", KEY_NAME = "derli.api.anahtar", HIDE = "derli.api.gizle";
    /** Dakikada bir anahtarın atabileceği istek. Sayaç bellektedir ve firma + anahtar başınadır. */
    private static final int PER_MINUTE = 120;

    private final JdbcClient jdbc;
    private final Map<String, long[]> hits = new ConcurrentHashMap<>();

    public KeyAuth(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static boolean guarded(String path) {
        return path.equals("/api/v1") || path.startsWith("/api/v1/") || path.equals("/api/mcp") || path.startsWith("/api/mcp/");
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest req) {
        return !guarded(req.getRequestURI());
    }

    private record Key(long id, String name, String username, boolean writes, boolean urlOk, boolean expired, String role, boolean hide) {}

    /** Yanlış anahtar denemeleri: bir adresten 10 dakikada 20 hatalı denemeden sonra o adres bekletilir. */
    private static final int MAX_BAD = 20;
    private static final long BAD_WINDOW = 10 * 60_000L;
    private final Map<String, long[]> bad = new ConcurrentHashMap<>();
    /** Gövde sınırı: dışarıdan gelen istek en çok 1 MB olabilir. */
    private static final long MAX_BODY = 1024 * 1024;

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
        String token = null, header = req.getHeader("Authorization"), path = req.getRequestURI();
        long now = System.currentTimeMillis(), minute = now / 60_000;
        String from = Tenants.current() + "|" + req.getRemoteAddr();
        boolean mcp = path.equals("/api/mcp") || path.startsWith("/api/mcp/");
        if (req.getContentLengthLong() > MAX_BODY) {
            fail(req, res, 413, "İstek çok büyük", false);
            return;
        }
        boolean inUrl = false;
        if (header != null && header.regionMatches(true, 0, "Bearer ", 0, 7)) token = header.substring(7).trim();
        else if (path.startsWith("/api/mcp/k/")) { token = path.substring("/api/mcp/k/".length()); inUrl = true; }
        Key key = null;
        if (token != null && token.matches("dk_[A-Za-z0-9]{40}"))
            key = jdbc.sql("""
                    select k.id, k.name, u.username, k.can_write, k.url_ok, k.expires_on is not null and k.expires_on < current_date, 'USER', k.hide_personal
                    from api_key k join app_user u on u.id = k.user_id where k.token_hash = :h and u.service
                    """).param("h", hash(token)).query((rs, n) -> new Key(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getBoolean(4), rs.getBoolean(5), rs.getBoolean(6), rs.getString(7), rs.getBoolean(8))).optional().orElse(null);
        // Kullanıcının onayıyla bağlanan yapay zekâ aracı (OAuth): yalnızca MCP ucunda, başlıkta ve o kullanıcının kendi yetkisiyle geçer
        else if (token != null && mcp && !inUrl && token.matches("da_[A-Za-z0-9]{40}"))
            key = jdbc.sql("""
                    select -g.id, g.client_name, u.username, g.can_write, false, false, u.role, g.hide_personal
                    from oauth_grant g join app_user u on u.id = g.user_id
                    where g.access_hash = :h and g.access_expires > now() and u.active and not u.service and (select oauth_enabled from assistant_config where id = 1)
                    """).param("h", hash(token)).query((rs, n) -> new Key(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getBoolean(4), rs.getBoolean(5), rs.getBoolean(6), rs.getString(7), rs.getBoolean(8))).optional().orElse(null);
        // Adresin içindeki anahtar yalnızca buna açıkça izin verilmiş ve yalnızca okuyan anahtarda geçer
        if (key == null || key.expired() || (inUrl && (!key.urlOk() || key.writes()))) {
            // Geçerli anahtar bekletilmez: aynı adresin arkasındaki başka bir bağlantının hatası çalışan bağlantıyı kesmesin
            long[] wrong = bad.get(from);
            if (wrong != null && now - wrong[0] < BAD_WINDOW && wrong[1] >= MAX_BAD) {
                res.setHeader("Retry-After", "600");
                fail(req, res, 429, "Çok fazla hatalı deneme; on dakika sonra yeniden deneyin", false);
                return;
            }
            // Anahtarsız ilk istek hatalı deneme sayılmaz: yapay zekâ araçları bağlantıyı böyle keşfeder
            if (token != null) {
                bad.compute(from, (k, v) -> v == null || now - v[0] >= BAD_WINDOW ? new long[] {now, 1} : new long[] {v[0], v[1] + 1});
                if (bad.size() > 5000) bad.entrySet().removeIf(e -> now - e.getValue()[0] >= BAD_WINDOW);
            }
            fail(req, res, 401, key != null && key.expired() ? "Bu API anahtarının süresi dolmuş" : "Geçerli bir API anahtarı gerekli", mcp);
            return;
        }
        long[] slot = hits.compute(Tenants.current() + ":" + key.id(), (k, v) -> v == null || v[0] != minute ? new long[] {minute, 1} : new long[] {minute, v[1] + 1});
        if (hits.size() > 5000) hits.entrySet().removeIf(e -> e.getValue()[0] != minute);
        if (slot[1] > PER_MINUTE) {
            res.setHeader("Retry-After", "60");
            fail(req, res, 429, "Çok fazla istek; bir dakika sonra yeniden deneyin", false);
            return;
        }
        if (key.id() > 0) jdbc.sql("update api_key set last_used_at = now() where id = :id and (last_used_at is null or last_used_at < now() - interval '1 minute')").param("id", key.id()).update();
        else jdbc.sql("update oauth_grant set last_used_at = now() where id = :id and (last_used_at is null or last_used_at < now() - interval '1 minute')").param("id", -key.id()).update();
        SecurityContext ctx = SecurityContextHolder.createEmptyContext();
        ctx.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(key.username(), null, List.of(new SimpleGrantedAuthority("ROLE_" + key.role()))));
        SecurityContextHolder.setContext(ctx);
        req.setAttribute(WRITES, key.writes());
        req.setAttribute(HIDE, key.hide());
        req.setAttribute(KEY_NAME, key.name());
        try {
            chain.doFilter(req, res);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    /** MCP ucunda 401, aracın nasıl bağlanacağını bulacağı belgeyi de gösterir (RFC 9728). */
    private static void fail(HttpServletRequest req, HttpServletResponse res, int status, String message, boolean discover) throws IOException {
        res.setStatus(status);
        if (status == 401) res.setHeader("WWW-Authenticate", discover ? "Bearer resource_metadata=\"" + OAuth.origin(req) + "/.well-known/oauth-protected-resource\"" : "Bearer");
        res.setContentType("application/json; charset=utf-8");
        res.getWriter().write("{\"message\":\"" + message + "\"}");
    }
}
