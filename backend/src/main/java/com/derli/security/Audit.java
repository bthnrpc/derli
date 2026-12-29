package com.derli.security;

import com.derli.common.Paging;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Denetim kaydı: kim ne zaman girdi, kim hangi yönetim işlemini yaptı. İki kaynaktan beslenir:
 * (1) giriş, şifre, iki adımlı giriş, dışa aktarım gibi adımlar {@link #log} ile elle yazılır;
 * (2) yöneticiye özel uçlardaki ({@link #AREAS}) her değişiklik istek bitince kendiliğinden yazılır, yeni bir yönetim ucu
 * bu listedeki bir adresin altındaysa ayrıca kod istemez. Yeni bir yönetim bölümü açılırsa adresi AREAS'a eklenir.
 * Kayıtların kendi geçmişi (fatura kesildi, durum değişti) ayrı tablolardadır ve aynı ekranın ikinci sekmesinde okunur.
 * Denetim kaydı ekrandan silinmez ve değiştirilmez.
 */
@RestController
public class Audit implements HandlerInterceptor {
    private final JdbcClient jdbc;

    Audit(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Adres başı ve ekranda görünen adı; uzun adres önce yazılır. */
    private static final Map<String, String> AREAS = new LinkedHashMap<>();
    static {
        AREAS.put("/api/users", "Kullanıcılar");
        AREAS.put("/api/roles", "Roller ve yetkiler");
        AREAS.put("/api/org", "Şirket ve şubeler");
        AREAS.put("/api/settings", "Ayarlar");
        AREAS.put("/api/definitions", "Tanım listeleri");
        AREAS.put("/api/modules", "Uygulamalar");
        AREAS.put("/api/features", "Ek özellikler");
        AREAS.put("/api/automation", "Otomasyon kuralları");
        AREAS.put("/api/keys", "Bağlantı anahtarları");
        AREAS.put("/api/assistant/config", "Yapay zekâ ayarları");
        AREAS.put("/api/einvoice/config", "e-Fatura bağlantısı");
        AREAS.put("/api/channels/connections", "Satış kanalı bağlantıları");
        AREAS.put("/api/google", "Google İşletme Profili");
        AREAS.put("/api/requests/rules", "Onay zinciri");
        AREAS.put("/api/mail/settings", "E-posta hesabı");
        AREAS.put("/api/firms", "Firma yönetimi");
        AREAS.put("/api/recruit/notice", "İşe alım ayarları");
    }

    public record Event(Long id, Instant at, String user, String kind, String detail, String ip) {}
    public record Change(Instant at, String user, String record, String message) {}

    /** Oturumdaki kullanıcı adına yazar. */
    public void log(String kind, String detail) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        logAs(auth == null ? "" : auth.getName(), kind, detail);
    }

    /** Oturum açılmadan önceki adımlar (hatalı giriş) için: kullanıcı adı elle verilir. */
    public void logAs(String user, String kind, String detail) {
        String ip = null;
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes a) ip = a.getRequest().getRemoteAddr();
        String who = user == null || user.isBlank() ? "(bilinmiyor)" : user.trim();
        jdbc.sql("insert into audit_event (user_name, kind, detail, ip) values (:u, :k, :d, :i)").param("u", who.length() > 120 ? who.substring(0, 120) : who).param("k", kind)
                .param("d", detail == null ? null : detail.length() > 300 ? detail.substring(0, 300) : detail, java.sql.Types.VARCHAR).param("i", ip, java.sql.Types.VARCHAR).update();
    }

    @Override
    public void afterCompletion(HttpServletRequest req, HttpServletResponse res, Object handler, Exception ex) {
        String method = req.getMethod();
        if (method.equals("GET") || method.equals("HEAD") || method.equals("OPTIONS") || res.getStatus() >= 400 || ex != null) return;
        String path = req.getRequestURI();
        for (var e : AREAS.entrySet()) {
            if (!path.equals(e.getKey()) && !path.startsWith(e.getKey() + "/")) continue;
            // Yalnız deneme yapan uçlar (bağlantıyı dene, önizle) değişiklik değildir
            if (path.endsWith("/test") || path.endsWith("/preview")) return;
            try {
                log("Yönetim", e.getValue() + ": " + (method.equals("DELETE") ? "silindi" : method.equals("POST") ? "eklendi ya da çalıştırıldı" : "değiştirildi"));
            } catch (RuntimeException ignored) {
                // Denetim kaydı yazılamadı diye bitmiş iş hata vermez
            }
            return;
        }
    }

    /** Girişler ve yönetim işlemleri. kind: Giriş, Hatalı giriş, Yönetim, Güvenlik, Dışa aktarım. */
    @GetMapping("/api/audit/page")
    Paging.Page<Event> page(@RequestParam(required = false) String q, @RequestParam(required = false) String kind, @RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to,
                            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        Paging.Where w = new Paging.Where().when(kind, "kind = :kind", "kind").when(from, "at >= cast(:from as date)", "from").when(to, "at < cast(:to as date) + 1", "to");
        if (q != null && !q.isBlank()) w.and("user_name ilike '%' || :q || '%' or detail ilike '%' || :q || '%' or ip like :q || '%'", "q", q.trim());
        List<Event> rows = w.bind(jdbc.sql("select id, at, user_name, kind, detail, ip from audit_event" + w.sql() + " order by id desc limit :l offset :o")).param("l", Paging.size(size)).param("o", Paging.offset(page, size))
                .query((rs, n) -> new Event(rs.getLong(1), rs.getTimestamp(2).toInstant(), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6))).list();
        long total = w.bind(jdbc.sql("select count(*) from audit_event" + w.sql())).query(Long.class).single();
        Map<String, Object> facets = new LinkedHashMap<>();
        if (Paging.first(page)) {
            Map<String, Long> kinds = new LinkedHashMap<>();
            jdbc.sql("select kind, count(*) from audit_event group by kind order by 2 desc").query((rs, n) -> kinds.put(rs.getString(1), rs.getLong(2))).list();
            facets.put("kinds", kinds);
        }
        return new Paging.Page<>(rows, total, facets);
    }

    private static final String CHANGES = """
            (select at, by_user, entity, entity_id, message from activity
             union all select at, by_user, 'TICKET', ticket_id, message from ticket_event
             union all select at, by_user, 'TASK', task_id, message from task_event) x""";

    /** Kayıtlarda yapılan değişiklikler: bütün kayıtların geçmişi tek listede. */
    @GetMapping("/api/audit/changes")
    Paging.Page<Change> changes(@RequestParam(required = false) String q, @RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to,
                                @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        Paging.Where w = new Paging.Where().when(from, "at >= cast(:from as date)", "from").when(to, "at < cast(:to as date) + 1", "to");
        if (q != null && !q.isBlank()) w.and("by_user ilike '%' || :q || '%' or message ilike '%' || :q || '%'", "q", q.trim());
        List<Change> rows = w.bind(jdbc.sql("select at, by_user, entity, entity_id, message from " + CHANGES + w.sql() + " order by at desc limit :l offset :o")).param("l", Paging.size(size)).param("o", Paging.offset(page, size))
                .query((rs, n) -> new Change(rs.getTimestamp(1).toInstant(), rs.getString(2), NAMES.getOrDefault(rs.getString(3), "Kayıt") + " " + rs.getLong(4), rs.getString(5))).list();
        long total = w.bind(jdbc.sql("select count(*) from " + CHANGES + w.sql())).query(Long.class).single();
        return new Paging.Page<>(rows, total, Map.of());
    }

    /** Geçmiş tablosundaki kayıt türünün ekrandaki adı; listede olmayan tür "Kayıt" diye yazılır. */
    private static final Map<String, String> NAMES = Map.ofEntries(Map.entry("TICKET", "Servis kaydı"), Map.entry("TASK", "İş"), Map.entry("CUSTOMER", "Müşteri"), Map.entry("INVOICE", "Fatura"), Map.entry("SALE", "Satış"),
            Map.entry("PURCHASE", "Alış"), Map.entry("CONTRACT", "Sözleşme"), Map.entry("DEVICE", "Cihaz"), Map.entry("CHEQUE", "Çek ve senet"), Map.entry("PAYMENT", "Tahsilat"), Map.entry("PRODUCT", "Ürün"),
            Map.entry("SUPPLIER", "Tedarikçi"), Map.entry("REQUEST", "Talep"), Map.entry("LEAD", "Fırsat"), Map.entry("PORDER", "Satınalma siparişi"), Map.entry("SUB", "Abonelik"), Map.entry("HELP", "Destek talebi"), Map.entry("MO", "Üretim emri"), Map.entry("RENTAL", "Kiralama"),
            Map.entry("BUDGET", "Bütçe"), Map.entry("PROJECT", "Proje"), Map.entry("ASSET", "Demirbaş"), Map.entry("BOM", "Reçete"), Map.entry("ARTICLE", "Bilgi defteri yazısı"), Map.entry("PERSON", "Çalışan"), Map.entry("OPENING", "Pozisyon"), Map.entry("CANDIDATE", "Aday"), Map.entry("REVIEW", "Değerlendirme"));
}
