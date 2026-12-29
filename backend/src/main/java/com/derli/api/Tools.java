package com.derli.api;

import com.derli.common.ApiException;
import com.derli.security.Access;
import com.derli.settings.Modules;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Yapay zekânın kullandığı araçlar: MCP sunucusu ve program içindeki "soruyla sor" kutusu aynı listeyi kullanır.
 * Her araç programın var olan bir ucunu {@link Inner} ile çağırır; yetki, uygulama ve şube denetimi o uçta yapılır, burada yeniden yazılmaz.
 * Yazan araç (write) yalnızca taslak ya da kayıt açar: fatura kesmek, tahsilat girmek, stok oynatmak araç olarak verilmez.
 * Yeni uygulama kendi aracını bu listeye ekler; MCP, kutu ve belge sayfası kendiliğinden görür.
 */
@Component
@SuppressWarnings("unchecked")
public class Tools {
    public interface Fn {
        Object run(Map<String, Object> args, Tools t);
    }

    /** area: aracın ait olduğu yetki bölümü (liste gösterimi için; asıl denetim uçtadır). schema: JSON Schema. */
    public record Tool(String name, String title, String desc, String area, boolean write, Map<String, Object> schema, Fn run) {}

    /** Aracın kullanıcıya dönen hatası (yetki yok, kayıt yok, eksik bilgi). */
    public static class Failed extends RuntimeException {
        public Failed(String message) {
            super(message);
        }
    }

    private final Inner inner;
    private final ObjectMapper json;
    private final Access access;
    private final Modules modules;

    private final org.springframework.jdbc.core.simple.JdbcClient jdbc;

    Tools(Inner inner, ObjectMapper json, Access access, Modules modules, org.springframework.jdbc.core.simple.JdbcClient jdbc) {
        this.jdbc = jdbc;
        this.inner = inner;
        this.json = json;
        this.access = access;
        this.modules = modules;
    }

    // ---- Şema yardımcıları

    private static Map<String, Object> p(String type, String desc) {
        return Map.of("type", type, "description", desc);
    }

    private static Map<String, Object> pick(String desc, String... values) {
        return Map.of("type", "string", "description", desc, "enum", List.of(values));
    }

    private static Map<String, Object> schema(List<String> required, Object... nameThenProp) {
        Map<String, Object> props = new LinkedHashMap<>();
        for (int i = 0; i < nameThenProp.length; i += 2) props.put((String) nameThenProp[i], nameThenProp[i + 1]);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("type", "object");
        out.put("properties", props);
        out.put("required", required);
        out.put("additionalProperties", false);
        return out;
    }

    private static final Map<String, Object> ID = schema(List.of("id"), "id", p("integer", "Kaydın numarası (id)"));
    private static final Object Q = p("string", "Aranacak söz: ad, unvan, numara, telefon gibi. Boş bırakılırsa hepsi"), PAGE = p("integer", "Sayfa, 0'dan başlar. Sonuç bir sayfaya sığmadıysa sonraki sayfa istenir"),
            FROM = p("string", "Başlangıç tarihi, YYYY-AA-GG"), TO = p("string", "Bitiş tarihi, YYYY-AA-GG"), CUSTOMER = p("integer", "Yalnızca bu müşterinin kayıtları (müşteri id)");

    // ---- Çağrı yardımcıları

    private Object read(Inner.Result r) {
        Object body = r.body().length == 0 ? Map.of() : parse(r.text());
        if (r.ok()) return body;
        String message = body instanceof Map<?, ?> m && m.get("message") != null ? String.valueOf(m.get("message")) : "İşlem yapılamadı";
        throw new Failed(message);
    }

    private Object parse(String text) {
        try {
            return json.readValue(text, Object.class);
        } catch (RuntimeException e) {
            return Map.of("metin", text);
        }
    }

    Object get(String path, Map<String, String> query) {
        return read(inner.get(path, query));
    }

    Object post(String path, Object body) {
        return read(inner.call("POST", path, Map.of(), json.writeValueAsString(body)));
    }

    private static String str(Map<String, Object> a, String key) {
        Object v = a.get(key);
        return v == null || String.valueOf(v).isBlank() ? null : String.valueOf(v).trim();
    }

    private static long id(Map<String, Object> a, String key) {
        Object v = a.get(key);
        if (v instanceof Number n) return n.longValue();
        try {
            return Long.parseLong(String.valueOf(v).trim());
        } catch (RuntimeException e) {
            throw new Failed(key + " sayı olmalı");
        }
    }

    /** Sayfalı listeyi çağırır; sayfa başına 20 kayıt. Süzgeç sayıları ve grafik verisi araca dönmez, yalnızca kayıtlar, toplam ve tutar toplamları. */
    @SuppressWarnings("unchecked")
    private Object list(String path, Map<String, Object> a, String filterArg) {
        Map<String, String> q = new LinkedHashMap<>();
        q.put("size", "20");
        if (a.get("sayfa") != null) q.put("page", String.valueOf(id(a, "sayfa")));
        if (str(a, "q") != null) q.put("q", str(a, "q"));
        if (str(a, filterArg) != null) q.put("f", str(a, filterArg));
        if (str(a, "baslangic") != null) q.put("from", str(a, "baslangic"));
        if (str(a, "bitis") != null) q.put("to", str(a, "bitis"));
        if (a.get("musteriId") != null) q.put("customerId", String.valueOf(id(a, "musteriId")));
        Map<String, Object> page = (Map<String, Object>) get(path, q);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("toplamKayit", page.get("total"));
        out.put("kayitlar", page.get("rows"));
        if (page.get("facets") instanceof Map<?, ?> f && f.get("sums") != null) out.put("toplamlar", f.get("sums"));
        return out;
    }

    // ---- Araçlar

    public final List<Tool> all = List.of(
            new Tool("musteri_ara", "Müşteri ara", "Müşterileri arar ve listeler. Her kayıtta bakiye (balance: müşterinin bize borcu) ve gecikmiş borç (overdue) bulunur; 'toplamlar' süzülen bütün müşterilerin toplamıdır.",
                    Access.MUSTERI, false, schema(List.of(), "q", Q, "durum", pick("Süzgeç", "tumu", "borclu", "gecikmis", "pasif"), "sayfa", PAGE),
                    (a, t) -> t.list("/api/customers/page", a, "durum")),
            new Tool("musteri_getir", "Müşteri kartı", "Bir müşterinin kartı: unvan, iletişim, vade, bakiye.", Access.MUSTERI, false, ID, (a, t) -> t.get("/api/customers/" + id(a, "id"), Map.of())),
            new Tool("musteri_ozet", "Müşteri özeti", "Bir müşterinin bu yılki alışverişi, açık servis kayıtları, son 12 ayın borç ve ödeme akışı, en çok aldıkları.", Access.MUSTERI, false, ID,
                    (a, t) -> t.get("/api/customers/" + id(a, "id") + "/summary", Map.of())),
            new Tool("musteri_hesap_hareketleri", "Hesap hareketleri", "Bir müşterinin son hesap hareketleri (borç, tahsilat, yürüyen bakiye). En yeni 60 hareket döner.", Access.MUSTERI, false, ID, (a, t) -> {
                Object rows = t.get("/api/customers/" + id(a, "id") + "/ledger", Map.of());
                if (rows instanceof List<?> l && l.size() > 60) return Map.of("not", "Toplam " + l.size() + " hareketten en yeni 60'ı", "hareketler", byDate(l).subList(l.size() - 60, l.size()));
                return rows;
            }),
            new Tool("alacak_yaslari", "Alacakların yaşı", "Borçlu müşterilerin, son hareketlerinin üstünden geçen süreye göre dilimleri: kaç müşteri, ne kadar alacak.", Access.MUSTERI, false, schema(List.of()),
                    (a, t) -> t.get("/api/customers/aging", Map.of())),
            new Tool("urun_ara", "Ürün ara", "Ürünleri ve hizmetleri arar: stok miktarı (stockQty), satış fiyatı, azalan ve biten ürünler.", Access.STOK, false,
                    schema(List.of(), "q", Q, "durum", pick("Süzgeç", "aktif", "azalan", "biten", "pasif"), "sayfa", PAGE), (a, t) -> t.list("/api/products/page", a, "durum")),
            new Tool("urun_getir", "Ürün kartı", "Bir ürünün kartı: stok, fiyat, birim.", Access.STOK, false, ID, (a, t) -> t.get("/api/products/" + id(a, "id"), Map.of())),
            new Tool("servis_kayitlari", "Servis kayıtları", "Servis kayıtlarını arar. ACTIVE açık kayıtlar, URGENT acil, UNASSIGNED atanmamış, TO_INVOICE tamamlanmış ama faturalanmamış.", Access.SERVIS, false,
                    schema(List.of(), "q", Q, "durum", pick("Süzgeç", "ALL", "ACTIVE", "URGENT", "UNASSIGNED", "TO_INVOICE"), "musteriId", CUSTOMER, "sayfa", PAGE), (a, t) -> t.list("/api/tickets/page", a, "durum")),
            new Tool("servis_getir", "Servis kaydı", "Bir servis kaydının ayrıntısı: şikâyet, yapılan iş, parçalar, durum.", Access.SERVIS, false, ID, (a, t) -> t.get("/api/tickets/" + id(a, "id"), Map.of())),
            new Tool("faturalar", "Faturalar", "Satış faturalarını arar. acik: ödenmemiş, geciken: vadesi geçmiş, odenen, taslak. 'toplamlar' süzülen faturaların toplamıdır.", Access.SATIS, false,
                    schema(List.of(), "q", Q, "durum", pick("Süzgeç", "hepsi", "acik", "geciken", "odenen", "taslak"), "musteriId", CUSTOMER, "baslangic", FROM, "bitis", TO, "sayfa", PAGE),
                    (a, t) -> t.list("/api/invoices/page", a, "durum")),
            new Tool("fatura_getir", "Fatura", "Bir faturanın kalemleri, toplamı, vadesi ve ödenen tutarı.", Access.SATIS, false, ID, (a, t) -> t.get("/api/invoices/" + id(a, "id"), Map.of())),
            new Tool("satislar", "Teklifler ve satışlar", "Teklifleri ve satışları arar.", Access.SATIS, false,
                    schema(List.of(), "q", Q, "musteriId", CUSTOMER, "baslangic", FROM, "bitis", TO, "sayfa", PAGE), (a, t) -> t.list("/api/sales/page", a, "durum")),
            new Tool("satis_getir", "Teklif ya da satış", "Bir teklifin ya da satışın kalemleri ve durumu.", Access.SATIS, false, ID, (a, t) -> t.get("/api/sales/" + id(a, "id"), Map.of())),
            new Tool("gelen_faturalar", "Gelen faturalar", "Tedarikçilerin kestiği, entegratörden gelen ya da yüklenen e-Faturalar. NEW: alışa çevrilmeyi bekleyen, DONE: alışa çevrilen, IGNORED: yok sayılan.", Access.SATINALMA, false,
                    schema(List.of(), "durum", pick("Durum", "NEW", "DONE", "IGNORED")), (a, t) -> t.get("/api/incoming", Map.of("status", a.get("durum") == null ? "NEW" : String.valueOf(a.get("durum"))))),
            new Tool("gelen_fatura_getir", "Gelen fatura", "Bir gelen faturanın tedarikçisi, tutarı ve kalemleri; kalemin hangi ürünle eşleştiği.", Access.SATINALMA, false, ID, (a, t) -> t.get("/api/incoming/" + id(a, "id"), Map.of())),
            new Tool("kanal_siparisleri", "Pazaryeri ve e-ticaret siparişleri", "Satış kanallarından (pazaryeri, e-ticaret sitesi) gelen siparişler. NEW: ürünü seçilmeyi bekleyen, DONE: satışa dönen, IGNORED: yok sayılan.", Access.SATIS, false,
                    schema(List.of(), "durum", pick("Durum", "NEW", "DONE", "IGNORED")), (a, t) -> t.get("/api/channels/orders", Map.of("status", a.get("durum") == null ? "NEW" : String.valueOf(a.get("durum"))))),
            new Tool("kanal_siparisi_getir", "Kanal siparişi", "Bir kanal siparişinin alıcısı, tutarı ve kalemleri; kalemin hangi ürünle eşleştiği.", Access.SATIS, false, ID, (a, t) -> t.get("/api/channels/orders/" + id(a, "id"), Map.of())),
            new Tool("rapor_kaynaklari", "Rapor kaynakları", "Özet rapor için kullanılabilecek kaynakları, her kaynağın boyutlarını (satır ve sütun olabilecek alanlar) ve ölçülerini listeler. rapor_calistir'dan önce çağrılır.",
                    null, false, schema(List.of()), (a, t) -> t.get("/api/pivot/sources", Map.of())),
            new Tool("rapor_calistir", "Rapor çalıştır", "Bir kaynağı satıra (ve istenirse sütuna) göre gruplayıp ölçüyü hesaplar: 'aylara göre satış', 'müşteriye göre ciro', 'teknisyene göre servis sayısı' gibi sorular bununla cevaplanır. "
                    + "Anahtarlar rapor_kaynaklari'ndan alınır. Satırlar ölçüye göre büyükten küçüğe sıralı gelir (zaman boyutunda eskiden yeniye).",
                    null, false, schema(List.of("kaynak", "satir", "olcu"), "kaynak", p("string", "Kaynağın anahtarı"), "satir", p("string", "Satır boyutunun anahtarı"), "sutun", p("string", "Sütun boyutunun anahtarı; istenmiyorsa verilmez"),
                    "olcu", p("string", "Ölçünün anahtarı"), "baslangic", FROM, "bitis", TO,
                    "suzgec", Map.of("type", "object", "description", "Boyut anahtarı ve aranan değer; örn. {\"musteri\": \"Örnek A.Ş.\"}", "additionalProperties", Map.of("type", "string"))), (a, t) -> {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("source", str(a, "kaynak"));
                body.put("rows", str(a, "satir"));
                body.put("cols", str(a, "sutun"));
                body.put("measure", str(a, "olcu"));
                body.put("from", str(a, "baslangic"));
                body.put("to", str(a, "bitis"));
                body.put("filters", a.get("suzgec") instanceof Map<?, ?> m ? m : null);
                return t.post("/api/pivot/run", body);
            }),
            new Tool("calisma_plani", "Çalışma planı", "Bugün kim nerede çalışıyor: ofiste, uzaktan, sahada, izinde olanlar ve planını yazmamış olanlar.", Access.IK, false, schema(List.of()),
                    (a, t) -> t.get("/api/staff/places/today", Map.of())),
            new Tool("acik_pozisyonlar", "Açık pozisyonlar", "İşe alım yapılan pozisyonlar: kaç aday açık, kaç kişi işe alındı.", Access.ISEALIM, false, schema(List.of()), (a, t) -> t.get("/api/recruit/openings", Map.of())),
            new Tool("adaylar", "İşe alım adayları", "Adayları arar: hangi pozisyona başvurdu, hangi aşamada. acik: süreci süren, alinan: işe alınan, elenen.", Access.ISEALIM, false,
                    schema(List.of(), "q", Q, "durum", pick("Süzgeç", "acik", "alinan", "elenen", "hepsi"), "sayfa", PAGE), (a, t) -> t.list("/api/recruit/candidates/page", a, "durum")),
            new Tool("uretim_eksik_malzeme", "Üretimde eksik malzeme", "Açık üretim emirlerinin ihtiyacına stokta yetmeyen malzemeler: gereken, stoktaki, yoldaki ve eksik miktar.", Access.URETIM, false, schema(List.of()),
                    (a, t) -> t.get("/api/production/shortage", Map.of())),
            new Tool("depo_isleri", "Depo işleri", "Bekleyen mal kabulleri (verilmiş siparişler), sevk bekleyen satışlar, azalan ve hareketsiz ürün sayısı, bugünkü giriş çıkış sayısı.", Access.STOK, false, schema(List.of()),
                    (a, t) -> t.get("/api/warehouse/board", Map.of())),
            new Tool("hareketsiz_stok", "Hareketsiz stok", "Stokta duran ama son 90 gündür hiç çıkışı olmayan ürünler, değeri büyük olan önce.", Access.STOK, false, schema(List.of()), (a, t) -> t.get("/api/warehouse/idle", Map.of())),
            new Tool("tanimlar", "Tanım listeleri", "Firmanın tanım listeleri: servis türleri, ödeme yöntemleri, ürün türleri gibi. Kayıt açarken gereken tür numaraları buradan bulunur.", null, false,
                    schema(List.of(), "tur", p("string", "Yalnızca bu listenin tanımları, örn. TICKET_TYPE, PAYMENT_METHOD, PRODUCT_TYPE")), (a, t) -> {
                List<?> rows = (List<?>) t.get("/api/lookup/definitions", Map.of());
                List<Map<String, Object>> out = new ArrayList<>();
                for (Object o : rows) {
                    Map<?, ?> d = (Map<?, ?>) o;
                    if (!Boolean.TRUE.equals(d.get("active")) || (str(a, "tur") != null && !str(a, "tur").equals(d.get("kind")))) continue;
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("id", d.get("id"));
                    row.put("tur", d.get("kind"));
                    row.put("ad", d.get("name"));
                    out.add(row);
                }
                return out;
            }),

            new Tool("musteri_ac", "Müşteri aç", "Yeni müşteri kartı açar.", Access.MUSTERI, true,
                    schema(List.of("unvan"), "unvan", p("string", "Müşterinin adı ya da unvanı"), "vergiNo", p("string", "Vergi ya da kimlik numarası"), "telefon", p("string", "Telefon"), "eposta", p("string", "E-posta"),
                            "sehir", p("string", "Şehir"), "adres", p("string", "Adres"), "not", p("string", "Not")), (a, t) -> {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("title", str(a, "unvan"));
                body.put("taxNo", str(a, "vergiNo"));
                body.put("phone", str(a, "telefon"));
                body.put("email", str(a, "eposta"));
                body.put("city", str(a, "sehir"));
                body.put("address", str(a, "adres"));
                body.put("note", str(a, "not"));
                body.put("paymentDays", 30);
                body.put("active", true);
                return t.post("/api/customers", body);
            }),
            new Tool("teklif_ac", "Teklif taslağı aç", "Müşteriye teklif taslağı açar. Teklif yalnızca taslaktır: stok düşmez, fatura kesilmez; onayı ve faturayı programda yetkili kişi yapar.", Access.SATIS, true,
                    schema(List.of("musteriId", "kalemler"), "musteriId", p("integer", "Müşteri id"), "not", p("string", "Teklif notu"),
                            "kalemler", Map.of("type", "array", "description", "Teklifin kalemleri", "items", schema(List.of("miktar", "birimFiyat"), "urunId", p("integer", "Ürün id; listede olmayan kalemde verilmez"),
                                    "aciklama", p("string", "Kalemin açıklaması; ürün verilmediyse zorunlu"), "miktar", p("number", "Miktar"), "birimFiyat", p("number", "KDV hariç birim fiyat"), "kdv", p("integer", "KDV oranı, yüzde")))), (a, t) -> {
                List<Map<String, Object>> lines = new ArrayList<>();
                if (a.get("kalemler") instanceof List<?> l) for (Object o : l) {
                    Map<?, ?> k = (Map<?, ?>) o;
                    Map<String, Object> line = new LinkedHashMap<>();
                    line.put("productId", k.get("urunId"));
                    line.put("description", k.get("aciklama"));
                    line.put("qty", k.get("miktar"));
                    line.put("unitPrice", k.get("birimFiyat"));
                    line.put("vatRate", k.get("kdv"));
                    lines.add(line);
                }
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("customerId", id(a, "musteriId"));
                body.put("note", str(a, "not"));
                body.put("quote", true);
                body.put("moveStock", false);
                body.put("lines", lines);
                return t.post("/api/sales", body);
            }),
            new Tool("servis_kaydi_ac", "Servis kaydı aç", "Müşteri için yeni servis kaydı açar. Tür verilmezse firmanın ilk servis türü kullanılır.", Access.SERVIS, true,
                    schema(List.of("musteriId", "sikayet"), "musteriId", p("integer", "Müşteri id"), "sikayet", p("string", "Müşterinin şikâyeti ya da istenen iş"), "cihazId", p("integer", "Müşteri cihazı id; bilinmiyorsa verilmez"),
                            "turId", p("integer", "Servis türü id (tanimlar aracında TICKET_TYPE)"), "acil", p("boolean", "Acil mi")), (a, t) -> {
                Object type = a.get("turId");
                if (type == null) for (Object o : (List<?>) t.get("/api/lookup/definitions", Map.of())) {
                    Map<?, ?> d = (Map<?, ?>) o;
                    if ("TICKET_TYPE".equals(d.get("kind")) && Boolean.TRUE.equals(d.get("active"))) { type = d.get("id"); break; }
                }
                if (type == null) throw new Failed("Tanımlı servis türü yok");
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("customerId", id(a, "musteriId"));
                body.put("deviceId", a.get("cihazId"));
                body.put("typeId", type);
                body.put("priority", Boolean.TRUE.equals(a.get("acil")) ? "URGENT" : "NORMAL");
                body.put("complaint", str(a, "sikayet"));
                return t.post("/api/tickets", body);
            }),
            new Tool("not_ekle", "Kayda not ekle", "Bir kaydın Notlar sekmesine not düşer.", null, true,
                    schema(List.of("kayit", "id", "metin"), "kayit", pick("Kaydın türü", "CUSTOMER", "TICKET", "SALE", "INVOICE"), "id", p("integer", "Kaydın id'si"), "metin", p("string", "Not")),
                    (a, t) -> {
                        if (!List.of("CUSTOMER", "TICKET", "SALE", "INVOICE").contains(str(a, "kayit"))) throw new Failed("Kayıt türü geçersiz");
                        if (str(a, "metin") == null) throw new Failed("Not boş olamaz");
                        return t.post("/api/comments/" + str(a, "kayit") + "/" + id(a, "id"), Map.of("body", str(a, "metin")));
                    }));

    @SuppressWarnings("unchecked")
    private static List<Object> byDate(List<?> rows) {
        List<Object> out = new ArrayList<>(rows);
        out.sort((x, y) -> String.valueOf(((Map<String, Object>) x).getOrDefault("date", "")).compareTo(String.valueOf(((Map<String, Object>) y).getOrDefault("date", ""))));
        return out;
    }

    /** Kullanıcının kullanabildiği araçlar: bölümünü görmediği ve uygulaması kapalı araç listelenmez. */
    public List<Tool> visible(boolean withWrites) {
        return all.stream().filter(t -> withWrites || !t.write()).filter(t -> t.area() == null ? access.office() : sees(t)).toList();
    }

    private boolean sees(Tool t) {
        String module = Access.AREAS.stream().filter(a -> a.key().equals(t.area())).findFirst().map(Access.Area::module).orElse(null);
        if (module != null && !modules.has(module)) return false;
        return t.write() ? access.writes(t.area()) : access.can(t.area());
    }

    /** Aracı çalıştırır ve sonucu kısaltılmış JSON metni olarak döner. */
    public String call(String name, Map<String, Object> args, boolean withWrites) {
        return call(name, args, withWrites, false);
    }

    /**
     * Gizlenebilen bilgi grupları (veri azaltma). Firma hangilerinin gizleneceğini Ayarlar > API ve yapay zekâ'dan seçer (assistant_config.hidden_groups);
     * seçilenler "soruyla sor" kutusunda yapay zekâ hizmetine ve "kişisel bilgileri gizle" ile açılmış bağlantılara (MCP, API) verilmez.
     * fields: alan adının sonu (küçük harfle); "customerTaxNo" da "taxNo" da "taxno" ile yakalanır. Yeni kişisel alan eklenince buraya yazılır.
     */
    public record Group(String key, String name, String desc, boolean byDefault, List<String> fields) {}
    public static final List<Group> GROUPS = List.of(
            new Group("iletisim", "Telefon ve e-posta", "Müşterinin, yetkili kişilerin ve tedarikçinin telefonu ve e-postası", true, List.of("phone", "email", "contacts", "contactname")),
            new Group("adres", "Adres", "Açık adres ve ilçe", true, List.of("address", "district")),
            new Group("kimlik", "Kimlik ve vergi numarası", "Kimlik numarası, vergi numarası ve vergi dairesi", true, List.of("taxno", "taxoffice", "identityno")),
            new Group("banka", "Banka hesabı", "Gönderen hesap, IBAN ve muhasebe kodu", true, List.of("senderaccount", "iban", "accountingcode")),
            new Group("not", "Serbest notlar", "Kayıtlara elle yazılan notlar; içinde her şey olabilir", true, List.of("note", "notes")),
            new Group("sehir", "Şehir", "Müşterinin şehri", false, List.of("city")),
            new Group("maliyet", "Maliyet", "Ürünün alış maliyeti ve satışın birim maliyeti", false, List.of("avgcost", "unitcost", "cost")),
            new Group("calisan", "Çalışan adları", "Teknisyenin, kaydı açanın ve müşteriyi kazananın adı", false, List.of("technicianname", "createdby", "wonbyname", "username")),
            new Group("sikayet", "Servis kaydının metni", "Müşterinin şikâyeti ve yapılan işin açıklaması", false, List.of("complaint", "resolution")));

    /** Firmanın gizlenmesini seçtiği alan adları; istek başına bir kez okunur. */
    private java.util.Set<String> hidden() {
        var req = org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
        if (req != null && req.getAttribute("derli.gizli", 0) instanceof java.util.Set<?> cached) return (java.util.Set<String>) cached;
        List<String> chosen = List.of(jdbc.sql("select hidden_groups from assistant_config where id = 1").query(String.class).single().split(","));
        java.util.Set<String> out = new java.util.HashSet<>();
        GROUPS.stream().filter(g -> chosen.contains(g.key())).forEach(g -> out.addAll(g.fields()));
        if (req != null) req.setAttribute("derli.gizli", out, 0);
        return out;
    }

    private static boolean hides(java.util.Set<String> hidden, Object key) {
        String k = String.valueOf(key).toLowerCase(java.util.Locale.ROOT);
        for (String f : hidden) if (k.endsWith(f)) return true;
        return false;
    }

    /** minimal: kişisel iletişim ve kimlik alanları sonuçtan çıkarılır. */
    public String call(String name, Map<String, Object> args, boolean withWrites, boolean minimal) {
        Tool tool = all.stream().filter(t -> t.name().equals(name)).findFirst().orElseThrow(() -> new Failed("Böyle bir araç yok: " + name));
        if (tool.write() && !withWrites) throw new Failed("Bu bağlantı yalnızca okur; kayıt açamaz");
        try {
            return json.writeValueAsString(slim(tool.run().run(args == null ? Map.of() : args, this), minimal ? hidden() : java.util.Set.of()));
        } catch (ApiException e) {
            throw new Failed(e.getMessage());
        }
    }

    /** Boş alanları atar, çok uzun metni ve listeyi kısaltır: modele giden veri küçük kalsın. */
    /** Firmanın gizlediği alanları çıkarır, başka hiçbir şeyi değiştirmez (dışarıya açık API'nin cevabı için). */
    public Object strip(Object v) {
        return strip(v, hidden());
    }

    private static Object strip(Object v, java.util.Set<String> hidden) {
        if (v instanceof Map<?, ?> m) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (var e : m.entrySet()) if (!hides(hidden, e.getKey())) out.put(String.valueOf(e.getKey()), strip(e.getValue(), hidden));
            return out;
        }
        if (v instanceof List<?> l) return l.stream().map(x -> strip(x, hidden)).collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        return v;
    }

    private static Object slim(Object v, java.util.Set<String> hidden) {
        if (v instanceof Map<?, ?> m) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (var e : m.entrySet()) {
                if (hides(hidden, e.getKey())) continue;
                Object s = slim(e.getValue(), hidden);
                if (s == null || (s instanceof String x && x.isEmpty()) || (s instanceof List<?> l && l.isEmpty()) || (s instanceof Map<?, ?> mm && mm.isEmpty())) continue;
                out.put(String.valueOf(e.getKey()), s);
            }
            return out;
        }
        if (v instanceof List<?> l) {
            List<Object> out = new ArrayList<>();
            for (Object o : l.size() > 100 ? l.subList(0, 100) : l) out.add(slim(o, hidden));
            if (l.size() > 100) out.add(Map.of("not", "Liste kısaltıldı: toplam " + l.size() + " satır"));
            return out;
        }
        if (v instanceof String s && s.length() > 1200) return s.substring(0, 1200) + "…";
        return v;
    }
}
