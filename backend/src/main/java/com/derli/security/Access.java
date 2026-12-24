package com.derli.security;

import com.derli.common.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Rol başına alan yetkisi: görmez, görür, düzenler. Adres hangi alana aitse o alanın düzeyi aranır;
 * okuma (GET) için "görür", diğer her şey için "düzenler" gerekir.
 * Rolün türü üst sınırdır: teknisyen türündeki role finans açılamaz. Rolü atanmamış kullanıcı türünün hazır yetkisini alır.
 */
@Component
@RequiredArgsConstructor
public class Access implements HandlerInterceptor {
    /** FULL: düzenlemenin üstüne silme ve iptal. */
    public enum Level { NONE, READ, WRITE, FULL }

    public static final String MUSTERI = "musteri", SERVIS = "servis", STOK = "stok", SATIS = "satis", SATINALMA = "satinalma", FINANS = "finans", PROJE = "proje", IK = "ik";
    public static final List<String> AREAS = List.of(MUSTERI, SERVIS, STOK, SATIS, SATINALMA, FINANS, PROJE, IK);
    private static final Map<String, String> PATHS = Map.ofEntries(
            Map.entry("/api/customers", MUSTERI),
            Map.entry("/api/tickets", SERVIS), Map.entry("/api/devices", SERVIS), Map.entry("/api/contracts", SERVIS),
            Map.entry("/api/products", STOK),
            Map.entry("/api/invoices", SATIS), Map.entry("/api/sales", SATIS), Map.entry("/api/purchases", SATINALMA), Map.entry("/api/suppliers", SATINALMA), Map.entry("/api/budgets", SATINALMA), Map.entry("/api/assets", SATINALMA), Map.entry("/api/partners", SATINALMA), Map.entry("/api/price-lists", SATIS), Map.entry("/api/leads", MUSTERI), Map.entry("/api/help", MUSTERI),
            Map.entry("/api/subscriptions", SATIS), Map.entry("/api/rentals", SATIS), Map.entry("/api/pos", SATIS), Map.entry("/api/einvoice", SATIS),
            Map.entry("/api/finance", FINANS), Map.entry("/api/cheques", FINANS), Map.entry("/api/reports", FINANS), Map.entry("/api/accounting", FINANS),
            Map.entry("/api/projects", PROJE), Map.entry("/api/tasks", PROJE), Map.entry("/api/plans", PROJE), Map.entry("/api/details", PROJE), Map.entry("/api/templates", PROJE), Map.entry("/api/jira", PROJE),
            Map.entry("/api/staff", IK), Map.entry("/api/hr", IK), Map.entry("/api/departments", IK));
    /** Çalışan ve ekip listesini proje planı da okur; yalnızca değiştirmek insan kaynakları yetkisi ister. */
    private static final List<String> WRITE_ONLY = List.of("/api/people", "/api/teams");

    private final JdbcClient jdbc;
    private final CurrentUser currentUser;

    /** Türün izin verdiği en geniş yetki. */
    public static Map<String, Level> defaults(AppUser.Role kind) {
        Map<String, Level> out = new LinkedHashMap<>();
        for (String a : AREAS) {
            boolean ok = switch (kind) {
                case ADMIN, OFFICE -> true;
                case TECHNICIAN -> a.equals(SERVIS) || a.equals(PROJE) || a.equals(IK);
                case MEMBER -> a.equals(PROJE) || a.equals(IK);
            };
            out.put(a, ok ? Level.FULL : Level.NONE);
        }
        return out;
    }

    /** Rolün yetkileri istek başına bir kez okunur; aynı istekte birden çok denetim aynı sonucu kullanır. */
    @SuppressWarnings("unchecked")
    public Map<String, Level> of(AppUser u) {
        var req = org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
        String key = "derli.yetki." + u.getId();
        if (req != null && req.getAttribute(key, org.springframework.web.context.request.RequestAttributes.SCOPE_REQUEST) instanceof Map<?, ?> cached) return (Map<String, Level>) cached;
        Map<String, Level> out = read(u);
        if (req != null) req.setAttribute(key, out, org.springframework.web.context.request.RequestAttributes.SCOPE_REQUEST);
        return out;
    }

    private Map<String, Level> read(AppUser u) {
        Map<String, Level> top = defaults(u.getRole());
        if (u.getRole() == AppUser.Role.ADMIN || u.getAccessRoleId() == null) return top;
        Map<String, Level> saved = new LinkedHashMap<>();
        jdbc.sql("select area, level from access_role_area where role_id = :r").param("r", u.getAccessRoleId())
                .query((rs, i) -> saved.put(rs.getString(1), Level.valueOf(rs.getString(2)))).list();
        top.replaceAll((a, max) -> max == Level.NONE ? Level.NONE : saved.getOrDefault(a, Level.NONE));
        return top;
    }

    public boolean can(String area) {
        return of(currentUser.get()).get(area) != Level.NONE;
    }

    @Override
    public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) {
        String path = req.getRequestURI();
        boolean read = req.getMethod().equals("GET") || req.getMethod().equals("HEAD") || req.getMethod().equals("OPTIONS");
        String area = null;
        for (var e : PATHS.entrySet()) if (path.equals(e.getKey()) || path.startsWith(e.getKey() + "/")) area = e.getValue();
        if (area == null && !read && WRITE_ONLY.stream().anyMatch(p -> path.equals(p) || path.startsWith(p + "/"))) area = IK;
        if (area == null) return true;
        Level have = of(currentUser.get()).get(area);
        if (have == Level.NONE) throw new ApiException(HttpStatus.FORBIDDEN, "Bu bölümü görme yetkiniz yok");
        if (!read && have == Level.READ) throw new ApiException(HttpStatus.FORBIDDEN, "Bu bölümde yalnızca görme yetkiniz var, değişiklik yapamazsınız");
        boolean removes = req.getMethod().equals("DELETE") || path.endsWith("/cancel");
        if (removes && have != Level.FULL) throw new ApiException(HttpStatus.FORBIDDEN, "Bu bölümde silme ve iptal yetkiniz yok");
        return true;
    }
}
