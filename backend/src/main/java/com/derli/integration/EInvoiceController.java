package com.derli.integration;

import com.derli.billing.Invoice;
import com.derli.billing.InvoiceService;
import com.derli.common.ApiException;
import com.derli.common.TaxNumber;
import com.derli.customer.Customer;
import com.derli.settings.SettingsController;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

/** Kesilmiş faturayı GİB biçiminde hazırlar ve entegratör tanımlıysa gönderir. */
@RestController
@RequestMapping("/api/einvoice")
public class EInvoiceController {
    private final JdbcClient jdbc;
    private final InvoiceService invoices;
    private final SettingsController settings;
    private final TransactionTemplate tx;
    private final EInvoiceProvider provider;
    private final boolean test;

    EInvoiceController(JdbcClient jdbc, InvoiceService invoices, SettingsController settings, TransactionTemplate tx, @Value("${derli.einvoice.provider}") String provider,
                       @Value("${derli.einvoice.api-key}") String key, @Value("${derli.einvoice.test}") boolean test, @Value("${derli.einvoice.url}") String url,
                       @Value("${derli.einvoice.user}") String user) {
        this.jdbc = jdbc;
        this.invoices = invoices;
        this.settings = settings;
        this.tx = tx;
        this.test = test;
        this.provider = switch (provider.trim().toLowerCase(Locale.ROOT)) {
            case "" -> null;
            case "nilvera" -> {
                if (key.isBlank()) throw new IllegalStateException("DERLI_EINVOICE_KEY boş, e-Fatura bağlantısı açılamaz");
                yield new NilveraProvider(!url.isBlank() ? url : test ? "https://apitest.nilvera.com" : "https://api.nilvera.com", key);
            }
            case "uyumsoft" -> {
                if (user.isBlank() || key.isBlank()) throw new IllegalStateException("DERLI_EINVOICE_USER ve DERLI_EINVOICE_KEY dolu olmalı, e-Fatura bağlantısı açılamaz");
                yield new UyumsoftProvider(!url.isBlank() ? url : test ? "https://efatura-test.uyumsoft.com.tr/Services/Integration" : "https://efatura.uyumsoft.com.tr/Services/Integration", user, key);
            }
            default -> throw new IllegalStateException("Bilinmeyen e-Fatura entegratörü: " + provider);
        };
    }

    public record State(String provider, boolean test, String officialNo, String profile, String status, String message, Instant sentAt, List<String> missing) {}
    record Stored(UUID uuid, String officialNo, String profile, String alias, String status, String message, java.sql.Timestamp sentAt, String remoteId) {}

    @GetMapping("/{id}")
    State state(@PathVariable Long id) {
        return tx.execute(s -> {
            Invoice i = invoices.find(id);
            Optional<Stored> e = stored(id);
            return new State(provider == null ? null : provider.name(), test, e.map(Stored::officialNo).orElse(null), e.map(Stored::profile).orElse(null), e.map(Stored::status).orElse(null),
                    e.map(Stored::message).orElse(null), e.map(Stored::sentAt).map(java.sql.Timestamp::toInstant).orElse(null), missing(i));
        });
    }

    /** XML'i indirir; entegratör yoksa portala elle yüklenebilir. */
    @GetMapping("/{id}/xml")
    ResponseEntity<byte[]> xml(@PathVariable Long id) {
        Ready r = tx.execute(s -> prepare(id, stored(id).map(Stored::profile).orElse("EARSIVFATURA"), null));
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_XML).header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(r.no() + ".xml").build().toString())
                .body(r.xml().getBytes(StandardCharsets.UTF_8));
    }

    private record Ready(String no, String profile, String alias, String xml, String uuid, String taxNo, String title) {}

    /** Ağ isteği veritabanı işleminin dışında yapılır; sonuç ne olursa olsun durum kaydedilir. */
    @PostMapping("/{id}/send")
    State send(@PathVariable Long id) {
        if (provider == null) throw ApiException.rule("e-Fatura entegratörü tanımlı değil. Dosyayı indirip entegratörünüzün ekranından yükleyebilirsiniz.");
        String taxNo = tx.execute(s -> {
            Invoice i = invoices.find(id);
            List<String> missing = missing(i);
            if (!missing.isEmpty()) throw ApiException.rule("Eksik bilgi: " + String.join(", ", missing));
            return i.getCustomer().getTaxNo();
        });
        try {
            Optional<String> alias = provider.alias(taxNo);
            String profile = alias.isPresent() ? "TEMELFATURA" : "EARSIVFATURA";
            Ready r = tx.execute(s -> {
                Ready x = prepare(id, profile, alias.orElse(null));
                // İki kez gönderilmesin: yalnızca hazır veya reddedilmiş belge yola çıkar
                if (jdbc.sql("update einvoice set status = 'SENDING', message = null where invoice_id = :i and status in ('READY','FAILED')").param("i", id).update() == 0)
                    throw ApiException.rule("Bu fatura zaten gönderildi veya gönderiliyor");
                return x;
            });
            String remote = provider.send(new EInvoiceProvider.Package(r.profile(), r.alias(), r.no(), r.uuid(), r.taxNo(), r.title(), r.xml()));
            jdbc.sql("update einvoice set remote_id = :r where invoice_id = :i").param("r", remote).param("i", id).update();
            result(id, "SENT", null);
        } catch (EInvoiceProvider.Rejected e) {
            result(id, "FAILED", e.getMessage());
            throw ApiException.rule(e.getMessage());
        } catch (EInvoiceProvider.Unreachable e) {
            throw ApiException.rule("Entegratöre ulaşılamadı. Fatura gitmiş olabilir; yeniden göndermeden önce entegratörünüzün ekranından kontrol edin.");
        }
        return state(id);
    }

    /** Entegratörden son durumu alır: GİB kabul etti mi, alıcı reddetti mi? */
    @PostMapping("/{id}/refresh")
    State refresh(@PathVariable Long id) {
        Stored e = stored(id).filter(x -> Set.of("SENT", "ACCEPTED").contains(x.status())).orElseThrow(() -> ApiException.rule("Gönderilmiş bir e-Fatura yok"));
        if (provider == null) throw ApiException.rule("e-Fatura entegratörü tanımlı değil");
        try {
            EInvoiceProvider.Status s = provider.status(e.profile(), e.remoteId() != null ? e.remoteId() : e.uuid().toString());
            jdbc.sql("update einvoice set status = :s, message = :m where invoice_id = :i and status in ('SENT','ACCEPTED')").param("s", s.state())
                    .param("m", s.message() == null || s.message().length() <= 1000 ? s.message() : s.message().substring(0, 1000), java.sql.Types.VARCHAR).param("i", id).update();
        } catch (EInvoiceProvider.Rejected x) {
            throw ApiException.rule(x.getMessage());
        } catch (EInvoiceProvider.Unreachable x) {
            throw ApiException.rule("Entegratöre ulaşılamadı, biraz sonra yeniden deneyin");
        }
        return state(id);
    }

    /** Bağlantı koptuğu için "gönderiliyor"da kalan faturanın sonucunu kullanıcı bildirir. */
    @PostMapping("/{id}/resolve/{sent}")
    State resolve(@PathVariable Long id, @PathVariable boolean sent) {
        if (jdbc.sql("update einvoice set status = :s, sent_at = case when :s = 'SENT' then now() end where invoice_id = :i and status = 'SENDING'").param("s", sent ? "SENT" : "READY").param("i", id).update() == 0)
            throw ApiException.rule("Bu faturada bekleyen bir gönderim yok");
        return state(id);
    }

    /** Entegratörde iptal edilen belge burada işaretlenir; fatura ancak bundan sonra iptal edilebilir. */
    @PostMapping("/{id}/revoke")
    State revoke(@PathVariable Long id) {
        if (jdbc.sql("update einvoice set status = 'REVOKED' where invoice_id = :i and status in ('SENT','ACCEPTED')").param("i", id).update() == 0) throw ApiException.rule("Gönderilmiş bir e-Fatura yok");
        return state(id);
    }

    private void result(Long id, String status, String message) {
        jdbc.sql("update einvoice set status = :s, message = :m, sent_at = case when :s = 'SENT' then now() else sent_at end where invoice_id = :i and status = 'SENDING'").param("s", status)
                .param("m", message == null || message.length() <= 1000 ? message : message.substring(0, 1000), java.sql.Types.VARCHAR).param("i", id).update();
    }

    private Optional<Stored> stored(Long id) {
        return jdbc.sql("select uuid, official_no, profile, alias, status, message, sent_at, remote_id from einvoice where invoice_id = :i").param("i", id).query(Stored.class).optional();
    }

    private Ready prepare(Long id, String profile, String alias) {
        Invoice i = invoices.find(id);
        List<String> missing = missing(i);
        if (!missing.isEmpty()) throw ApiException.rule("Eksik bilgi: " + String.join(", ", missing));
        SettingsController.Settings c = settings.get();
        Optional<Stored> old = stored(id);
        if (old.isEmpty()) {
            // Resmî numara: 3 harf + yıl + 9 hane, fatura yılına göre boşluksuz
            long no = jdbc.sql("""
                    insert into document_counter (kind, year, last_no) values (:k, :y, 1) on conflict (kind, year) do update set last_no = document_counter.last_no + 1 returning last_no
                    """).param("k", "GIB-" + c.einvoicePrefix()).param("y", i.getIssueDate().getYear()).query(Long.class).single();
            jdbc.sql("insert into einvoice (invoice_id, uuid, official_no, profile, alias, status) values (:i, :u, :n, :p, :a, 'READY')").param("i", id).param("u", UUID.randomUUID())
                    .param("n", "%s%d%09d".formatted(c.einvoicePrefix(), i.getIssueDate().getYear(), no)).param("p", profile).param("a", alias, java.sql.Types.VARCHAR).update();
        } else if (Set.of("READY", "FAILED").contains(old.get().status()))
            jdbc.sql("update einvoice set profile = :p, alias = :a where invoice_id = :i").param("p", profile).param("a", alias, java.sql.Types.VARCHAR).param("i", id).update();
        Stored e = stored(id).orElseThrow();
        Customer b = i.getCustomer();
        Ubl.Withholding h = i.getWithholdingCode() == null ? null : new Ubl.Withholding(i.getWithholdingCode(),
                jdbc.sql("select name from withholding_code where code = :c").param("c", i.getWithholdingCode()).query(String.class).single(), i.getWithholdingTenths());
        String xml = Ubl.xml(new Ubl.Doc(e.profile(), e.officialNo(), e.uuid(), i.getIssueDate(), i.getDueDate(),
                new Ubl.Party(c.companyName(), c.taxNo(), c.taxOffice(), c.address(), c.district(), c.city(), c.phone(), c.email()),
                new Ubl.Party(b.getTitle(), b.getTaxNo(), b.getTaxOffice(), b.getAddress(), b.getDistrict(), b.getCity(), b.getPhone(), b.getEmail()),
                i.getLines().stream().map(l -> new Ubl.Line(l.getDescription(), l.getQty(), l.getUnit(), l.getUnitPrice(), l.getNet(), l.getVatRate())).toList(), h, "Takip no: " + i.getNo()));
        return new Ready(e.officialNo(), e.profile(), e.alias(), xml, e.uuid().toString(), b.getTaxNo(), b.getTitle());
    }

    private List<String> missing(Invoice i) {
        List<String> out = new ArrayList<>();
        if (i.getStatus() != Invoice.Status.ISSUED) out.add("fatura kesinleşmemiş");
        SettingsController.Settings c = settings.get();
        if (c.companyName().isBlank() || !TaxNumber.isValid(c.taxNo()) || c.address().isBlank() || c.city().isBlank() || c.district().isBlank()) out.add("firma bilgileri (Ayarlar, Genel)");
        Customer b = i.getCustomer();
        if (!TaxNumber.isValid(b.getTaxNo())) out.add("müşterinin vergi veya TC numarası");
        if (blank(b.getAddress()) || blank(b.getCity()) || blank(b.getDistrict())) out.add("müşterinin adresi, ilçesi ve şehri");
        if (b.getTaxNo() != null && b.getTaxNo().length() == 10 && blank(b.getTaxOffice())) out.add("müşterinin vergi dairesi");
        return out;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
