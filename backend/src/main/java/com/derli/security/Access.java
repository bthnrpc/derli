package com.derli.security;

import com.derli.common.ApiException;
import com.derli.settings.Modules;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Yetki rol başınadır ve iki katmandır (kullanıcı kararı, 24 Aralık 2026):
 *  - bölüm düzeyi: her uygulamanın kendi bölümü vardır (liste uygulama kataloğundan çıkar); görmez, görür, düzenler, siler.
 *  - özel izin: uygulamanın içindeki tek tek işler (tahsilat girer, fatura keser, bütün kayıtları görür gibi). Her uygulama kendi listesini PERMS'e yazar.
 * Rol türü yoktur: yönetici her şeyi yapar, diğer herkes yalnızca rolünde açılanı. Rolü olmayan kullanıcının hiçbir yetkisi yoktur, hazır yetki gelmez.
 * Adres hangi bölüme aitse o bölümün düzeyi aranır: okuma (GET) için "görür", değişiklik için "düzenler", silme ve iptal için "siler".
 */
@Component
public class Access implements HandlerInterceptor {
    /** FULL: düzenlemenin üstüne silme ve iptal. */
    public enum Level { NONE, READ, WRITE, FULL }

    public static final String MUSTERI = "musteri", SERVIS = "servis", STOK = "stok", SATIS = "satis", SATINALMA = "satinalma", FINANS = "finans", PROJE = "proje", IK = "ik",
            TALEP = "talep", FIRSAT = "firsat", ABONELIK = "abonelik", KIRALAMA = "kiralama", POS = "pos", DESTEK = "destek", BILGI = "bilgi", URETIM = "uretim", PORTAL = "portal", ISEALIM = "isealim", PERFORMANS = "performans";

    /** module: bölümün ait olduğu uygulama; boşsa her kurulumda vardır. Uygulaması kapalı bölüm rol ekranında görünmez. */
    public record Area(String key, String module, String name, String desc) {}
    private static final Map<String, String> DESC = Map.ofEntries(
            Map.entry(SERVIS, "Servis kayıtları, atölye, müşteri cihazları, sözleşmeler"), Map.entry(STOK, "Ürünler, giriş, sayım"), Map.entry(SATIS, "Teklif, satış, fatura"),
            Map.entry(SATINALMA, "Sipariş, alış faturası, tedarikçi, bütçe, demirbaş"), Map.entry(FINANS, "Kasa, banka, çek, kazanç, muhasebe"), Map.entry(PROJE, "Proje, iş, plan ve şablon"),
            Map.entry(IK, "Çalışan listesi, organizasyon, puantaj, mesai, izin"), Map.entry(TALEP, "Talep açma ve onay"), Map.entry(FIRSAT, "Fırsatlar ve pano"), Map.entry(ABONELIK, "Abonelikler ve dönemleri"),
            Map.entry(KIRALAMA, "Kiraya verme ve geri alma"), Map.entry(POS, "Tezgâhta satış ve tahsilat"), Map.entry(DESTEK, "Destek talepleri ve yazışma"), Map.entry(URETIM, "Reçeteler ve üretim emirleri"), Map.entry(PORTAL, "Müşteriye portal bağlantısı verme, kapatma"),
            Map.entry(ISEALIM, "Açık pozisyonlar ve adaylar"), Map.entry(PERFORMANS, "Değerlendirme dönemleri ve değerlendirmeler"));
    public static final List<Area> AREAS = areas();
    public static final List<String> KEYS = AREAS.stream().map(Area::key).toList();

    private static List<Area> areas() {
        List<Area> out = new ArrayList<>();
        out.add(new Area(MUSTERI, null, "Müşteriler", "Müşteri kartı, şubeler, yetkili kişiler, bakiye"));
        for (Modules.Def d : Modules.CATALOG) {
            String key = areaOf(d.key());
            // Çalışan listesi ve organizasyon her kurulumda vardır; insan kaynakları uygulaması puantajı ve izni ekler
            out.add(new Area(key, key.equals(IK) ? null : d.key(), d.name(), DESC.getOrDefault(key, d.desc())));
        }
        out.add(new Area(BILGI, null, "Bilgi defteri", "Yazıları okur, yazar; silmek için siler düzeyi gerekir"));
        return List.copyOf(out);
    }

    /** Uygulama anahtarı bölüm anahtarıyla aynıdır; yalnızca insan kaynakları eski adını korur. */
    public static String areaOf(String module) {
        return module.equals(Modules.PERSONEL) ? IK : module;
    }

    /**
     * Özel izin. rules: iznin koruduğu uçlar ("POST /api/x/&#42;/y"; yöntem yerine W her değişikliği, &#42; her yöntemi anlatır; adreste &#42; tek parça, sonda &#42;&#42; kalan her şeydir).
     * Kuralı olmayan izin kodda sorulur (access.has). Yeni uygulama kendi izinlerini buraya ekler; rol ekranı ve /auth/me kendiliğinden görür.
     */
    public record Perm(String key, String area, String name, String desc, List<String> rules) {}
    public static final List<Perm> PERMS = List.of(
            new Perm("musteri.cari", MUSTERI, "Hesap hareketlerini ve ekstreyi görür", "Müşterinin hesap hareketleri, tahsilat kayıtları ve cari hesap ekstresi",
                    List.of("GET /api/customers/*/ledger", "GET /api/customers/*/statement", "GET /api/customers/groups/*/statement", "GET /api/customers/payments/*")),
            new Perm("musteri.tahsilat", MUSTERI, "Tahsilat girer", "Tahsilat girer, düzeltir, iptal eder; para iadesi yapar",
                    List.of("POST /api/customers/*/payments", "PUT /api/customers/payments/*", "POST /api/customers/payments/*/cancel", "POST /api/customers/*/refunds")),
            new Perm("musteri.devir", MUSTERI, "Devir hareketi girer", "Programdan önceki borç ve tahsilatı girer, düzeltir, siler",
                    List.of("POST /api/customers/*/carry", "PUT /api/customers/carry/*", "DELETE /api/customers/carry/*")),
            new Perm("servis.hepsi", SERVIS, "Bütün servis kayıtlarını görür", "Müşteri cihazlarının kartlarını da açar. Verilmezse yalnızca kendisine atanan ve henüz atanmamış kayıtları görür, kaydı yalnızca kendi üstüne alır", List.of("* /api/devices/**")),
            new Perm("servis.ucret", SERVIS, "Ücretlendirir ve fatura oluşturur", "Servis ücretini ve teklifi yazar, kaydı faturalar ya da cari servis olarak kapatır; sözleşmeleri görür", List.of("* /api/contracts/**")),
            new Perm("stok.hareket", STOK, "Stok girişi, sayım ve transfer yapar", "Ürün kartını düzenlemekten ayrıdır",
                    List.of("POST /api/products/*/receive", "POST /api/products/*/count", "POST /api/products/*/transfer", "POST /api/depots/transfer", "POST /api/depots/count")),
            new Perm("stok.maliyet", STOK, "Maliyeti görür", "Ürünün alış maliyeti ve stok değeri", List.of()),
            new Perm("satis.fatura", SATIS, "Fatura keser", "Satıştan fatura oluşturur ve taslak faturayı kesinleştirir",
                    List.of("POST /api/invoices", "POST /api/invoices/*/issue", "POST /api/sales/*/invoice")),
            new Perm("satis.iade", SATIS, "İade ve fiyat farkı faturası keser", "", List.of("POST /api/invoices/*/returns", "POST /api/invoices/returns/*/cancel")),
            new Perm("satis.fiyat", SATIS, "Fiyat listelerini değiştirir", "Liste açar, fiyat yazar, müşteriye bağlar", List.of("W /api/price-lists/**")),
            new Perm("satinalma.butce", SATINALMA, "Bütçe açar ve değiştirir", "", List.of("W /api/budgets/**")),
            new Perm("satinalma.odeme", SATINALMA, "Tedarikçiye ödeme girer, mahsup yapar", "", List.of("POST /api/suppliers/*/payments", "POST /api/partners/customer/*/offset")),
            new Perm("finans.hareket", FINANS, "Kasa, banka ve çek hareketi girer", "Hesap açar, giriş çıkış yazar, hesaplar arası aktarır, çekin durumunu değiştirir",
                    List.of("W /api/finance/**", "W /api/cheques/**")),
            new Perm("finans.rapor", FINANS, "Kazanç raporunu görür", "", List.of("GET /api/reports/**")),
            new Perm("finans.muhasebe", FINANS, "Muhasebe programına aktarır", "", List.of("* /api/accounting/**")),
            new Perm("proje.hepsi", PROJE, "Bütün projeleri görür ve yönetir", "Planlar, şablonlar ve Jira dahil. Verilmezse yalnızca üyesi olduğu projeleri görür; proje açamaz, üye ekleyemez",
                    List.of("* /api/plans/**", "* /api/details/**", "* /api/templates/**", "* /api/jira/**")),
            new Perm("ik.hepsi", IK, "Bütün çalışanları yönetir", "Herkesin puantajı, izni, özlüğü, organizasyon ve ay kapanışı. Verilmezse yalnızca kendi mesaisini ve iznini görür",
                    List.of("* /api/hr/**", "* /api/departments/**", "W /api/people/**", "W /api/teams/**")),
            new Perm("ik.bordro", IK, "Ücretleri ve bordro verilerini görür", "Çalışanın ücreti, kimlik ve banka bilgisi; ay sonu mali müşavire verilen bordro dosyası; ek ödeme ve kesinti girişi", List.of("* /api/staff/payroll/**")),
            new Perm("performans.hepsi", PERFORMANS, "Bütün değerlendirmeleri görür ve dönem açar", "Verilmezse yalnızca kendi değerlendirmesini ve değerlendirdiği kişileri görür", List.of("W /api/reviews/cycles/**")),
            new Perm("talep.hepsi", TALEP, "Bütün talepleri görür", "Onaylanan talebi alışa ve ödemeye çevirir. Verilmezse kendi taleplerini ve onayına gelenleri görür", List.of()),
            new Perm("firsat.hepsi", FIRSAT, "Bütün fırsatları görür", "Verilmezse yalnızca sorumlusu olduğu ve sorumlusu olmayan fırsatları görür", List.of()),
            new Perm("abonelik.fatura", ABONELIK, "Dönem faturalar", "Tek aboneliği ya da vadesi gelenlerin hepsini faturalar",
                    List.of("POST /api/subscriptions/*/bill", "POST /api/subscriptions/bill-due", "POST /api/subscriptions/periods/*/rebill")),
            new Perm("pos.gunsonu", POS, "Gün sonunu görür", "Günün bütün satışları ve ödeme yöntemine göre toplamı", List.of("GET /api/pos/day")));

    /**
     * Rol şablonu: yeni rol formunu doldurur, kendiliğinden rol açmaz. module: şablon yalnızca o uygulama açıkken önerilir
     * (teknik servis yoksa "Teknisyen" de yoktur). Kapalı uygulamanın bölümü ve izni şablondan düşer.
     */
    public record Template(String name, String module, String desc, Map<String, Level> levels, List<String> perms) {}
    public static final List<Template> TEMPLATES = List.of(
            new Template("Ofis çalışanı", null, "Açık bütün uygulamalarda her işi yapar; ayarları ve kullanıcıları değiştiremez", full(), PERMS.stream().map(Perm::key).toList()),
            new Template("Teknisyen", Modules.SERVIS, "Kendi servis kayıtlarında çalışır; ücret, cari ve fatura görmez",
                    Map.of(SERVIS, Level.WRITE, BILGI, Level.WRITE, TALEP, Level.WRITE, IK, Level.WRITE), List.of()),
            new Template("Servis sorumlusu", Modules.SERVIS, "Bütün servis kayıtlarını yönetir, ücretlendirir, faturaya gönderir",
                    Map.of(SERVIS, Level.FULL, MUSTERI, Level.WRITE, STOK, Level.READ, BILGI, Level.FULL, TALEP, Level.WRITE, IK, Level.WRITE), List.of("servis.hepsi", "servis.ucret", "musteri.cari")),
            new Template("Satış temsilcisi", Modules.SATIS, "Teklif ve satış yazar, kendi fırsatlarını izler; fatura kesmez",
                    Map.of(MUSTERI, Level.WRITE, SATIS, Level.WRITE, FIRSAT, Level.WRITE, STOK, Level.READ, TALEP, Level.WRITE, IK, Level.WRITE), List.of()),
            new Template("Kasiyer", Modules.POS, "Yalnızca satış noktasında satış yapar", Map.of(POS, Level.WRITE), List.of()),
            new Template("Depo sorumlusu", Modules.STOK, "Ürün, stok girişi, sayım ve transfer; maliyeti görmez",
                    Map.of(STOK, Level.WRITE, TALEP, Level.WRITE, IK, Level.WRITE), List.of("stok.hareket")),
            new Template("Üretim sorumlusu", Modules.URETIM, "Reçete, üretim emri ve stok hareketi; maliyeti görür",
                    Map.of(URETIM, Level.FULL, STOK, Level.WRITE, TALEP, Level.WRITE, IK, Level.WRITE), List.of("stok.hareket", "stok.maliyet")),
            new Template("Satınalma sorumlusu", Modules.SATINALMA, "Alış, tedarikçi, bütçe ve demirbaş",
                    Map.of(SATINALMA, Level.FULL, STOK, Level.WRITE, TALEP, Level.WRITE, IK, Level.WRITE), List.of("satinalma.butce", "stok.hareket", "stok.maliyet", "talep.hepsi")),
            new Template("Ön muhasebe", Modules.FINANS, "Kasa, banka, çek, tahsilat, fatura ve raporlar",
                    Map.of(FINANS, Level.FULL, MUSTERI, Level.WRITE, SATIS, Level.FULL, SATINALMA, Level.FULL, ABONELIK, Level.WRITE, TALEP, Level.WRITE, IK, Level.WRITE),
                    List.of("finans.hareket", "finans.rapor", "finans.muhasebe", "musteri.cari", "musteri.tahsilat", "satis.fatura", "satis.iade", "satinalma.odeme", "abonelik.fatura", "talep.hepsi", "stok.maliyet")),
            new Template("Mali müşavir", Modules.FINANS, "Yalnızca görür: faturalar, alışlar, kasa, banka, cari ve raporlar; ay sonu dosyasını indirir, hiçbir kaydı değiştiremez",
                    Map.of(FINANS, Level.READ, MUSTERI, Level.READ, SATIS, Level.READ, SATINALMA, Level.READ, STOK, Level.READ),
                    List.of("finans.rapor", "finans.muhasebe", "musteri.cari", "stok.maliyet")),
            new Template("Destek elemanı", Modules.DESTEK, "Destek taleplerini cevaplar; müşteri kartını görür, cariyi görmez",
                    Map.of(DESTEK, Level.WRITE, MUSTERI, Level.READ, BILGI, Level.WRITE), List.of()),
            new Template("Proje çalışanı", Modules.PROJE, "Üyesi olduğu projelerde çalışır, kendi mesaisini tutar",
                    Map.of(PROJE, Level.WRITE, IK, Level.WRITE, TALEP, Level.WRITE, BILGI, Level.WRITE), List.of()),
            new Template("Proje yöneticisi", Modules.PROJE, "Bütün projeleri ve planları yönetir",
                    Map.of(PROJE, Level.FULL, MUSTERI, Level.READ, IK, Level.WRITE, TALEP, Level.WRITE, BILGI, Level.WRITE), List.of("proje.hepsi")),
            new Template("İnsan kaynakları sorumlusu", Modules.PERSONEL, "Çalışan, puantaj, izin ve özlük",
                    Map.of(IK, Level.FULL, TALEP, Level.WRITE, ISEALIM, Level.FULL, PERFORMANS, Level.FULL), List.of("ik.hepsi", "ik.bordro", "talep.hepsi", "performans.hepsi")));

    private static Map<String, Level> full() {
        Map<String, Level> out = new LinkedHashMap<>();
        KEYS.forEach(k -> out.put(k, Level.FULL));
        return out;
    }

    private static final Map<String, String> PATHS = Map.ofEntries(
            Map.entry("/api/customers", MUSTERI),
            Map.entry("/api/tickets", SERVIS), Map.entry("/api/devices", SERVIS), Map.entry("/api/contracts", SERVIS),
            Map.entry("/api/invoices", SATIS), Map.entry("/api/sales", SATIS), Map.entry("/api/channels", SATIS), Map.entry("/api/price-lists", SATIS), Map.entry("/api/einvoice", SATIS),
            Map.entry("/api/purchases", SATINALMA), Map.entry("/api/suppliers", SATINALMA), Map.entry("/api/budgets", SATINALMA), Map.entry("/api/assets", SATINALMA), Map.entry("/api/partners", SATINALMA), Map.entry("/api/purchase-orders", SATINALMA), Map.entry("/api/incoming", SATINALMA),
            Map.entry("/api/finance", FINANS), Map.entry("/api/cheques", FINANS), Map.entry("/api/reports", FINANS), Map.entry("/api/accounting", FINANS),
            Map.entry("/api/projects", PROJE), Map.entry("/api/tasks", PROJE), Map.entry("/api/plans", PROJE), Map.entry("/api/details", PROJE), Map.entry("/api/templates", PROJE), Map.entry("/api/jira", PROJE),
            Map.entry("/api/staff", IK), Map.entry("/api/hr", IK), Map.entry("/api/departments", IK),
            Map.entry("/api/requests", TALEP), Map.entry("/api/leads", FIRSAT), Map.entry("/api/subscriptions", ABONELIK), Map.entry("/api/rentals", KIRALAMA), Map.entry("/api/pos", POS),
            Map.entry("/api/help", DESTEK), Map.entry("/api/kb", BILGI), Map.entry("/api/depots", STOK), Map.entry("/api/production", URETIM), Map.entry("/api/portal", PORTAL), Map.entry("/api/stock-units", STOK),
            Map.entry("/api/recruit", ISEALIM), Map.entry("/api/reviews", PERFORMANS), Map.entry("/api/warehouse", STOK));
    /**
     * Birden çok uygulamanın kullandığı uçlar: sayılan bölümlerden en yüksek düzey geçerlidir. Ürün listesi stok kapalıyken de vardır;
     * satış noktası ve satış formu fiyat önerisini fiyat listesinden okur.
     */
    private static final Map<String, List<String>> SHARED = Map.of(
            "/api/products", List.of(STOK, SATIS, SATINALMA),
            "/api/price-lists/prices", List.of(SATIS, POS, ABONELIK, KIRALAMA),
            // Kiralamanın kirası abonelikle faturalanır: kiralamayı gören, bağlı aboneliği ve dönemlerini de okur
            "/api/subscriptions", List.of(ABONELIK, KIRALAMA));
    /** Çalışan ve ekip listesini proje planı da okur; yalnızca değiştirmek insan kaynakları yetkisi ister. */
    private static final List<String> WRITE_ONLY = List.of("/api/people", "/api/teams");
    /** Oturumu olan herkese açık uçlar; kimin neyi göreceğini kendi denetimleri belirler (kayda göre dosya, yorum, geçmiş). */
    private static final List<String> COMMON = List.of("/api/auth", "/api/lookup", "/api/dashboard", "/api/notifications", "/api/comments", "/api/files", "/api/extra", "/api/activity", "/api/unit-uses", "/api/v1", "/api/mcp", "/api/assistant", "/api/oauth", "/api/support");
    /** Müşteri, cihaz ve ürün seçim listeleri: paylaşılan kayıtlarla çalışan bir bölümü olan görür (yalnız kendi mesaisini tutan çalışan görmez). */
    private static final List<String> SHARED_LOOKUPS = List.of("/api/lookup/customers", "/api/lookup/devices", "/api/lookup/products", "/api/lookup/customer-sites");
    /** Yalnızca kendi kaydını gösterebilen bölümler: bunlardan başka yetkisi olmayan kullanıcı "ofis" sayılmaz. */
    private static final Map<String, String> OWN_SCOPE = Map.of(SERVIS, "servis.hepsi", PROJE, "proje.hepsi", IK, "ik.hepsi", TALEP, "talep.hepsi", PERFORMANS, "performans.hepsi");

    private record Rule(Perm perm, String method, Pattern path) {}
    private static final List<Rule> RULES = PERMS.stream().flatMap(p -> p.rules().stream().map(r -> {
        String[] x = r.split(" ", 2);
        return new Rule(p, x[0], glob(x[1]));
    })).toList();
    /**
     * Kaydın kendisini değil içindeki bir satırı silen ya da çalışanın kendi isteğini geri çeken uçlar: "siler" değil "düzenler" yeter
     * (servis kaydından parça ya da çalışma çıkarmak, kendi giriş çıkışını ve izin isteğini silmek, kendi talebinden vazgeçmek).
     */
    private static final List<Pattern> LINES = java.util.stream.Stream.of("/api/tickets/*/parts/*", "/api/tickets/*/work/*", "/api/tasks/*/links/*", "/api/tasks/*/work/*",
            "/api/staff/entries/*", "/api/staff/leaves/*", "/api/requests/*/cancel", "/api/kb/*/tickets/*", "/api/reviews/*/goals/*", "/api/staff/payroll/items/*").map(Access::glob).toList();

    /** Adres kalıbı: * tek parça, sondaki ** kalan her şey. */
    private static Pattern glob(String path) {
        boolean rest = path.endsWith("/**");
        StringBuilder regex = new StringBuilder();
        for (String part : (rest ? path.substring(0, path.length() - 3) : path).split("/", -1)) {
            if (regex.length() > 0) regex.append("/");
            regex.append(part.equals("*") ? "[^/]+" : Pattern.quote(part));
        }
        return Pattern.compile(regex + (rest ? "(/.*)?" : ""));
    }

    /** SQL koşulu: takma adı verilen app_user satırı yönetici mi ya da bu bölümü görebiliyor mu (bildirim alıcıları ve seçim listeleri için). */
    public static String sqlCan(String alias, String area) {
        return "(%s.role = 'ADMIN' or exists (select 1 from access_role_area ax where ax.role_id = %s.access_role_id and ax.area = '%s' and ax.level <> 'NONE'))".formatted(alias, alias, area);
    }

    /** SQL koşulu: takma adı verilen app_user satırı yönetici mi ya da bu özel izne sahip mi. */
    public static String sqlHas(String alias, String perm) {
        return "(%s.role = 'ADMIN' or exists (select 1 from access_role_perm ap where ap.role_id = %s.access_role_id and ap.perm = '%s'))".formatted(alias, alias, perm);
    }

    /** SQL koşulu: takma adı verilen app_user satırı paylaşılan kayıtlarla çalışıyor mu (office() ile aynı kural). */
    public static String sqlOffice(String alias) {
        return ("(%s.role = 'ADMIN' or exists (select 1 from access_role_area ax where ax.role_id = %s.access_role_id and ax.level <> 'NONE' and ax.area not in ('servis','proje','ik','talep','bilgi','performans'))"
                + " or exists (select 1 from access_role_perm ap where ap.role_id = %s.access_role_id and ap.perm in ('servis.hepsi','proje.hepsi','ik.hepsi','talep.hepsi','performans.hepsi')))").formatted(alias, alias, alias);
    }

    /** Kullanıcının yetkisi: bölüm düzeyleri ve özel izinler. */
    public record Grant(boolean admin, Map<String, Level> levels, Set<String> perms) {}

    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    private final Modules modules;

    Access(JdbcClient jdbc, CurrentUser currentUser, @Lazy Modules modules) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.modules = modules;
    }

    /** Yetki istek başına bir kez okunur; aynı istekte birden çok denetim aynı sonucu kullanır. */
    public Grant grant(AppUser u) {
        RequestAttributes req = RequestContextHolder.getRequestAttributes();
        String key = "derli.yetki." + u.getId();
        if (req != null && req.getAttribute(key, RequestAttributes.SCOPE_REQUEST) instanceof Grant cached) return cached;
        Grant out = read(u);
        if (req != null) req.setAttribute(key, out, RequestAttributes.SCOPE_REQUEST);
        return out;
    }

    private Grant read(AppUser u) {
        Map<String, Level> levels = new LinkedHashMap<>();
        Set<String> perms = new LinkedHashSet<>();
        boolean admin = u.getRole() == AppUser.Role.ADMIN;
        KEYS.forEach(k -> levels.put(k, admin ? Level.FULL : Level.NONE));
        if (admin) PERMS.forEach(p -> perms.add(p.key()));
        else if (u.getAccessRoleId() != null) {
            jdbc.sql("select area, level from access_role_area where role_id = :r").param("r", u.getAccessRoleId())
                    .query((rs, i) -> new String[] {rs.getString(1), rs.getString(2)}).list().forEach(x -> levels.computeIfPresent(x[0], (k, v) -> Level.valueOf(x[1])));
            Set<String> saved = new LinkedHashSet<>(jdbc.sql("select perm from access_role_perm where role_id = :r").param("r", u.getAccessRoleId()).query(String.class).list());
            // Bölümü kapalı olan izin sayılmaz
            PERMS.stream().filter(p -> saved.contains(p.key()) && levels.get(p.area()) != Level.NONE).forEach(p -> perms.add(p.key()));
        }
        return new Grant(admin, levels, perms);
    }

    public Map<String, Level> of(AppUser u) {
        return grant(u).levels();
    }

    public boolean can(String area) {
        return grant(currentUser.get()).levels().get(area) != Level.NONE;
    }

    public boolean writes(String area) {
        Level l = grant(currentUser.get()).levels().get(area);
        return l == Level.WRITE || l == Level.FULL;
    }

    public boolean has(String perm) {
        return grant(currentUser.get()).perms().contains(perm);
    }

    public void require(String perm) {
        if (!has(perm)) throw denied(perm);
    }

    private static ApiException denied(String perm) {
        String name = PERMS.stream().filter(p -> p.key().equals(perm)).map(Perm::name).findFirst().orElse(perm);
        return new ApiException(HttpStatus.FORBIDDEN, "Bu işlem için yetkiniz yok: " + name);
    }

    /**
     * Paylaşılan kayıtlarla çalışan kullanıcı (eski "ofis"): yalnızca kendi servis kaydını, kendi projesini, kendi mesaisini ve talebini gören
     * kullanıcı bunun dışındadır. Bir bölüme ait olmayan genel uçlar (ayarları okuma, arama, e-posta gönderme) bunu ister.
     */
    public boolean office() {
        return office(grant(currentUser.get()));
    }

    public static boolean office(Grant g) {
        if (g.admin()) return true;
        for (var e : g.levels().entrySet()) {
            if (e.getValue() == Level.NONE || e.getKey().equals(BILGI)) continue;
            String wide = OWN_SCOPE.get(e.getKey());
            if (wide == null || g.perms().contains(wide)) return true;
        }
        return false;
    }

    /** Kullanıcının bu uçta sahip olduğu düzey; uç hiçbir bölüme ait değilse null. */
    private Level level(Grant g, String path, boolean read) {
        for (var e : SHARED.entrySet())
            if (under(path, e.getKey())) {
                Level best = Level.NONE;
                // İlk bölüm asıl sahibidir: uygulaması açıkken değişiklik onun yetkisiyle yapılır (stok açıkken ürün kartı stok yetkisiyle düzenlenir), diğerleri yalnızca okur
                String owner = e.getValue().get(0);
                boolean ownerOpen = openArea(owner);
                for (String a : e.getValue()) {
                    boolean counts = a.equals(owner) ? ownerOpen : read || !ownerOpen;
                    if (counts && g.levels().get(a).compareTo(best) > 0) best = g.levels().get(a);
                }
                return best;
            }
        String area = null;
        int len = 0;
        for (var e : PATHS.entrySet()) if (under(path, e.getKey()) && e.getKey().length() > len) { area = e.getValue(); len = e.getKey().length(); }
        if (area == null && !read && WRITE_ONLY.stream().anyMatch(p -> under(path, p))) area = IK;
        return area == null ? null : g.levels().get(area);
    }

    private boolean openArea(String key) {
        return AREAS.stream().anyMatch(a -> a.key().equals(key) && (a.module() == null || modules.has(a.module())));
    }

    private static boolean under(String path, String prefix) {
        return path.equals(prefix) || path.startsWith(prefix + "/");
    }

    @Override
    public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) {
        String path = req.getRequestURI();
        if (!path.startsWith("/api/") || under(path, "/api/public") || under(path, "/api/signup") || path.equals("/api/auth/login") || path.equals("/api/auth/csrf") || path.equals("/api/auth/logout") || path.equals("/api/auth/forgot") || path.equals("/api/auth/reset")) return true;
        Grant g = grant(currentUser.get());
        if (g.admin()) return true;
        String method = req.getMethod();
        boolean read = method.equals("GET") || method.equals("HEAD") || method.equals("OPTIONS");
        Level have = level(g, path, read);
        if (have == null) {
            if (SHARED_LOOKUPS.stream().anyMatch(p -> under(path, p))) {
                if (!office(g) && g.levels().get(SERVIS) == Level.NONE) throw new ApiException(HttpStatus.FORBIDDEN, "Bu bölümü görme yetkiniz yok");
                return true;
            }
            if (COMMON.stream().anyMatch(p -> under(path, p)) || (read && path.equals("/api/org"))) return true;
            if (!office(g)) throw new ApiException(HttpStatus.FORBIDDEN, "Bu bölümü görme yetkiniz yok");
            return true;
        }
        if (have == Level.NONE) throw new ApiException(HttpStatus.FORBIDDEN, "Bu bölümü görme yetkiniz yok");
        if (!read && have == Level.READ) throw new ApiException(HttpStatus.FORBIDDEN, "Bu bölümde yalnızca görme yetkiniz var, değişiklik yapamazsınız");
        boolean removes = (method.equals("DELETE") || path.endsWith("/cancel")) && LINES.stream().noneMatch(x -> x.matcher(path).matches());
        if (removes && have != Level.FULL) throw new ApiException(HttpStatus.FORBIDDEN, "Bu bölümde silme ve iptal yetkiniz yok");
        for (Rule r : RULES) {
            boolean m = r.method().equals("*") || (r.method().equals("W") ? !read : r.method().equals(method));
            if (m && r.path().matcher(path).matches() && !g.perms().contains(r.perm().key())) throw denied(r.perm().key());
        }
        return true;
    }
}
