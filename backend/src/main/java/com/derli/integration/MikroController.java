package com.derli.integration;

import com.derli.common.ApiException;
import com.derli.settings.SettingsController;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Types;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * Mikro'ya (Fly/Jump API) müşteri kartı ve satış faturası gönderir. API müşterinin Mikro bilgisayarında çalışır.
 * Alan adları Mikro'nun açık API belgesinden alındı; gerçek kurulumda henüz denenmedi. Tahsilat ve alış Excel ile aktarılır.
 */
@RestController
@RequestMapping("/api/accounting/mikro")
public class MikroController {
    private static final DateTimeFormatter TR = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final String TARGET = "MIKRO";
    private final JdbcClient jdbc;
    private final SettingsController settings;
    private final String url, key, company, user, password;
    private final RestClient http;

    MikroController(JdbcClient jdbc, SettingsController settings, @Value("${derli.mikro.url}") String url, @Value("${derli.mikro.api-key}") String key, @Value("${derli.mikro.company}") String company,
                    @Value("${derli.mikro.user}") String user, @Value("${derli.mikro.password}") String password) {
        this.jdbc = jdbc;
        this.settings = settings;
        this.url = url;
        this.key = key;
        this.company = company;
        this.user = user;
        this.password = password;
        this.http = url.isBlank() ? null : EInvoiceProvider.client(url).build();
    }

    public record Item(Long id, String no, LocalDate date, String title, BigDecimal total, String status, String message) {}
    public record State(boolean connected, List<Item> items) {}
    public record Result(int sent, int failed, String message) {}
    record Line(String name, BigDecimal qty, BigDecimal net, int vatRate, boolean goods, String code) {}
    record Head(Long id, String no, LocalDate date, LocalDate due, BigDecimal vat, String withholding, Long customerId, String code, String title, String taxNo, String taxOffice, String address, String district,
                String city, String phone, String email) {}

    @GetMapping
    State state(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return new State(http != null, jdbc.sql("""
                select i.id, i.no, i.issue_date as date, c.title, i.payable as total, p.status, p.message from invoice i join customer c on c.id = i.customer_id
                left join accounting_push p on p.target = 'MIKRO' and p.kind = 'INVOICE' and p.record_id = i.id
                where i.status = 'ISSUED' and i.issue_date between :f and :t order by i.issue_date, i.id
                """).param("f", from).param("t", to).query(Item.class).list());
    }

    /** Gönderilmemiş faturaları sırayla yollar. Bağlantı koparsa durur; yarım kalan fatura elle doğrulanana kadar yeniden gitmez. */
    @PostMapping("/send")
    Result send(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        if (http == null) throw ApiException.rule("Mikro bağlantısı tanımlı değil. Kurulum yapan kişi adres ve anahtarı girmeli.");
        int sent = 0, failed = 0;
        for (Item i : state(from, to).items()) {
            if ("SENT".equals(i.status()) || "SENDING".equals(i.status())) continue;
            try {
                push(i.id());
                sent++;
            } catch (EInvoiceProvider.Rejected e) {
                failed++;
            } catch (EInvoiceProvider.Unreachable e) {
                return new Result(sent, failed, "Mikro yanıt vermedi. " + i.no() + " gitmiş olabilir, Mikro'dan kontrol edip işaretleyin.");
            }
        }
        return new Result(sent, failed, null);
    }

    /** Yanıtı alınamayan faturanın sonucunu kullanıcı bildirir. */
    @PostMapping("/{id}/resolve/{sent}")
    void resolve(@PathVariable Long id, @PathVariable boolean sent) {
        if (jdbc.sql("update accounting_push set status = :s, message = null where target = 'MIKRO' and kind = 'INVOICE' and record_id = :i and status = 'SENDING'").param("s", sent ? "SENT" : "FAILED")
                .param("i", id).update() == 0) throw ApiException.rule("Bu faturada bekleyen bir gönderim yok");
    }

    private void push(Long id) {
        Head h = jdbc.sql("""
                select i.id, coalesce(e.official_no, i.no) as no, i.issue_date as date, i.due_date as due, i.vat, i.withholding_code as withholding, c.id as customer_id, c.accounting_code as code, c.title, c.tax_no,
                       c.tax_office, c.address, c.district, c.city, c.phone, c.email
                from invoice i join customer c on c.id = i.customer_id left join einvoice e on e.invoice_id = i.id where i.id = :i
                """).param("i", id).query(Head.class).single();
        List<Line> lines = jdbc.sql("""
                select l.description as name, l.qty, l.net, l.vat_rate, l.product_id is not null as goods, p.accounting_code as code
                from invoice_line l left join product p on p.id = l.product_id where l.invoice_id = :i order by l.id
                """).param("i", id).query(Line.class).list();
        String service = settings.get().serviceAccountingCode();
        mark("INVOICE", id, "SENDING", null);
        try {
            if (blank(h.code())) throw new EInvoiceProvider.Rejected("Müşterinin muhasebe kodu eksik: " + h.title());
            // Tevkifat Mikro'da ayrı tanım ister; yanlış KDV yazmaktansa elle girilir
            if (!blank(h.withholding())) throw new EInvoiceProvider.Rejected("Tevkifatlı fatura Mikro'ya elle girilmeli");
            for (Line l : lines) if (blank(l.goods() ? l.code() : service)) throw new EInvoiceProvider.Rejected(l.goods() ? "Ürünün muhasebe kodu eksik: " + l.name() : "İşçilik için muhasebe kodu eksik (Ayarlar, Satış)");
            customer(h);
            call("/Api/apiMethods/FaturaKaydetV2", h.date().getYear(), Map.of("evraklar", List.of(invoice(h, lines, service))));
            mark("INVOICE", id, "SENT", null);
        } catch (EInvoiceProvider.Rejected e) {
            mark("INVOICE", id, "FAILED", e.getMessage());
            throw e;
        }
    }

    /** Kart bir kez gönderilir; Mikro'da zaten varsa hatası yok sayılır, fatura o kodla kesilir. */
    private void customer(Head h) {
        if (jdbc.sql("select count(*) from accounting_push where target = 'MIKRO' and kind = 'CUSTOMER' and record_id = :i and status = 'SENT'").param("i", h.customerId()).query(Long.class).single() > 0) return;
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("cari_kod", h.code());
        c.put("cari_unvan1", cut(h.title(), 0, 50));
        c.put("cari_unvan2", cut(h.title(), 50, 100));
        c.put("cari_vdaire_no", text(h.taxNo()));
        c.put("cari_vdaire_adi", text(h.taxOffice()));
        c.put("cari_EMail", text(h.email()));
        c.put("cari_CepTel", text(h.phone()));
        c.put("cari_doviz_cinsi1", 0);
        c.put("cari_doviz_cinsi2", 255);
        c.put("cari_doviz_cinsi3", 255);
        c.put("adres", List.of(Map.of("adr_cadde", cut(h.address(), 0, 50), "adr_ilce", text(h.district()), "adr_il", text(h.city()), "adr_ulke", "TÜRKİYE")));
        String message = null;
        try {
            call("/API/APIMethods/CariKaydetV2", LocalDate.now().getYear(), Map.of("cariler", List.of(c)));
        } catch (EInvoiceProvider.Rejected e) {
            message = e.getMessage();
        }
        mark("CUSTOMER", h.customerId(), message == null ? "SENT" : "FAILED", message);
    }

    /** Mikro'nun kendi örneğindeki satış faturası kodları: hareket 0/7, evrak 63; satırda çıkış 1, evrak 4. */
    static Map<String, Object> invoice(Head h, List<Line> lines, String service) {
        // Satır KDV'leri fatura KDV'sine kuruşu kuruşuna tutsun diye fark son satıra yazılır
        List<BigDecimal> vats = new ArrayList<>(lines.stream().map(l -> l.net().multiply(BigDecimal.valueOf(l.vatRate())).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP)).toList());
        BigDecimal diff = h.vat().subtract(vats.stream().reduce(BigDecimal.ZERO, BigDecimal::add));
        for (int i = vats.size() - 1; i >= 0 && diff.signum() != 0; i--) if (lines.get(i).vatRate() > 0) {
            vats.set(i, vats.get(i).add(diff));
            diff = BigDecimal.ZERO;
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            Line l = lines.get(i);
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("sth_tarih", h.date().format(TR));
            r.put("sth_tip", 1);
            r.put("sth_cins", 0);
            r.put("sth_normal_iade", 0);
            r.put("sth_evraktip", 4);
            r.put("sth_evrakno_seri", "DRL");
            r.put("sth_stok_kod", l.goods() ? l.code() : service);
            r.put("sth_cari_cinsi", 0);
            r.put("sth_cari_kodu", h.code());
            r.put("sth_miktar", l.qty());
            r.put("sth_birim_pntr", 1);
            r.put("sth_tutar", l.net());
            r.put("sth_vergi", vats.get(i));
            r.put("sth_aciklama", cut(l.name(), 0, 50));
            r.put("sth_giris_depo_no", 1);
            r.put("sth_cikis_depo_no", 1);
            rows.add(r);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("cha_tip", 0);
        m.put("cha_cinsi", 7);
        m.put("cha_normal_Iade", 0);
        m.put("cha_evrak_tip", 63);
        m.put("cha_cari_cins", 0);
        m.put("cha_d_cins", 0);
        m.put("cha_d_kur", 1);
        m.put("cha_tarihi", h.date().format(TR));
        m.put("cha_evrakno_seri", "DRL");
        m.put("cha_kod", h.code());
        m.put("cha_vade", 0);
        m.put("cha_aciklama", "Derlip " + h.no());
        m.put("detay", rows);
        return m;
    }

    private void call(String path, int year, Map<String, Object> content) {
        Map<String, Object> m = new LinkedHashMap<>(Map.of("ApiKey", key, "FirmaKodu", company, "CalismaYili", year, "KullaniciKodu", user, "Sifre", md5(LocalDate.now() + " " + password)));
        m.putAll(content);
        Map<?, ?> answer;
        try {
            answer = http.post().uri(path).contentType(MediaType.APPLICATION_JSON).body(Map.of("Mikro", m)).retrieve().body(Map.class);
        } catch (ResourceAccessException e) {
            throw new EInvoiceProvider.Unreachable();
        } catch (RestClientResponseException e) {
            throw new EInvoiceProvider.Rejected("Mikro hata döndürdü (%d)".formatted(e.getStatusCode().value()));
        }
        // İki yanıt biçimi var: success/errorText veya IsError/ErrorMessage
        if (answer == null || !(answer.get("result") instanceof List<?> l) || l.isEmpty() || !(l.getFirst() instanceof Map<?, ?> r)) throw new EInvoiceProvider.Unreachable();
        if (Boolean.TRUE.equals(r.get("success")) || Boolean.FALSE.equals(r.get("IsError"))) return;
        String text = String.valueOf(r.get("errorText") != null ? r.get("errorText") : r.get("ErrorMessage"));
        if (text.toLowerCase(Locale.of("tr")).contains("zaman aşımı")) throw new EInvoiceProvider.Unreachable();
        throw new EInvoiceProvider.Rejected("Mikro kabul etmedi: " + text);
    }

    private void mark(String kind, Long id, String status, String message) {
        jdbc.sql("""
                insert into accounting_push (target, kind, record_id, status, message) values (:t, :k, :i, :s, :m)
                on conflict (target, kind, record_id) do update set status = excluded.status, message = excluded.message, at = now()
                """).param("t", TARGET).param("k", kind).param("i", id).param("s", status).param("m", message == null ? null : cut(message, 0, 1000), Types.VARCHAR).update();
    }

    /** Mikro API parolayı günün tarihiyle birlikte MD5 olarak ister; bu onların kuralıdır. */
    static String md5(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String text(String s) {
        return s == null ? "" : s;
    }

    private static String cut(String s, int from, int to) {
        return s == null || s.length() <= from ? "" : s.substring(from, Math.min(s.length(), to));
    }
}
