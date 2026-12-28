package com.derli.tenant;

import com.derli.common.ApiException;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionListener;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import javax.sql.DataSource;
import lombok.extern.slf4j.Slf4j;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Firma başına ayrı veritabanı (kullanıcı kararı, 19 Aralık 2026). Kapalıyken (varsayılan, on-prem) bir kurulum tek firmadır ve hiçbir şey değişmez.
 * Açıkken: ayarlardaki veritabanı "ana" veritabanıdır (firma listesi oradadır ve ana alan adına o hizmet eder);
 * istek "firma.alanadi" adresine gelince o firmanın veritabanına yönlenir. Kod ve şema bütün firmalarda aynıdır,
 * bu yüzden bir firmayı buluttan kendi sunucusuna taşımak veritabanını yedekleyip yüklemekten ibarettir.
 */
@Slf4j
@Configuration
public class Tenants {
    /** Oturumun hangi firmada açıldığı; başka firmanın adresinde kullanılamaz. Ana alan adı için boş metin. */
    static final String SESSION_KEY = "derli.tenant";
    private static final ThreadLocal<String> CURRENT = new ThreadLocal<>();
    private static final Set<String> RESERVED = Set.of("www", "api", "app", "admin", "mail", "kontrol", "derli", "destek", "kayit");

    @Value("${derli.tenancy.enabled}") private boolean enabled;
    @Value("${derli.tenancy.domain}") private String domain;
    @Value("${derli.tenancy.trial-days}") private int trialDays;
    /** Firma durumu her istekte sorulmasın diye kısa süre saklanır; yönetim ekranı değiştirince silinir. Veri değil, yalnızca "açık mı, süresi doldu mu". */
    private final Map<String, State> states = new ConcurrentHashMap<>();

    private HikariDataSource base;
    private String url, username, password;
    private final Map<String, HikariDataSource> pools = new ConcurrentHashMap<>();
    private final Map<String, String> dbNames = new ConcurrentHashMap<>();

    public boolean enabled() {
        return enabled;
    }

    public String domain() {
        return domain;
    }

    /** İstek dışında (zamanlanmış iş) bir firmanın veritabanına geçer; iş bitince leave çağrılır. slug null ise ana veritabanı. Yalnızca Background kullanır. */
    static void enter(String slug) {
        if (slug == null) CURRENT.remove(); else CURRENT.set(slug);
    }

    static void leave() {
        CURRENT.remove();
    }

    /** O anki isteğin firması; ana alan adında ya da çok firmalı kullanım kapalıyken null. */
    public static String current() {
        return CURRENT.get();
    }

    @Bean
    @Primary
    DataSource dataSource(DataSourceProperties properties, org.springframework.beans.factory.ObjectProvider<org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails> details) {
        // Bağlantı bilgisi varsa oradan alınır (testlerde geçici veritabanı böyle gelir), yoksa ayarlardan
        var d = details.getIfAvailable();
        url = d != null ? d.getJdbcUrl() : properties.determineUrl();
        username = d != null ? d.getUsername() : properties.determineUsername();
        password = d != null ? d.getPassword() : properties.determinePassword();
        base = new HikariDataSource();
        base.setJdbcUrl(url);
        base.setUsername(username);
        base.setPassword(password);
        base.setPoolName("derli-ana");
        if (!enabled) return base;
        AbstractRoutingDataSource router = new AbstractRoutingDataSource() {
            @Override
            protected Object determineCurrentLookupKey() {
                return CURRENT.get();
            }

            @Override
            protected DataSource determineTargetDataSource() {
                String slug = CURRENT.get();
                return slug == null ? base : pool(slug);
            }
        };
        router.setTargetDataSources(Map.of());
        router.setDefaultTargetDataSource(base);
        return router;
    }

    /** Firmanın bağlantı havuzu; ilk istekte açılır. Havuz küçüktür, çünkü firma sayısı kadar havuz olur. */
    private HikariDataSource pool(String slug) {
        return pools.computeIfAbsent(slug, s -> {
            String db = dbName(s);
            if (db == null) throw new IllegalStateException("Firma bulunamadı: " + s);
            return open(db, "derli-" + s);
        });
    }

    private HikariDataSource open(String db, String poolName) {
        HikariDataSource ds = new HikariDataSource();
        ds.setJdbcUrl(url.replaceFirst("/[^/?]+(\\?.*)?$", "/" + db + "$1"));
        ds.setUsername(username);
        ds.setPassword(password);
        ds.setMaximumPoolSize(5);
        ds.setMinimumIdle(0);
        ds.setIdleTimeout(120_000);
        ds.setPoolName(poolName);
        return ds;
    }

    /** status: TRIAL, PAID, CLOSED. Denemenin günü geçtiyse firma yalnız okunur olur (expired). */
    public record Firm(String slug, String name, boolean active, String pack, List<String> paidModules, String status, java.time.LocalDate trialUntil, boolean expired,
                       String contactName, String email, String phone, java.time.Instant createdAt, java.time.Instant lastSeenAt, String note, Integer aiDaily, Integer userLimit) {}
    /** İstekteki firmanın durumu. daysLeft: denemede kalan gün (bugün dahil); deneme değilse null. */
    public record State(String status, java.time.LocalDate trialUntil, long fetchedAt, Integer aiDaily, Integer userLimit) {
        public boolean expired() {
            return "TRIAL".equals(status) && trialUntil != null && trialUntil.isBefore(java.time.LocalDate.now());
        }

        public Long daysLeft() {
            return "TRIAL".equals(status) && trialUntil != null ? Math.max(0, java.time.temporal.ChronoUnit.DAYS.between(java.time.LocalDate.now(), trialUntil) + 1) : null;
        }
    }

    public int trialDays() {
        return trialDays;
    }

    /** Ana veritabanı: firma listesi, bekleyen kayıtlar ve platformun kendi e-posta ayarı buradadır. İşlem içinde bile firmanınkine değil buna gider. */
    public DataSource base() {
        return base;
    }

    /** Firmanın dosya klasörü: ana kurulum kökte, her firma kendi alt klasöründe durur (yedek ve silme firma firma yapılabilsin diye). */
    public static java.nio.file.Path files(java.nio.file.Path root) {
        String slug = CURRENT.get();
        return slug == null ? root : root.resolve("firmalar").resolve(slug);
    }

    /** İşi ana kurulumun bağlamında çalıştırır (dosya klasörü ve şifre anahtarı ana kurulumunki olur), sonra isteğin firmasına döner. */
    public static <T> T onBase(java.util.function.Supplier<T> work) {
        String slug = CURRENT.get();
        CURRENT.remove();
        try {
            return work.get();
        } finally {
            if (slug != null) CURRENT.set(slug);
        }
    }

    /** İstekteki firmanın durumu; ana adreste ya da çok firmalı kullanım kapalıyken null. */
    public State state() {
        String slug = current();
        return slug == null ? null : state(slug);
    }

    private State state(String slug) {
        State known = states.get(slug);
        if (known != null && System.currentTimeMillis() - known.fetchedAt() < 30_000) return known;
        try (Connection c = base.getConnection(); PreparedStatement q = c.prepareStatement("select status, trial_until, ai_daily, user_limit from tenant where slug = ?")) {
            q.setString(1, slug);
            try (ResultSet rs = q.executeQuery()) {
                State st = rs.next() ? new State(rs.getString(1), rs.getObject(2, java.time.LocalDate.class), System.currentTimeMillis(), rs.getObject(3, Integer.class), rs.getObject(4, Integer.class)) : new State("CLOSED", null, System.currentTimeMillis(), null, null);
                states.put(slug, st);
                return st;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Firma listesi okunamadı", e);
        }
    }

    /** Firmaya girildiğini işaretler (yönetim ekranındaki "son giriş"). */
    public void seen() {
        String slug = current();
        if (slug == null) return;
        try (Connection c = base.getConnection(); PreparedStatement q = c.prepareStatement("update tenant set last_seen_at = now() where slug = ?")) {
            q.setString(1, slug);
            q.executeUpdate();
        } catch (SQLException e) {
            log.warn("Son giriş yazılamadı: {}", e.getMessage());
        }
    }

    /** Yönetim: durum, deneme bitişi ve not. CLOSED firmanın adresi çalışmaz; verisi durur, yeniden açılabilir. */
    public void manage(String slug, String status, java.time.LocalDate trialUntil, String note, Integer aiDaily, Integer userLimit) {
        try (Connection c = base.getConnection(); PreparedStatement q = c.prepareStatement("update tenant set status = ?, active = ?, trial_until = ?, note = ?, ai_daily = ?, user_limit = ? where slug = ?")) {
            q.setString(1, status);
            q.setBoolean(2, !status.equals("CLOSED"));
            q.setObject(3, status.equals("TRIAL") ? trialUntil : null);
            q.setString(4, note == null || note.isBlank() ? null : note.trim());
            q.setObject(5, aiDaily, java.sql.Types.INTEGER);
            q.setObject(6, userLimit, java.sql.Types.INTEGER);
            q.setString(7, slug);
            if (q.executeUpdate() == 0) throw ApiException.notFound("Firma");
        } catch (SQLException e) {
            throw new IllegalStateException("Firma güncellenemedi", e);
        }
        forget(slug);
    }

    private void forget(String slug) {
        states.remove(slug);
        dbNames.remove(slug);
        HikariDataSource pool = pools.remove(slug);
        if (pool != null) pool.close();
    }

    /**
     * Firmayı kalıcı olarak siler: veritabanı düşürülür, firma listeden çıkar. Yalnızca kapatılmış firma silinir. Geri alınamaz;
     * dosya klasörünü çağıran siler. Döner: silinen veritabanının adı.
     */
    public String destroy(String slug) {
        String db;
        try (Connection c = base.getConnection(); PreparedStatement q = c.prepareStatement("select db_name, status from tenant where slug = ?")) {
            q.setString(1, slug);
            try (ResultSet rs = q.executeQuery()) {
                if (!rs.next()) throw ApiException.notFound("Firma");
                if (!"CLOSED".equals(rs.getString(2))) throw ApiException.rule("Önce firmayı kapatın; yalnızca kapalı firma silinir");
                db = rs.getString(1);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Firma listesi okunamadı", e);
        }
        forget(slug);
        if (!db.matches("derli_t_[a-z0-9_]{3,40}")) throw new IllegalStateException("Beklenmeyen veritabanı adı");
        try (Connection c = base.getConnection(); Statement q = c.createStatement()) {
            q.execute("drop database if exists \"" + db + "\" with (force)");
            try (PreparedStatement d = c.prepareStatement("delete from tenant where slug = ?")) {
                d.setString(1, slug);
                d.executeUpdate();
            }
        } catch (SQLException e) {
            log.error("Firma silinemedi: {}", e.getMessage());
            throw ApiException.rule("Firma silinemedi: veritabanı kullanımda olabilir, biraz sonra yeniden deneyin");
        }
        log.info("Firma silindi: {}", slug);
        return db;
    }

    /** Firmanın veritabanında tek sorgu çalıştırır (yönetim ekranındaki sayılar için); firma kapalıysa da çalışır. */
    public <T> T inFirm(String slug, java.util.function.Function<org.springframework.jdbc.core.simple.JdbcClient, T> work) {
        String db;
        try (Connection c = base.getConnection(); PreparedStatement q = c.prepareStatement("select db_name from tenant where slug = ?")) {
            q.setString(1, slug);
            try (ResultSet rs = q.executeQuery()) {
                if (!rs.next()) throw ApiException.notFound("Firma");
                db = rs.getString(1);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Firma listesi okunamadı", e);
        }
        HikariDataSource live = pools.get(slug);
        if (live != null) return work.apply(org.springframework.jdbc.core.simple.JdbcClient.create(live));
        try (HikariDataSource once = open(db, "derli-bakis-" + slug)) {
            return work.apply(org.springframework.jdbc.core.simple.JdbcClient.create(once));
        }
    }

    private static List<String> split(String s) {
        return s == null || s.isBlank() ? List.of() : List.of(s.split(","));
    }

    /** İstekteki firmanın anlaşmasındaki ücretli modüller (ana veritabanındaki firma satırından). */
    public Set<String> paidModules() {
        String slug = current();
        if (slug == null) return Set.of();
        try (Connection c = base.getConnection(); PreparedStatement q = c.prepareStatement("select paid_modules from tenant where slug = ?")) {
            q.setString(1, slug);
            try (ResultSet rs = q.executeQuery()) {
                return rs.next() ? Set.copyOf(split(rs.getString(1))) : Set.of();
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Firma listesi okunamadı", e);
        }
    }

    public List<Firm> firms() {
        List<Firm> out = new ArrayList<>();
        try (Connection c = base.getConnection(); Statement q = c.createStatement(); ResultSet rs = q.executeQuery("select slug, name, active, pack, paid_modules, status, trial_until, contact_name, email, phone, created_at, last_seen_at, note, ai_daily, user_limit from tenant order by created_at desc")) {
            while (rs.next()) {
                java.time.LocalDate until = rs.getObject(7, java.time.LocalDate.class);
                out.add(new Firm(rs.getString(1), rs.getString(2), rs.getBoolean(3), rs.getString(4), split(rs.getString(5)), rs.getString(6), until,
                        "TRIAL".equals(rs.getString(6)) && until != null && until.isBefore(java.time.LocalDate.now()), rs.getString(8), rs.getString(9), rs.getString(10),
                        rs.getTimestamp(11) == null ? null : rs.getTimestamp(11).toInstant(), rs.getTimestamp(12) == null ? null : rs.getTimestamp(12).toInstant(), rs.getString(13), rs.getObject(14, Integer.class), rs.getObject(15, Integer.class)));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Firma listesi okunamadı", e);
        }
        return out;
    }

    /** Firmanın anlaşmasındaki ücretli modülleri belirler. Anlaşmadan çıkan modül firmada kendiliğinden kapanır, verisi durur. */
    public void license(String slug, java.util.Collection<String> modules) {
        try (Connection c = base.getConnection(); PreparedStatement q = c.prepareStatement("update tenant set paid_modules = ? where slug = ?")) {
            q.setString(1, String.join(",", modules));
            q.setString(2, slug);
            if (q.executeUpdate() == 0) throw ApiException.notFound("Firma");
        } catch (SQLException e) {
            throw new IllegalStateException("Firma güncellenemedi", e);
        }
    }

    /** Firmanın veritabanı adı; yoksa ya da kapatılmışsa null. */
    String dbName(String slug) {
        String known = dbNames.get(slug);
        if (known != null) return known;
        try (Connection c = base.getConnection(); PreparedStatement q = c.prepareStatement("select db_name from tenant where slug = ? and active")) {
            q.setString(1, slug);
            try (ResultSet rs = q.executeQuery()) {
                if (!rs.next()) return null;
                dbNames.put(slug, rs.getString(1));
                return rs.getString(1);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Firma listesi okunamadı", e);
        }
    }

    /** Sürüm yükseltilince bütün firma veritabanları da güncellenir. Ana veritabanını Spring Boot açılışta günceller. */
    @Bean
    @Order(0)
    ApplicationRunner migrateTenants() {
        return (ApplicationArguments args) -> {
            if (!enabled) return;
            List<String[]> all = new ArrayList<>();
            try (Connection c = base.getConnection(); Statement q = c.createStatement(); ResultSet rs = q.executeQuery("select slug, db_name from tenant where active order by id")) {
                while (rs.next()) all.add(new String[] {rs.getString(1), rs.getString(2)});
            }
            for (String[] t : all) {
                try {
                    Flyway.configure().dataSource(pool(t[0])).locations("classpath:db/migration").load().migrate();
                } catch (RuntimeException e) {
                    log.error("Firma veritabanı güncellenemedi: {} ({})", t[0], e.getMessage());
                }
            }
            if (!all.isEmpty()) log.info("{} firma veritabanı güncel", all.size());
        };
    }

    /**
     * Yeni firma: veritabanını açar, şemayı kurar, ilk yöneticiyi ve firma adını yazar, firmayı listeye ekler.
     * Yarıda kalırsa açılan veritabanı silinir. Veritabanı kullanıcısının CREATEDB yetkisi olmalıdır.
     */
    public void create(String slug, String name, String adminUser, String adminName, String passwordHash) {
        create(slug, name, adminUser, adminName, passwordHash, null, Map.of(), List.of());
    }

    /** Hazır tanımı ekler; aynı türde aynı adlı tanım varsa dokunmaz. Sıra: tür, ad, davranış, tür, tür, ad. */
    public static final String SEED = """
            insert into definition (kind, name, behavior, sort, active)
            select ?, ?, ?, coalesce((select max(sort) from definition where kind = ?), 0) + 1, true
            where not exists (select 1 from definition where kind = ? and lower(name) = lower(?))
            """;

    /** pack: kayıtta seçilen sektör paketi. moduleChoice: firmanın veritabanına yazılacak modül seçimi (boşsa izinli her modül açıktır). seeds: paketin hazır tanımları. */
    public void create(String slug, String name, String adminUser, String adminName, String passwordHash, String pack, Map<String, Boolean> moduleChoice, List<String[]> seeds) {
        create(slug, name, adminUser, adminName, passwordHash, pack, moduleChoice, seeds, null, null, false);
    }

    /** email, phone: kaydı yapanın iletişimi (yönetim ekranı ve şifre sıfırlama için). trial: deneme olarak açılır, süre derli.tenancy.trial-days kadardır. */
    public void create(String slug, String name, String adminUser, String adminName, String passwordHash, String pack, Map<String, Boolean> moduleChoice, List<String[]> seeds,
                       String email, String phone, boolean trial) {
        if (!enabled) throw ApiException.notFound("Sayfa");
        if (!slug.matches("[a-z][a-z0-9-]{2,39}") || RESERVED.contains(slug)) throw ApiException.rule("Adres 3-40 harf olmalı; küçük harf, rakam ve tire kullanın, harfle başlayın");
        if (dbName(slug) != null) throw ApiException.rule("Bu adres alınmış, başka bir ad seçin");
        String db = "derli_t_" + slug.replace('-', '_');
        try (Connection c = base.getConnection(); Statement q = c.createStatement()) {
            try (PreparedStatement taken = c.prepareStatement("select 1 from tenant where slug = ? or db_name = ? union all select 1 from pg_database where datname = ?")) {
                taken.setString(1, slug);
                taken.setString(2, db);
                taken.setString(3, db);
                if (taken.executeQuery().next()) throw ApiException.rule("Bu adres alınmış, başka bir ad seçin");
            }
            // Ad yukarıdaki kalıpla sınırlandığı için tırnak içinde güvenle yazılır
            q.execute("create database \"" + db + "\"");
        } catch (SQLException e) {
            log.error("Firma veritabanı açılamadı: {}", e.getMessage());
            throw ApiException.rule("Firma açılamadı. Veritabanı kullanıcısının veritabanı açma yetkisi olmalı");
        }
        HikariDataSource ds = open(db, "derli-" + slug);
        try {
            Flyway.configure().dataSource(ds).locations("classpath:db/migration").load().migrate();
            try (Connection c = ds.getConnection()) {
                try (PreparedStatement u = c.prepareStatement("insert into app_user (username, password_hash, full_name, role, active, access_role_id, email) values (?, ?, ?, 'ADMIN', true, (select id from access_role where built_in and kind = 'ADMIN'), ?)")) {
                    u.setString(1, adminUser);
                    u.setString(2, passwordHash);
                    u.setString(3, adminName);
                    u.setString(4, email);
                    u.executeUpdate();
                }
                try (PreparedStatement s = c.prepareStatement("insert into app_settings (id, company_name) values (1, ?) on conflict (id) do update set company_name = excluded.company_name")) {
                    s.setString(1, name);
                    s.executeUpdate();
                }
                try (PreparedStatement s = c.prepareStatement("update company set name = ?")) {
                    s.setString(1, name);
                    s.executeUpdate();
                }
                try (PreparedStatement s = c.prepareStatement("insert into module_choice (key, open) values (?, ?) on conflict (key) do update set open = excluded.open")) {
                    for (var e : moduleChoice.entrySet()) {
                        s.setString(1, e.getKey());
                        s.setBoolean(2, e.getValue());
                        s.executeUpdate();
                    }
                }
                try (PreparedStatement s = c.prepareStatement(SEED)) {
                    for (String[] d : seeds) {
                        int n = 0;
                        for (String v : new String[] {d[0], d[1], d[2], d[0], d[0], d[1]}) s.setString(++n, v);
                        s.executeUpdate();
                    }
                }
            }
            try (Connection c = base.getConnection(); PreparedStatement t = c.prepareStatement("insert into tenant (slug, name, db_name, pack, status, trial_until, contact_name, email, phone) values (?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                t.setString(1, slug);
                t.setString(2, name);
                t.setString(3, db);
                t.setString(4, pack);
                t.setString(5, trial ? "TRIAL" : "PAID");
                // Kayıt günü denemenin ilk günüdür: 10 günlük deneme kayıttan sonraki 9. günün sonunda biter
                t.setObject(6, trial ? java.time.LocalDate.now().plusDays(Math.max(0, trialDays - 1)) : null);
                t.setString(7, adminName);
                t.setString(8, email);
                t.setString(9, phone);
                t.executeUpdate();
            }
            pools.put(slug, ds);
            dbNames.put(slug, db);
            log.info("Yeni firma açıldı: {}", slug);
        } catch (SQLException | RuntimeException e) {
            ds.close();
            try (Connection c = base.getConnection(); Statement q = c.createStatement()) {
                q.execute("drop database if exists \"" + db + "\"");
            } catch (SQLException ignored) {
                log.error("Yarım kalan veritabanı silinemedi: {}", db);
            }
            if (e instanceof ApiException a) throw a;
            log.error("Firma kurulamadı: {}", e.getMessage());
            throw ApiException.rule("Firma kurulamadı, yeniden deneyin");
        }
    }

    /** Adresten firmayı bulur ve istek boyunca o firmanın veritabanını seçer. Güvenlik süzgecinden önce çalışır. */
    @Bean
    org.springframework.boot.web.servlet.FilterRegistrationBean<OncePerRequestFilter> tenantFilter() {
        var registration = new org.springframework.boot.web.servlet.FilterRegistrationBean<OncePerRequestFilter>(new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
                if (!enabled) {
                    chain.doFilter(req, res);
                    return;
                }
                String host = req.getServerName() == null ? "" : req.getServerName().toLowerCase(java.util.Locale.ROOT);
                String slug = host.endsWith("." + domain) ? host.substring(0, host.length() - domain.length() - 1) : null;
                if (slug != null && (slug.contains(".") || dbName(slug) == null)) {
                    res.setStatus(404);
                    res.setContentType("text/plain; charset=utf-8");
                    res.getWriter().write("Bu adreste kayıtlı bir firma yok.");
                    return;
                }
                // Denemesi biten firma yalnız okunur: veri durur, bakılır ama değiştirilemez. Giriş, çıkış ve şifre işlemleri açık kalır
                if (slug != null && state(slug).expired() && !List.of("GET", "HEAD", "OPTIONS").contains(req.getMethod()) && req.getRequestURI().startsWith("/api/") && !req.getRequestURI().startsWith("/api/auth/")) {
                    res.setStatus(403);
                    res.setContentType("application/json; charset=utf-8");
                    res.getWriter().write("{\"message\":\"Deneme süreniz doldu. Kayıtlarınız duruyor; kullanmaya devam etmek için bizimle iletişime geçin.\"}");
                    return;
                }
                CURRENT.set(slug);
                try {
                    // Bir firmada açılan oturum başka firmanın adresinde geçersizdir: kullanıcı adları firmalar arasında aynı olabilir
                    HttpSession session = req.getSession(false);
                    if (session != null && !Objects.equals(session.getAttribute(SESSION_KEY), slug == null ? "" : slug)) {
                        // İstek hiç ilerletilmez: oturum başka firmaya aitken bu firmanın verisine dokunulamaz
                        session.invalidate();
                        res.setStatus(401);
                        return;
                    }
                    chain.doFilter(req, res);
                    // Oturum bu istekte açıldıysa (giriş) ve dinleyici işaretlemediyse burada bağlanır; işaretsiz oturum bir sonraki istekte geçersiz sayılır
                    HttpSession made = req.getSession(false);
                    if (made != null && made.getAttribute(SESSION_KEY) == null) made.setAttribute(SESSION_KEY, slug == null ? "" : slug);
                } finally {
                    CURRENT.remove();
                }
            }
        });
        // Güvenlik süzgecinden önce çalışmalı: kimlik, doğru firmanın veritabanında ve doğru oturumla aranır
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

    /** Oturum hangi firmanın adresinde açıldıysa ona bağlanır. */
    @Bean
    HttpSessionListener tenantSessions() {
        return new HttpSessionListener() {
            @Override
            public void sessionCreated(HttpSessionEvent e) {
                String slug = CURRENT.get();
                e.getSession().setAttribute(SESSION_KEY, slug == null ? "" : slug);
            }
        };
    }
}
