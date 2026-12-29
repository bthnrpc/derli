package com.derli.settings;

import com.derli.common.ApiException;
import com.derli.tenant.Tenants;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Modül kataloğu ve firmanın açık modülleri (kullanıcı kararı, 21 Aralık 2026: Odoo'daki gibi kapatılamaz liste yoktur,
 * her modül neye ihtiyacı olduğunu kendisi söyler). Müşteri kartı, çalışan listesi ve ayarlar her kurulumda vardır.
 *
 * Üç katman:
 *  - tavan: kurulumun sunduğu modüller (DERLI_MODULES). Tek firmalı kurulumda anlaşmanın kendisidir.
 *  - izinli: tavandan, ücretli olup firmanın anlaşmasında bulunmayanlar çıkar (ortak bulutta tenant.paid_modules).
 *  - açık: izinlilerden firmanın seçtikleri (module_choice); satırı olmayan modül açıktır. İhtiyacı kapalı olan modül açık sayılmaz.
 * Kapalı modülün sunucu uçları da çalışmaz. Kapatmak veri silmez.
 */
@Component
public class Modules implements HandlerInterceptor {
    public static final String SERVIS = "servis", STOK = "stok", SATIS = "satis", SATINALMA = "satinalma", FINANS = "finans", PROJE = "proje", PERSONEL = "personel", TALEP = "talep",
            FIRSAT = "firsat", ABONELIK = "abonelik", KIRALAMA = "kiralama", POS = "pos", DESTEK = "destek", URETIM = "uretim", PORTAL = "portal", ISEALIM = "isealim", PERFORMANS = "performans";

    /** needs: bu modül açılınca birlikte açılanlar. Yeni modül buraya ihtiyaçlarıyla yazılır; başka yerde bağımlılık kuralı yazılmaz. */
    public record Def(String key, String name, String desc, List<String> needs) {}
    public static final List<Def> CATALOG = List.of(
            new Def(STOK, "Stok", "Stok takibi: miktar, maliyet, giriş çıkış, sayım, transfer; barkodla sayım ve etiket", List.of()),
            new Def(FINANS, "Finans", "Kasa, banka, çek ve senet, kazanç", List.of()),
            new Def(SATIS, "Satış", "Ürün ve hizmet listesi, teklif, satış, fatura, e-Fatura", List.of(FINANS)),
            new Def(SATINALMA, "Satınalma", "Sipariş, alış faturası, tedarikçi, bütçe ve demirbaş", List.of(FINANS)),
            new Def(SERVIS, "Teknik servis", "Yerinde ve atölyede onarım, cihaz, sözleşme", List.of(SATIS)),
            new Def(PROJE, "Projeler", "Plan, iş takibi, şablon", List.of()),
            new Def(PERSONEL, "İnsan kaynakları", "Puantaj, mesai, izin, özlük, zimmet", List.of()),
            new Def(TALEP, "Talep ve onay", "Çalışan ister, amiri onaylar; satınalma talebi", List.of()),
            new Def(FIRSAT, "Fırsat takibi", "Satışa dönmemiş iş ihtimalleri: aşama, beklenen gelir, kazanılan ve kaybedilen", List.of()),
            new Def(ABONELIK, "Abonelik", "Düzenli aralıkla faturalanan işler; her dönem bir satış üretir", List.of(SATIS)),
            new Def(KIRALAMA, "Kiralama", "Stoktaki ürünü kiraya verme, geri alma; kirası abonelikle faturalanır", List.of(ABONELIK, STOK)),
            new Def(POS, "Satış noktası", "Tezgâhta hızlı satış ve anında tahsilat, gün sonu", List.of(SATIS)),
            new Def(DESTEK, "Yardım masası", "Müşterinin sorusu, şikâyeti ve isteği; herkese açık form ve izleme", List.of()),
            new Def(URETIM, "Üretim", "Reçete ve üretim emri: malzeme stoktan düşer, bitmiş ürün maliyetiyle stoğa girer", List.of(STOK)),
            new Def(PORTAL, "Müşteri portalı", "Müşteri kendi bağlantısından faturasını, teklifini, servis kaydını ve hesabını görür; teklifi onaylar", List.of()),
            new Def(ISEALIM, "İşe alım", "Açık pozisyonlar, adaylar, aşama aşama pano; herkese açık başvuru formu; adayı çalışana çevirme", List.of(PERSONEL)),
            new Def(PERFORMANS, "Performans", "Değerlendirme dönemi, hedefler, ölçütlere göre puan, çalışanın kendi değerlendirmesi", List.of(PERSONEL)));

    /** Paketle gelen hazır tanım (tanım listesine eklenir). Firma sonradan Ayarlar'dan değiştirir, siler, ekler. */
    public record Seed(String kind, String name, String behavior) {}

    /**
     * Sektör paketi: hazır modül listesi ve o sektöre uygun hazır tanımlar (kullanıcı, 21 Aralık 2026: "tek tek modül seçmek zorunda kalmıyorsun,
     * parametrik varsayılanlar da geliyor, istersen düzenlersin"). Kayıtta ya da Mağaza'dan seçilir; sonradan modüller tek tek açılıp kapatılabilir.
     * Tanımlar yalnızca eklenir: aynı adlı tanım varsa dokunulmaz, paket değişince eskiler silinmez.
     */
    public record Pack(String key, String name, String desc, List<String> modules, List<Seed> seeds) {}
    public static final List<Pack> PACKS = List.of(
            new Pack("teknik-servis", "Teknik servis firması", "Servis, cihaz, sözleşme, satış, stok ve finans", List.of(SERVIS, SATIS, SATINALMA, STOK, FINANS, TALEP, DESTEK), List.of(
                    new Seed("EXPENSE_TYPE", "Kargo ve nakliye", null), new Seed("EXPENSE_TYPE", "Dış servis ücreti", null), new Seed("CUSTOMER_SOURCE", "Servis çağrısı", null))),
            new Pack("ticaret", "Alım satım yapan firma", "Satış, satış noktası, fırsat takibi, satınalma, stok ve finans", List.of(SATIS, SATINALMA, STOK, FINANS, TALEP, POS, FIRSAT), List.of(
                    new Seed("PRODUCT_TYPE", "Ticari mal", null), new Seed("EXPENSE_TYPE", "Kargo ve nakliye", null), new Seed("EXPENSE_TYPE", "Ambalaj", null),
                    new Seed("CUSTOMER_SOURCE", "Mağaza", null), new Seed("CUSTOMER_SOURCE", "İnternet", null))),
            new Pack("proje-ofisi", "Yazılım, mimarlık, danışmanlık ofisi", "Projeler, fırsat takibi, insan kaynakları, talep ve onay", List.of(PROJE, PERSONEL, TALEP, FIRSAT), List.of(
                    new Seed("TASK_TYPE", "Toplantı", null), new Seed("TASK_TYPE", "Teslim", null), new Seed("EXPENSE_TYPE", "Yazılım ve lisans", null), new Seed("EXPENSE_TYPE", "Danışmanlık", null),
                    new Seed("CUSTOMER_SOURCE", "İhale", null), new Seed("CUSTOMER_SOURCE", "İnternet sitesi", null), new Seed("REQUEST_TYPE", "Masraf talebi", "EXPENSE"))),
            new Pack("uretim", "Üretim yapan firma", "Üretim, stok, satınalma, satış ve finans", List.of(URETIM, STOK, SATINALMA, SATIS, FINANS, TALEP), List.of(
                    new Seed("PRODUCT_TYPE", "Hammadde", null), new Seed("PRODUCT_TYPE", "Yarı mamul", null), new Seed("PRODUCT_TYPE", "Mamul", null), new Seed("EXPENSE_TYPE", "Enerji", null), new Seed("EXPENSE_TYPE", "Bakım ve onarım", null))),
            new Pack("hepsi", "Bütün uygulamalar", "Sunulan her uygulama açılır", CATALOG.stream().map(Def::key).toList(), List.of()));

    public static Pack pack(String key) {
        return PACKS.stream().filter(x -> x.key().equals(key)).findFirst().orElseThrow(() -> ApiException.notFound("Sektör paketi"));
    }

    /** Paketin hazır tanımları, Tenants.SEED sorgusunun beklediği sırayla (tür, ad, davranış). */
    public static List<String[]> seedsFor(String packKey) {
        return pack(packKey).seeds().stream().map(s -> new String[] {s.kind(), s.name(), s.behavior()}).toList();
    }

    private static final Map<String, List<String>> NEEDS = Map.ofEntries(
            Map.entry("/api/tickets", List.of(SERVIS)), Map.entry("/api/devices", List.of(SERVIS)),
            Map.entry("/api/contracts", List.of(SERVIS, SATIS)),
            Map.entry("/api/invoices", List.of(SATIS)), Map.entry("/api/sales", List.of(SATIS)), Map.entry("/api/channels", List.of(SATIS)), Map.entry("/api/einvoice", List.of(SATIS)),
            Map.entry("/api/suppliers", List.of(SATINALMA)), Map.entry("/api/purchases", List.of(SATINALMA)), Map.entry("/api/incoming", List.of(SATINALMA)), Map.entry("/api/budgets", List.of(SATINALMA)), Map.entry("/api/assets", List.of(SATINALMA)), Map.entry("/api/partners", List.of(SATINALMA)), Map.entry("/api/purchase-orders", List.of(SATINALMA)),
            Map.entry("/api/price-lists", List.of(SATIS)), Map.entry("/api/depots", List.of(STOK)), Map.entry("/api/stock-units", List.of(STOK)), Map.entry("/api/unit-uses", List.of(STOK)),
            Map.entry("/api/requests", List.of(TALEP)),
            Map.entry("/api/leads", List.of(FIRSAT)), Map.entry("/api/subscriptions", List.of(ABONELIK)), Map.entry("/api/rentals", List.of(KIRALAMA)), Map.entry("/api/pos", List.of(POS)),
            Map.entry("/api/help", List.of(DESTEK)), Map.entry("/api/production", List.of(URETIM)), Map.entry("/api/portal", List.of(PORTAL)), Map.entry("/api/public/portal", List.of(PORTAL)), Map.entry("/api/public/help", List.of(DESTEK)),
            Map.entry("/api/cheques", List.of(FINANS)), Map.entry("/api/finance", List.of(FINANS)), Map.entry("/api/reports", List.of(FINANS)), Map.entry("/api/accounting", List.of(FINANS)),
            Map.entry("/api/plans", List.of(PROJE)), Map.entry("/api/details", List.of(PROJE)), Map.entry("/api/projects", List.of(PROJE)), Map.entry("/api/tasks", List.of(PROJE)),
            Map.entry("/api/templates", List.of(PROJE)), Map.entry("/api/jira", List.of(PROJE)),
            Map.entry("/api/hr", List.of(PERSONEL)), Map.entry("/api/staff", List.of(PERSONEL)),
            Map.entry("/api/recruit", List.of(ISEALIM)), Map.entry("/api/public/recruit", List.of(ISEALIM)), Map.entry("/api/reviews", List.of(PERFORMANS)), Map.entry("/api/warehouse", List.of(STOK)));
    /**
     * Ürün ve hizmet listesi ayrı bir modül değildir: satan, alan ya da servis veren her firmada vardır. Stok modülü yalnızca stok takibini açar;
     * kapalıyken liste durur, miktar izlenmez (StockService hiçbir hareket yazmaz).
     */
    private static final Map<String, List<String>> ANY = Map.of("/api/products", List.of(STOK, SATIS, SATINALMA, SERVIS));
    private static final String CACHE = "derli.acik-moduller";

    private final Set<String> ceiling;
    private final Set<String> paid;
    private final JdbcClient jdbc;
    private final Tenants tenants;

    Modules(@Value("${derli.modules}") List<String> configured, @Value("${derli.paid-modules}") List<String> paidModules, JdbcClient jdbc, Tenants tenants) {
        this.jdbc = jdbc;
        this.tenants = tenants;
        Set<String> listed = clean(configured);
        if (!keys().containsAll(listed)) throw new IllegalStateException("Bilinmeyen modül: " + listed);
        // Eski kurulum betikleri: "satis" tek başına satışı, satınalmayı ve finansı birlikte açardı
        if (listed.contains(SATIS)) listed.addAll(List.of(SATINALMA, FINANS));
        ceiling = withNeeds(listed);
        paid = clean(paidModules);
        if (!keys().containsAll(paid)) throw new IllegalStateException("Bilinmeyen ücretli modül: " + paid);
    }

    private static Set<String> clean(List<String> in) {
        return new LinkedHashSet<>(in.stream().map(String::trim).filter(s -> !s.isEmpty()).toList());
    }

    public static Set<String> keys() {
        Set<String> out = new LinkedHashSet<>();
        CATALOG.forEach(d -> out.add(d.key()));
        return out;
    }

    public static Def def(String key) {
        return CATALOG.stream().filter(d -> d.key().equals(key)).findFirst().orElseThrow(() -> ApiException.notFound("Modül"));
    }

    /** Verilen modüller ve onların ihtiyaç duydukları (zincir boyunca), katalog sırasıyla. */
    public static Set<String> withNeeds(Collection<String> wanted) {
        Set<String> all = new HashSet<>(wanted);
        Deque<String> todo = new ArrayDeque<>(wanted);
        while (!todo.isEmpty()) for (String n : def(todo.pop()).needs()) if (all.add(n)) todo.push(n);
        Set<String> ordered = keys();
        ordered.retainAll(all);
        return ordered;
    }

    public boolean isPaid(String key) {
        return paid.contains(key);
    }

    /** Firmanın açabileceği modüller: kurulumun sunduklarından, ücretli olup anlaşmasında bulunmayanlar çıkar. */
    public Set<String> allowed() {
        Set<String> out = new LinkedHashSet<>(ceiling);
        // Tek firmalı kurulumda (ve ana veritabanında) tavan anlaşmanın kendisidir; ücret ayrımı ortak buluttaki firmalar içindir
        if (!paid.isEmpty() && tenants.enabled() && Tenants.current() != null) {
            Set<String> licensed = tenants.paidModules();
            out.removeIf(k -> paid.contains(k) && !licensed.contains(k));
        }
        return out;
    }

    /** Firmanın açık modülleri. İstek başına bir kez okunur; firmalar arasında paylaşılan önbellek tutulmaz. */
    @SuppressWarnings("unchecked")
    public Set<String> open() {
        RequestAttributes req = RequestContextHolder.getRequestAttributes();
        if (req != null && req.getAttribute(CACHE, RequestAttributes.SCOPE_REQUEST) instanceof Set<?> known) return (Set<String>) known;
        Map<String, Boolean> choice = choices();
        Set<String> open = allowed();
        open.removeIf(k -> !choice.getOrDefault(k, true));
        // İhtiyacı kapalı olan modül açık sayılmaz
        while (open.removeIf(k -> !open.containsAll(def(k).needs()))) { }
        Set<String> out = Collections.unmodifiableSet(open);
        if (req != null) req.setAttribute(CACHE, out, RequestAttributes.SCOPE_REQUEST);
        return out;
    }

    private Map<String, Boolean> choices() {
        Map<String, Boolean> out = new HashMap<>();
        jdbc.sql("select key, open from module_choice").query((rs, i) -> out.put(rs.getString(1), rs.getBoolean(2))).list();
        return out;
    }

    public boolean has(String module) {
        return open().contains(module);
    }

    /** Modülü açar (ihtiyaç duyduklarıyla birlikte) ya da kapatır (ona ihtiyaç duyan açık modül varsa kapatılamaz). */
    public void set(String key, boolean on) {
        Def d = def(key);
        if (on) {
            Set<String> allowed = allowed();
            Set<String> all = withNeeds(List.of(key));
            for (String k : all)
                if (!allowed.contains(k)) throw ApiException.rule(def(k).name() + (ceiling.contains(k) ? " ücretli bir uygulamadır, anlaşmanıza eklenmeli" : " bu kurulumda sunulmuyor"));
            all.forEach(k -> write(k, true));
        } else {
            List<String> users = CATALOG.stream().filter(x -> !x.key().equals(key) && has(x.key()) && withNeeds(List.of(x.key())).contains(key)).map(Def::name).toList();
            if (!users.isEmpty()) throw ApiException.rule(d.name() + " kapatılamaz, şu uygulamalar ona ihtiyaç duyuyor: " + String.join(", ", users));
            write(key, false);
        }
        forget();
    }

    /** Sektör paketini uygular: paketteki modüller (ve ihtiyaçları) açılır, diğerleri kapanır. İzinli olmayan modül atlanır. */
    public void apply(String packKey) {
        Set<String> allowed = allowed();
        choiceFor(packKey).forEach((k, on) -> write(k, on && allowed.contains(k)));
        for (String[] s : seedsFor(packKey)) jdbc.sql(Tenants.SEED).params(s[0], s[1], s[2], s[0], s[0], s[1]).update();
        forget();
    }

    /** Paketin modül seçimi: her katalog modülü için açık mı. Yeni firmanın veritabanına kayıt sırasında yazılır. */
    public static Map<String, Boolean> choiceFor(String packKey) {
        Set<String> on = withNeeds(pack(packKey).modules());
        Map<String, Boolean> out = new LinkedHashMap<>();
        keys().forEach(k -> out.put(k, on.contains(k)));
        return out;
    }

    private void write(String key, boolean on) {
        jdbc.sql("insert into module_choice (key, open) values (:k, :o) on conflict (key) do update set open = excluded.open").param("k", key).param("o", on).update();
    }

    private static void forget() {
        RequestAttributes req = RequestContextHolder.getRequestAttributes();
        if (req != null) req.removeAttribute(CACHE, RequestAttributes.SCOPE_REQUEST);
    }

    @Override
    public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) {
        String path = req.getRequestURI();
        for (var e : NEEDS.entrySet())
            if ((path.equals(e.getKey()) || path.startsWith(e.getKey() + "/")) && !open().containsAll(e.getValue()))
                throw new ApiException(HttpStatus.FORBIDDEN, "Bu uygulama paketinizde açık değil");
        for (var e : ANY.entrySet())
            if ((path.equals(e.getKey()) || path.startsWith(e.getKey() + "/")) && e.getValue().stream().noneMatch(open()::contains))
                throw new ApiException(HttpStatus.FORBIDDEN, "Bu uygulama paketinizde açık değil");
        return true;
    }
}
