package com.derli.api;

import com.derli.security.Access;
import com.derli.settings.Modules;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * "Soruyla sor" kutusunun yönlendiren kipi: yapay zekâya yalnızca kullanıcının yazdığı cümle ve ekranların listesi gider, hiçbir kayıt gitmez.
 * Yapay zekâ hangi ekranın, hangi süzgeçle açılacağını söyler; kaydı bulmak (müşteri adı, fatura numarası) ve ekranı açmak Derlip'in işidir.
 * Bulunan kayıtların adları yalnızca kullanıcının ekranında gösterilir, yapay zekâya geri gönderilmez.
 * Yeni ekran SCREENS listesine yazılır; kutu kendiliğinden öğrenir.
 */
@Component
public class Guide {
    /** area: ekranın yetki bölümü (boşsa herkes). find: ekran bir kaydı adıyla ya da numarasıyla bulur (liste ucu ve kaydın başlık alanı). */
    public record Screen(String key, String name, String desc, String path, String area, String module, String findPath, String findTitle, String recordPath) {}

    private static Screen page(String key, String name, String desc, String path, String area, String module) {
        return new Screen(key, name, desc, path, area, module, null, null, null);
    }

    private static Screen record(String key, String name, String desc, String area, String module, String findPath, String findTitle, String recordPath, String listPath) {
        return new Screen(key, name, desc, listPath, area, module, findPath, findTitle, recordPath);
    }

    /** Yalnızca yöneticinin açabildiği ekranlar için bölüm yerine yazılır. */
    private static final String ADMIN = "yonetici";

    public static final List<Screen> SCREENS = List.of(
            record("musteri", "Müşteri kartı", "Adı verilen müşterinin kartı. sekme: hareket (hesap hareketleri), fatura, servis, cihaz, verilen. 'tahsilat' istenirse islem=tahsilat, ekstre istenirse islem=ekstre", Access.MUSTERI, null, "/api/customers/page", "title", "/musteriler/{id}", "/musteriler"),
            page("musteriler", "Müşteri listesi", "Müşteriler. q ile arama; durum: borclu (borcu olanlar), gecikmis (vadesi geçmiş borcu olanlar)", "/musteriler", Access.MUSTERI, null),
            page("musteri_yeni", "Yeni müşteri", "Yeni müşteri kartı formu", "/musteriler/yeni", Access.MUSTERI, null),
            record("urun", "Ürün kartı", "Adı ya da kodu verilen ürünün kartı: stok, fiyat, hareketler", Access.STOK, null, "/api/products/page", "name", "/stok/{id}", "/stok"),
            page("urunler", "Ürün listesi", "Ürünler ve stok. q ile arama", "/stok", Access.STOK, null),
            record("servis", "Servis kaydı", "Numarası verilen servis kaydı (SRV-...)", Access.SERVIS, Modules.SERVIS, "/api/tickets/page", "no", "/servis/{id}", "/servis"),
            page("servisler", "Servis kayıtları", "Servis kayıtları listesi. q ile arama; durum: ACTIVE (açık), URGENT (acil), UNASSIGNED (atanmamış), TO_INVOICE (faturalanacak)", "/servis", Access.SERVIS, Modules.SERVIS),
            page("servis_yeni", "Yeni servis kaydı", "Servis kaydı açma formu; müşteri adı verilirse müşterisi seçili gelir", "/servis/yeni", Access.SERVIS, Modules.SERVIS),
            page("servis_takvim", "Servis takvimi", "Haftalık saha planı", "/servis/takvim", Access.SERVIS, Modules.SERVIS),
            record("fatura", "Fatura", "Numarası verilen fatura (FTR-...)", Access.SATIS, Modules.SATIS, "/api/invoices/page", "no", "/faturalar/{id}", "/faturalar"),
            page("faturalar", "Faturalar", "Fatura listesi. q ile arama", "/faturalar", Access.SATIS, Modules.SATIS),
            record("satis", "Teklif ya da satış", "Numarası verilen teklif ya da satış (TKL-..., STS-...)", Access.SATIS, Modules.SATIS, "/api/sales/page", "no", "/satislar/{id}", "/satislar"),
            page("satislar", "Teklifler ve satışlar", "Teklif ve satış listesi. q ile arama", "/satislar", Access.SATIS, Modules.SATIS),
            page("satis_yeni", "Yeni satış", "Satış girişi; fatura kesmek isteyen de buradan başlar (satış kaydedilir, sonra faturası oluşturulur). Müşteri adı verilirse seçili gelir", "/satislar/yeni", Access.SATIS, Modules.SATIS),
            page("teklif_yeni", "Yeni teklif", "Teklif hazırlama formu; müşteri adı verilirse seçili gelir", "/satislar/teklif", Access.SATIS, Modules.SATIS),
            page("alislar", "Alış faturaları", "Alış listesi. q ile arama", "/alislar", Access.SATINALMA, Modules.SATINALMA),
            page("alis_yeni", "Yeni alış", "Alış faturası girişi", "/alislar/yeni", Access.SATINALMA, Modules.SATINALMA),
            page("gelen_faturalar", "Gelen faturalar", "Tedarikçilerin kestiği e-Faturalar: entegratörden gelen ya da yüklenen, alışa çevrilmeyi bekleyen faturalar", "/alislar/gelen", Access.SATINALMA, Modules.SATINALMA),
            page("kanal_siparisleri", "Kanal siparişleri", "Pazaryeri ve e-ticaret sitesinden gelen siparişler (Trendyol, Hepsiburada, N11, Amazon, kendi site); ürünü seçilmeyi bekleyenler", "/satislar/kanal", Access.SATIS, Modules.SATIS),
            page("muhasebe", "Muhasebe ve mali müşavir paketi", "Ay sonu mali müşavire verilecek dosya; faturaları ve tahsilatları muhasebe programına aktarma", "/muhasebe", Access.FINANS, Modules.FINANS),
            page("siparisler", "Satınalma siparişleri", "Tedarikçiye verilen siparişler", "/siparisler", Access.SATINALMA, Modules.SATINALMA),
            page("tedarikciler", "Tedarikçiler", "Tedarikçi listesi. q ile arama", "/tedarikciler", Access.SATINALMA, Modules.SATINALMA),
            page("finans", "Finans", "Kasa ve banka hesapları, nakit akışı, alacakların yaşı", "/finans", Access.FINANS, Modules.FINANS),
            page("kazanc", "Kazanç raporu", "Gelir, gider ve kazanç", "/kazanc", Access.FINANS, Modules.FINANS),
            page("cekler", "Çek ve senetler", "Çek ve senet listesi", "/cekler", Access.FINANS, Modules.FINANS),
            page("projeler", "Projeler", "Proje listesi", "/projeler", Access.PROJE, Modules.PROJE),
            page("islerim", "İşlerim", "Bana atanmış işler", "/islerim", Access.PROJE, Modules.PROJE),
            page("talepler", "Talepler", "Talep ve onay listesi", "/talepler", Access.TALEP, Modules.TALEP),
            page("firsatlar", "Fırsatlar", "Fırsat takibi", "/firsatlar", Access.FIRSAT, Modules.FIRSAT),
            page("uretim", "Üretim emirleri", "Üretim emirleri", "/uretim", Access.URETIM, Modules.URETIM),
            page("uretim_pano", "Üretim panosu", "Açık üretim emirleri durumlarına göre; malzemesi hazır olanlar", "/uretim?g=pano", Access.URETIM, Modules.URETIM),
            page("uretim_atolye", "Atölye ekranı", "Üretim adımlarını başlatma, duraklatma, bitirme; iş istasyonuna göre sıradaki işler", "/uretim/atolye", Access.URETIM, Modules.URETIM),
            page("eksik_malzeme", "Eksik malzemeler", "Açık üretim emirleri için stokta yetmeyen malzemeler", "/uretim/eksik", Access.URETIM, Modules.URETIM),
            page("depo_isleri", "Depo işleri", "Depocunun günü: bekleyen mal kabulü, sevk bekleyen satışlar, azalan ve hareketsiz stok", "/depo", Access.STOK, Modules.STOK),
            page("hareketsiz_stok", "Hareketsiz stok", "Stokta duran ama uzun süredir satılmayan, kullanılmayan ürünler", "/depo/hareketsiz", Access.STOK, Modules.STOK),
            page("calisma_plani", "Çalışma planı", "Kim hangi gün ofiste, uzaktan ya da sahada; kendi gününü yazma", "/calisma-plani", Access.IK, Modules.PERSONEL),
            page("bordro_verileri", "Bordro verileri", "Mali müşavire verilecek ay sonu dosyası: çalışılan gün, izin, fazla mesai, ek ödeme ve kesinti", "/bordro", Access.IK, Modules.PERSONEL),
            page("adaylar", "İşe alım adayları", "Adaylar ve aşamalarına göre pano", "/ise-alim", Access.ISEALIM, Modules.ISEALIM),
            page("pozisyonlar", "Açık pozisyonlar", "İşe alım yapılan pozisyonlar ve başvuru formları", "/ise-alim/pozisyonlar", Access.ISEALIM, Modules.ISEALIM),
            page("performans", "Performans değerlendirmeleri", "Değerlendirme dönemleri, hedefler, kendi değerlendirmem", "/performans", Access.PERFORMANS, Modules.PERFORMANS),
            page("bilgi", "Bilgi defteri", "Nasıl yapılır yazıları ve arıza çözümleri", "/bilgi", Access.BILGI, null),
            page("google_profili", "Google İşletme Profili", "Google yorumları ve cevapları, gönderiler, istatistik, müşteriden yorum isteme bağlantısı", "/ayarlar/google", ADMIN, null),
            page("efatura_baglantisi", "e-Fatura bağlantısı", "Entegratör hesabı: e-Fatura ve e-İrsaliye gönderme, gelen faturaları alma ayarı", "/ayarlar/efatura", ADMIN, null),
            page("satis_kanallari", "Satış kanalları", "Pazaryeri ve e-ticaret bağlantıları: kanal ekleme, anahtar girme", "/ayarlar/kanal", ADMIN, null),
            page("guvenlik", "Güvenlik ve veriler", "İki adımlı girişi herkes için zorunlu tutma, bütün veriyi tek dosyada indirme (dışa aktarım, yedek)", "/ayarlar/guvenlik", ADMIN, null),
            page("denetim_kaydi", "Denetim kaydı", "Kim ne zaman girdi, hatalı giriş denemeleri, kullanıcı, rol ve ayar değişiklikleri, kayıtlarda yapılan işlemler", "/ayarlar/guvenlik?s=denetim", ADMIN, null),
            page("iki_adimli_giris", "İki adımlı giriş", "Kendi hesabında iki adımlı girişi açma, kapatma, yedek kodlar (telefondaki doğrulama uygulaması)", "/hesap?s=ikiadim", null, null),
            page("yardim", "Derlip'e yaz", "Programda hata bildirme, soru sorma, yeni özellik isteme: Derlip destek ekibine yazılır", "/yardim", null, null),
            page("otomasyon", "Otomasyon kuralları", "Var olan otomasyon kurallarının listesi", "/ayarlar/otomasyon", ADMIN, null),
            page("otomasyon_kural", "Yeni otomasyon kuralı", "'Şu olunca şunu yap' isteği: hatırlat, haber ver, müşteriye e-posta gönder. Kural formu dolu açılır, kullanıcı gözden geçirip kendisi kaydeder. "
                    + "tetik: aşağıdaki tetikleyici anahtarlarından biri (zorunlu); gun: kaç gün (tetikleyici gün istiyorsa); tutar: en az tutar; eylem: NOTIFY (bildirim), EMAIL_CUSTOMER (müşteriye e-posta), EMAIL (belirli adrese e-posta), WEBHOOK (bir adrese haber), ORDER (sipariş taslağı; yalnız stok azalınca)", "/ayarlar/otomasyon", ADMIN, null),
            page("rapor", "Rapor", "Sayı ve toplam soruları: 'aylara göre satış', 'müşteriye göre ciro', 'teknisyene göre servis sayısı', 'en çok satan ürünler'. kaynak, satir, olcu zorunlu; sutun ve donem isteğe bağlı. Anahtarlar aşağıdaki rapor kaynaklarından seçilir", "/raporlar", null, null));

    private final Inner inner;
    private final ObjectMapper json;
    private final Access access;
    private final Modules modules;

    Guide(Inner inner, ObjectMapper json, Access access, Modules modules) {
        this.inner = inner;
        this.json = json;
        this.access = access;
        this.modules = modules;
    }

    /** Kullanıcının açabildiği ekranlar. */
    public List<Screen> visible() {
        return SCREENS.stream().filter(s -> (s.module() == null || modules.has(s.module())) && (s.area() == null ? access.office() : s.area().equals(ADMIN) ? admin() : access.can(s.area())))
                // Rapor kurabileceği bir kaynağı olmayana rapor ekranı önerilmez
                .filter(s -> !s.key().equals("rapor") || hasSources()).toList();
    }

    private static boolean admin() {
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
    }

    /** Açık uygulamaların otomasyon tetikleyicileri: anahtar ve ad. Yalnız yönetici okuyabilir. */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> triggers() {
        Inner.Result r = inner.get("/api/automation/options", Map.of());
        if (!r.ok()) return List.of();
        return (List<Map<String, Object>>) ((Map<String, Object>) json.readValue(r.text(), Object.class)).get("triggers");
    }

    private boolean hasSources() {
        Inner.Result r = inner.get("/api/pivot/sources", Map.of());
        return r.ok() && r.text().trim().length() > 2;
    }

    /** Yapay zekânın dolduracağı tek araç: hangi ekran, hangi süzgeçle. Kayıt döndürmez. */
    public Map<String, Object> schema(List<Screen> screens) {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("ekran", Map.of("type", "string", "description", "Açılacak ekranın anahtarı", "enum", screens.stream().map(Screen::key).toList()));
        props.put("q", Map.of("type", "string", "description", "Listede aranacak söz ya da bulunacak kaydın adı ya da numarası (müşteri adı, ürün adı, fatura numarası)"));
        props.put("durum", Map.of("type", "string", "description", "Listenin süzgeci; ekranın açıklamasındaki değerlerden biri"));
        props.put("musteri", Map.of("type", "string", "description", "Yeni kayıt formlarında seçili gelecek müşterinin adı"));
        props.put("sekme", Map.of("type", "string", "description", "Müşteri kartında açılacak sekme", "enum", List.of("hareket", "fatura", "servis", "cihaz", "verilen")));
        props.put("islem", Map.of("type", "string", "description", "Müşteri kartında açılacak işlem", "enum", List.of("tahsilat", "ekstre")));
        props.put("kaynak", Map.of("type", "string", "description", "Rapor kaynağının anahtarı"));
        props.put("satir", Map.of("type", "string", "description", "Raporun satır boyutunun anahtarı"));
        props.put("sutun", Map.of("type", "string", "description", "Raporun sütun boyutunun anahtarı"));
        props.put("olcu", Map.of("type", "string", "description", "Raporun ölçüsünün anahtarı"));
        props.put("donem", Map.of("type", "string", "description", "Raporun dönemi", "enum", List.of("bu-ay", "gecen-ay", "bu-yil", "gecen-yil", "son-12", "hepsi")));
        props.put("tetik", Map.of("type", "string", "description", "Otomasyon kuralının tetikleyici anahtarı"));
        props.put("gun", Map.of("type", "integer", "description", "Otomasyon kuralında gün sayısı"));
        props.put("tutar", Map.of("type", "number", "description", "Otomasyon kuralında en az tutar"));
        props.put("eylem", Map.of("type", "string", "description", "Otomasyon kuralının yapacağı iş", "enum", List.of("NOTIFY", "EMAIL_CUSTOMER", "EMAIL", "WEBHOOK", "ORDER")));
        props.put("baslik", Map.of("type", "string", "description", "Açılan şeyin kullanıcıya gösterilecek kısa adı, örn. 'Aylara göre satışlar'"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("type", "object");
        out.put("properties", props);
        out.put("required", List.of("ekran", "baslik"));
        out.put("additionalProperties", false);
        return out;
    }

    /** Yönergeye eklenen liste: ekranlar ve rapor kaynakları. Yalnızca adlar ve anahtarlar; kayıt yok. */
    @SuppressWarnings("unchecked")
    public String catalog(List<Screen> screens) {
        StringBuilder out = new StringBuilder("Ekranlar:\n");
        for (Screen s : screens) out.append("- ").append(s.key()).append(": ").append(s.name()).append(". ").append(s.desc()).append("\n");
        if (screens.stream().anyMatch(s -> s.key().equals("rapor"))) {
            Inner.Result r = inner.get("/api/pivot/sources", Map.of());
            if (r.ok()) {
                out.append("\nRapor kaynakları (anahtar: ad; boyutlar; ölçüler):\n");
                for (Object o : (List<Object>) json.readValue(r.text(), Object.class)) {
                    Map<String, Object> s = (Map<String, Object>) o;
                    out.append("- ").append(s.get("key")).append(": ").append(s.get("name")).append("; boyutlar: ");
                    for (Object d : (List<Object>) s.get("dims")) out.append(((Map<String, Object>) d).get("key")).append(" (").append(((Map<String, Object>) d).get("name")).append("), ");
                    out.append("; ölçüler: ");
                    for (Object m : (List<Object>) s.get("measures")) out.append(((Map<String, Object>) m).get("key")).append(" (").append(((Map<String, Object>) m).get("name")).append("), ");
                    out.append("\n");
                }
            }
        }
        if (screens.stream().anyMatch(s -> s.key().equals("otomasyon_kural"))) {
            out.append("\nOtomasyon tetikleyicileri (anahtar: ad; gün isteyenlerde gün sorusu):\n");
            for (Map<String, Object> t : triggers()) out.append("- ").append(t.get("key")).append(": ").append(t.get("name")).append(t.get("daysLabel") == null ? "" : "; gün: " + t.get("daysLabel")).append("\n");
        }
        return out.toString();
    }

    public record Choice(String label, String url) {}
    /** url: doğrudan açılacak adres. choices: birden çok kayıt bulunduysa kullanıcının seçeceği liste. text: kullanıcıya gösterilecek söz. */
    public record Target(String text, String url, List<Choice> choices) {}

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static String str(Map<String, Object> a, String key) {
        Object v = a.get(key);
        return v == null || String.valueOf(v).isBlank() ? null : String.valueOf(v).trim();
    }

    private record Found(long id, String title) {}

    /** Kaydı Derlip kendi içinde, soranın yetkisiyle arar. */
    @SuppressWarnings("unchecked")
    private List<Found> find(String path, String titleField, String q) {
        Inner.Result r = inner.get(path, Map.of("q", q, "size", "8"));
        if (!r.ok()) return null;
        List<Found> out = new ArrayList<>();
        for (Object o : (List<Object>) ((Map<String, Object>) json.readValue(r.text(), Object.class)).get("rows")) {
            Map<String, Object> row = (Map<String, Object>) o;
            out.add(new Found(((Number) row.get("id")).longValue(), String.valueOf(row.get(titleField))));
        }
        return out;
    }

    /** Tam söz bulunamayınca: önce en uzun kelimeyle, sonra o kelimenin ilk harfleriyle aranır. */
    private List<Found> nearly(String path, String titleField, String q) {
        String longest = java.util.Arrays.stream(q.split("\\s+")).filter(w -> w.length() >= 3).max(java.util.Comparator.comparingInt(String::length)).orElse(null);
        if (longest == null) return List.of();
        List<Found> out = longest.equals(q) ? List.of() : find(path, titleField, longest);
        for (int cut = Math.min(longest.length() - 1, 5); (out == null || out.isEmpty()) && cut >= 3; cut--) out = find(path, titleField, longest.substring(0, cut));
        return out == null ? List.of() : out;
    }

    /** Yapay zekânın söylediğini adrese çevirir. Geçersiz ya da yetki dışı bir şey söylediyse açılmaz. */
    public Target resolve(Map<String, Object> a, List<Screen> screens) {
        Screen s = screens.stream().filter(x -> x.key().equals(str(a, "ekran"))).findFirst().orElse(null);
        if (s == null) return new Target("Bunu açabileceğim bir ekran bulamadım.", null, List.of());
        String title = str(a, "baslik") == null ? s.name() : str(a, "baslik");
        if (s.key().equals("rapor")) {
            if (str(a, "kaynak") == null || str(a, "satir") == null || str(a, "olcu") == null) return new Target("Raporlar açılıyor.", "/raporlar", List.of());
            String url = "/raporlar?kaynak=" + enc(str(a, "kaynak")) + "&satir=" + enc(str(a, "satir")) + "&olcu=" + enc(str(a, "olcu"))
                    + (str(a, "sutun") == null ? "" : "&sutun=" + enc(str(a, "sutun"))) + (str(a, "donem") == null ? "" : "&donem=" + enc(str(a, "donem")));
            return new Target(title + " açılıyor.", url, List.of());
        }
        if (s.key().equals("otomasyon_kural")) {
            // Kural kaydedilmez: form dolu açılır, yönetici gözden geçirip kendisi kaydeder
            String key = str(a, "tetik");
            if (key == null || triggers().stream().noneMatch(t -> key.equals(t.get("key")))) return new Target("Yeni otomasyon kuralı: ne olunca çalışacağını seçin.", "/ayarlar/otomasyon?s=yeni", List.of());
            List<String> more = new ArrayList<>();
            if (a.get("gun") instanceof Number n && n.intValue() >= 0 && n.intValue() <= 3650) more.add("gun=" + n.intValue());
            if (a.get("tutar") instanceof Number n && n.doubleValue() >= 0) more.add("tutar=" + new java.math.BigDecimal(n.toString()).stripTrailingZeros().toPlainString());
            if (str(a, "eylem") != null && List.of("NOTIFY", "EMAIL_CUSTOMER", "EMAIL", "WEBHOOK", "ORDER").contains(str(a, "eylem"))) more.add("eylem=" + str(a, "eylem"));
            return new Target(title + ": form hazır, gözden geçirip kaydedin.", "/ayarlar/otomasyon?s=" + enc("yeni:" + key) + (more.isEmpty() ? "" : "&" + String.join("&", more)), List.of());
        }
        if (s.findPath() != null) {
            String q = str(a, "q");
            if (q == null) return new Target(s.name() + " için bir ad ya da numara yazın.", null, List.of());
            List<Found> found = find(s.findPath(), s.findTitle(), q);
            if (found == null) return new Target("Bu kayıtları görme yetkiniz yok.", null, List.of());
            String tail = s.key().equals("musteri") ? (str(a, "islem") != null ? "?s=" + enc(str(a, "islem")) : str(a, "sekme") != null ? "?t=" + enc(str(a, "sekme")) : "") : "";
            if (found.size() == 1) return new Target(found.get(0).title() + " açılıyor.", s.recordPath().replace("{id}", String.valueOf(found.get(0).id())) + tail, List.of());
            if (found.isEmpty()) {
                // Yanlış yazılmış olabilir: yapay zekâya sorulmaz, Derlip kendi içinde daha gevşek arar ve bulduklarını seçenek olarak gösterir
                List<Choice> near = new ArrayList<>();
                for (Found f : nearly(s.findPath(), s.findTitle(), q)) near.add(new Choice(f.title(), s.recordPath().replace("{id}", String.valueOf(f.id())) + tail));
                near.add(new Choice("Listeyi aç", s.path()));
                return new Target(near.size() > 1 ? "“" + q + "” bulunamadı; bunlardan biri mi?" : "“" + q + "” ile eşleşen kayıt bulunamadı.", null, near);
            }
            List<Choice> choices = new ArrayList<>();
            for (Found f : found) choices.add(new Choice(f.title(), s.recordPath().replace("{id}", String.valueOf(f.id())) + tail));
            choices.add(new Choice("Hepsini listede göster", s.path() + "?q=" + enc(q)));
            return new Target("“" + q + "” ile birden çok kayıt eşleşti; hangisi?", null, choices);
        }
        List<String> params = new ArrayList<>();
        if (str(a, "q") != null) params.add("q=" + enc(str(a, "q")));
        if (str(a, "durum") != null && str(a, "durum").matches("[A-Za-z_]{1,20}")) params.add("f=" + str(a, "durum"));
        // Yeni kayıt formunda müşteri seçili gelsin: adı Derlip arar, tek eşleşme varsa kullanılır
        if (str(a, "musteri") != null && s.key().endsWith("_yeni") && access.can(Access.MUSTERI)) {
            List<Found> found = find("/api/customers/page", "title", str(a, "musteri"));
            if (found != null && found.size() == 1) params.add("musteri=" + found.get(0).id());
            else if (found != null && found.size() > 1) {
                List<Choice> choices = new ArrayList<>();
                for (Found f : found) choices.add(new Choice(f.title(), s.path() + "?musteri=" + f.id()));
                return new Target(title + ": hangi müşteri için?", null, choices);
            }
        }
        return new Target(title + " açılıyor.", s.path() + (params.isEmpty() ? "" : "?" + String.join("&", params)), List.of());
    }
}
