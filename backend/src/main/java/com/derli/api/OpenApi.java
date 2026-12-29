package com.derli.api;

import com.derli.common.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Dışarıya açık API (/api/v1): başka programların (internet sitesi, e-ticaret, muhasebe) Derlip'e bağlandığı kapı.
 * Buradaki adresler sabittir ve değişmeyeceğine söz verilir; her biri programın kendi ucuna {@link Inner} ile gider,
 * yani anahtarın rolü neye izin veriyorsa o olur. Yeni adres ENDPOINTS'e yazılır; belge sayfası kendiliğinden görür.
 */
@RestController
public class OpenApi {
    /** path ve to içinde {id} aynı adla eşleşir. list: sayfalı liste (q, f, sort, desc, page, size parametreleri). body: örnek gövde. */
    public record Endpoint(String method, String path, String to, String group, String title, String desc, boolean list, String body) {
        Pattern pattern() {
            return Pattern.compile(path.replaceAll("\\{[a-z]+}", "([^/]+)"));
        }
    }

    private static Endpoint get(String path, String to, String group, String title, String desc) {
        return new Endpoint("GET", path, to, group, title, desc, to.endsWith("/page"), null);
    }

    private static Endpoint post(String path, String to, String group, String title, String desc, String body) {
        return new Endpoint("POST", path, to, group, title, desc, false, body);
    }

    public static final List<Endpoint> ENDPOINTS = List.of(
            get("/customers", "/api/customers/page", "Müşteriler", "Müşteri listesi", "f: tumu, borclu, gecikmis, pasif. Her kayıtta bakiye ve gecikmiş borç vardır."),
            get("/customers/{id}", "/api/customers/{id}", "Müşteriler", "Müşteri kartı", ""),
            post("/customers", "/api/customers", "Müşteriler", "Müşteri aç", "", "{\"title\": \"Örnek Ticaret Ltd.\", \"taxNo\": \"1234567890\", \"phone\": \"0312 000 00 00\", \"email\": \"bilgi@ornek.com\", \"city\": \"Ankara\", \"paymentDays\": 30, \"active\": true}"),
            new Endpoint("PUT", "/customers/{id}", "/api/customers/{id}", "Müşteriler", "Müşteri kartını güncelle", "Gövde, müşteri açarkenki alanların tamamıdır.", false, null),
            get("/customers/{id}/ledger", "/api/customers/{id}/ledger", "Müşteriler", "Hesap hareketleri", "Rolde \"Hesap hareketlerini görür\" izni gerekir."),
            post("/customers/{id}/payments", "/api/customers/{id}/payments", "Müşteriler", "Tahsilat gir", "Rolde \"Tahsilat girer\" izni gerekir. methodId, tanım listesindeki ödeme yöntemidir. linkKind ve linkId ile belgeye bağlanır.",
                    "{\"amount\": 1500.00, \"methodId\": 12, \"date\": \"2027-01-15\", \"note\": \"Havale\", \"linkKind\": \"INVOICE\", \"linkId\": 345}"),
            get("/products", "/api/products/page", "Ürünler", "Ürün ve hizmet listesi", "f: aktif, azalan, biten, pasif."),
            get("/products/{id}", "/api/products/{id}", "Ürünler", "Ürün kartı", "Stok miktarı stockQty alanındadır."),
            get("/tickets", "/api/tickets/page", "Teknik servis", "Servis kayıtları", "f: ALL, ACTIVE, URGENT, UNASSIGNED, TO_INVOICE."),
            get("/tickets/{id}", "/api/tickets/{id}", "Teknik servis", "Servis kaydı", ""),
            post("/tickets", "/api/tickets", "Teknik servis", "Servis kaydı aç", "typeId, tanım listesindeki servis türüdür (TICKET_TYPE).", "{\"customerId\": 42, \"typeId\": 7, \"priority\": \"NORMAL\", \"complaint\": \"Kâğıt sıkıştırıyor\"}"),
            get("/sales", "/api/sales/page", "Satış", "Teklifler ve satışlar", ""),
            get("/sales/{id}", "/api/sales/{id}", "Satış", "Teklif ya da satış", ""),
            post("/sales", "/api/sales", "Satış", "Teklif ya da satış aç", "quote: teklif olarak kaydeder. moveStock: ürünleri stoktan düşer.",
                    "{\"customerId\": 42, \"quote\": true, \"moveStock\": false, \"lines\": [{\"productId\": 15, \"qty\": 2, \"unitPrice\": 850.00, \"vatRate\": 20}]}"),
            get("/invoices", "/api/invoices/page", "Satış", "Faturalar", "f: hepsi, acik, geciken, odenen, taslak. from ve to ile tarih aralığı."),
            get("/invoices/{id}", "/api/invoices/{id}", "Satış", "Fatura", ""),
            get("/suppliers", "/api/suppliers", "Satınalma", "Tedarikçiler", ""),
            get("/purchases", "/api/purchases/page", "Satınalma", "Alış faturaları", ""),
            get("/incoming-invoices", "/api/incoming", "Satınalma", "Gelen faturalar", "status: NEW (alışa çevrilmeyi bekleyen), DONE, IGNORED."),
            get("/incoming-invoices/{id}", "/api/incoming/{id}", "Satınalma", "Gelen fatura", "Tedarikçi, tutar ve kalemler."),
            get("/channel-orders", "/api/channels/orders", "Satış", "Pazaryeri ve e-ticaret siparişleri", "status: NEW (ürünü seçilmeyi bekleyen), DONE (satışa dönen), IGNORED."),
            get("/channel-orders/{id}", "/api/channels/orders/{id}", "Satış", "Kanal siparişi", "Alıcı, tutar ve kalemler."),
            get("/work-plan", "/api/staff/places", "İnsan kaynakları", "Çalışma planı", "Haftalık plan: kim hangi gün nerede. from: haftanın bir günü (YYYY-AA-GG)."),
            get("/work-plan/today", "/api/staff/places/today", "İnsan kaynakları", "Bugün kim nerede", ""),
            get("/job-openings", "/api/recruit/openings", "İnsan kaynakları", "Açık pozisyonlar", "f: acik, kapali, hepsi."),
            get("/candidates", "/api/recruit/candidates/page", "İnsan kaynakları", "İşe alım adayları", "f: acik, alinan, elenen, hepsi."),
            get("/production/shortage", "/api/production/shortage", "Üretim", "Eksik malzemeler", "Açık üretim emirleri için stokta yetmeyen malzemeler."),
            get("/warehouse", "/api/warehouse/board", "Stok", "Depo işleri", "Bekleyen mal kabulü, sevk bekleyen satışlar, azalan ve hareketsiz ürün sayısı."),
            get("/warehouse/idle", "/api/warehouse/idle", "Stok", "Hareketsiz stok", "days: kaç gündür çıkışı olmayanlar (varsayılan 90)."),
            get("/definitions", "/api/lookup/definitions", "Genel", "Tanım listeleri", "Servis türü, ödeme yöntemi, ürün türü gibi listelerin kayıtları; kayıt açarken gereken numaralar buradadır."),
            get("/report-sources", "/api/pivot/sources", "Raporlar", "Rapor kaynakları", "Kaynaklar, boyutları ve ölçüleri."),
            new Endpoint("POST", "/reports/run", "/api/pivot/run", "Raporlar", "Rapor çalıştır", "Kaynağı satıra ve sütuna göre gruplar. Kayıt değiştirmez; yalnızca okuyan anahtar da çağırır.", true,
                    "{\"source\": \"satis\", \"rows\": \"ay\", \"cols\": null, \"measure\": \"tutar\", \"from\": \"2027-01-01\", \"to\": \"2027-12-31\"}"));

    private final Inner inner;
    private final Tools tools;
    private final tools.jackson.databind.ObjectMapper json;

    OpenApi(Inner inner, Tools tools, tools.jackson.databind.ObjectMapper json) {
        this.json = json;
        this.inner = inner;
        this.tools = tools;
    }

    @RequestMapping("/api/v1/**")
    ResponseEntity<byte[]> call(HttpServletRequest req, @RequestParam Map<String, String> query, @RequestBody(required = false) String body) {
        String path = req.getRequestURI().substring("/api/v1".length());
        for (Endpoint e : ENDPOINTS) {
            Matcher m = e.pattern().matcher(path);
            if (!e.method().equals(req.getMethod()) || !m.matches()) continue;
            // Raporu çalıştırmak POST'tur ama okumadır; onun dışında her POST ve PUT kayıt değiştirir
            boolean writes = !e.method().equals("GET") && !e.list();
            if (writes && !Boolean.TRUE.equals(req.getAttribute(KeyAuth.WRITES))) throw new ApiException(HttpStatus.FORBIDDEN, "Bu anahtar yalnızca okur; kayıt açamaz ve değiştiremez");
            String to = e.to();
            List<String> names = new ArrayList<>();
            Matcher n = Pattern.compile("\\{([a-z]+)}").matcher(e.path());
            while (n.find()) names.add(n.group(1));
            for (int i = 0; i < names.size(); i++) {
                if (!m.group(i + 1).matches("[0-9]{1,18}")) throw ApiException.notFound("Kayıt");
                to = to.replace("{" + names.get(i) + "}", m.group(i + 1));
            }
            Inner.Result r = inner.call(e.method(), to, query, body == null || body.isBlank() ? null : body);
            byte[] out = r.body();
            // Anahtar "kişisel alanları gizle" ile açıldıysa telefon, e-posta, adres, kimlik numarası ve notlar cevaptan çıkarılır
            if (r.ok() && out.length > 0 && Boolean.TRUE.equals(req.getAttribute(KeyAuth.HIDE))) out = json.writeValueAsBytes(tools.strip(json.readValue(out, Object.class)));
            return ResponseEntity.status(r.status()).contentType(MediaType.APPLICATION_JSON).body(out);
        }
        throw new ApiException(HttpStatus.NOT_FOUND, "Böyle bir adres yok; adres listesi belgede");
    }

    /** Belge sayfasının verisi: adresler ve yapay zekâ araçları. Sır içermez, herkese açıktır. */
    @GetMapping("/api/public/api-docs")
    Map<String, Object> docs() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("endpoints", ENDPOINTS.stream().map(e -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("method", e.method());
            row.put("path", "/api/v1" + e.path());
            row.put("group", e.group());
            row.put("title", e.title());
            row.put("desc", e.desc());
            row.put("list", e.list() && e.method().equals("GET"));
            row.put("writes", !e.method().equals("GET") && !e.list());
            row.put("body", e.body());
            return row;
        }).toList());
        out.put("tools", tools.all.stream().map(t -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", t.name());
            row.put("title", t.title());
            row.put("desc", t.desc());
            row.put("write", t.write());
            return row;
        }).toList());
        return out;
    }
}
