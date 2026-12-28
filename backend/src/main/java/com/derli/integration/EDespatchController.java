package com.derli.integration;

import com.derli.common.ApiException;
import com.derli.common.TaxNumber;
import com.derli.settings.Features;
import com.derli.settings.SettingsController;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

/**
 * e-İrsaliye: kesilmiş sevk irsaliyesi entegratör üzerinden gönderilir. Bağlantı e-Fatura ile aynıdır (Ayarlar, e-Fatura bağlantısı).
 * İrsaliyenin kendisini (neyin teslim edildiği) DeliveryController tutar; burası yalnızca resmî belgeyi üretir ve gönderir.
 * Bağlantısı olmayan ya da e-İrsaliye gönderemeyen entegratörde belge dosya olarak indirilir.
 */
@RestController
@RequestMapping("/api/sales/deliveries/{id}/edespatch")
public class EDespatchController {
    /** Resmî numaranın ön eki: 3 harf + yıl + 9 hane. */
    private static final String PREFIX = "IRS";

    public record State(String provider, boolean canSend, String officialNo, String status, String message, String alias, String plate, String driverName, String driverSurname, String driverIdNo,
                        String carrierTitle, String carrierTaxNo, String time, List<String> missing) {}
    public record Input(@Size(max = 160) String alias, @Size(max = 20) String plate, @Size(max = 80) String driverName, @Size(max = 80) String driverSurname,
                        @Pattern(regexp = "|[0-9]{11}", message = "TC kimlik numarası 11 hane olmalı") String driverIdNo, @Size(max = 200) String carrierTitle,
                        @Pattern(regexp = "|[0-9]{10,11}", message = "Vergi numarası 10 ya da 11 hane olmalı") String carrierTaxNo, @Pattern(regexp = "|[0-2][0-9]:[0-5][0-9]") String time) {}
    private record Stored(UUID uuid, String officialNo, String alias, String status, String message, String remoteId, String plate, String driverName, String driverSurname, String driverIdNo,
                          String carrierTitle, String carrierTaxNo, LocalTime despatchTime) {}
    private record Head(String no, LocalDate date, String address, String note, String status, String title, String taxNo, String taxOffice, String customerAddress, String district, String city, String phone, String email) {}

    private final JdbcClient jdbc;
    private final EInvoiceController einvoice;
    private final SettingsController settings;
    private final Features features;
    private final TransactionTemplate tx;

    EDespatchController(JdbcClient jdbc, EInvoiceController einvoice, SettingsController settings, Features features, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.einvoice = einvoice;
        this.settings = settings;
        this.features = features;
        this.tx = tx;
    }

    private Head head(long id) {
        features.require(Features.SEVK);
        return jdbc.sql("""
                select d.no, d.delivery_date as date, d.address, d.note, d.status, c.title, c.tax_no, c.tax_office, c.address as customer_address, c.district, c.city, c.phone, c.email
                from delivery d join sale_order s on s.id = d.sale_id join customer c on c.id = s.customer_id where d.id = :id
                """).param("id", id).query(Head.class).optional().orElseThrow(() -> ApiException.notFound("İrsaliye"));
    }

    private Stored stored(long id) {
        return jdbc.sql("""
                select uuid, official_no, alias, status, message, remote_id, plate, driver_name, driver_surname, driver_id_no, carrier_title, carrier_tax_no, despatch_time
                from edespatch where delivery_id = :id
                """).param("id", id).query(Stored.class).optional().orElse(null);
    }

    private List<String> missing(Head h) {
        List<String> out = new ArrayList<>();
        if (!h.status().equals("ISSUED")) out.add("irsaliye iptal edilmiş");
        SettingsController.Settings c = settings.get();
        if (c.companyName().isBlank() || !TaxNumber.isValid(c.taxNo()) || c.address().isBlank() || c.city().isBlank() || c.district().isBlank()) out.add("firma bilgileri (Ayarlar, Genel)");
        if (!TaxNumber.isValid(h.taxNo())) out.add("müşterinin vergi veya TC numarası");
        if (blank(h.customerAddress()) || blank(h.city()) || blank(h.district())) out.add("müşterinin adresi, ilçesi ve şehri");
        return out;
    }

    @GetMapping
    State state(@PathVariable long id) {
        Head h = head(id);
        Stored s = stored(id);
        EInvoiceProvider p = einvoice.current();
        return new State(p == null ? null : p.name(), p != null, s == null ? null : s.officialNo(), s == null ? null : s.status(), s == null ? null : s.message(), s == null ? null : s.alias(),
                s == null ? null : s.plate(), s == null ? null : s.driverName(), s == null ? null : s.driverSurname(), s == null ? null : s.driverIdNo(), s == null ? null : s.carrierTitle(),
                s == null ? null : s.carrierTaxNo(), s == null ? "09:00" : s.despatchTime().toString().substring(0, 5), missing(h));
    }

    /** Taşıyan bilgisini kaydeder ve belgeyi hazırlar (numara ilk kayıtta verilir, sonra değişmez). Gönderilmiş belge değiştirilmez. */
    @PutMapping
    State save(@PathVariable long id, @Valid @RequestBody Input in) {
        Head h = head(id);
        boolean driver = !blank(in.driverIdNo()), firm = !blank(in.carrierTaxNo());
        if (!driver && !firm) throw ApiException.rule("Taşıyanı yazın: sürücünün adı, soyadı, TC kimlik numarası ve plaka, ya da taşıyıcı firmanın unvanı ve vergi numarası");
        if (driver && (blank(in.driverName()) || blank(in.driverSurname()) || blank(in.plate()))) throw ApiException.rule("Sürücünün adını, soyadını ve aracın plakasını yazın");
        if (firm && blank(in.carrierTitle())) throw ApiException.rule("Taşıyıcı firmanın unvanını yazın");
        if (firm && !TaxNumber.isValid(in.carrierTaxNo())) throw ApiException.rule("Taşıyıcı firmanın vergi numarası hatalı");
        Stored old = stored(id);
        if (old != null && !old.status().equals("READY") && !old.status().equals("FAILED")) throw ApiException.rule("Gönderilmiş e-İrsaliye değiştirilemez");
        tx.executeWithoutResult(t -> {
            if (old == null) {
                long no = jdbc.sql("insert into document_counter (kind, year, last_no) values (:k, :y, 1) on conflict (kind, year) do update set last_no = document_counter.last_no + 1 returning last_no")
                        .param("k", "GIB-" + PREFIX).param("y", h.date().getYear()).query(Long.class).single();
                jdbc.sql("insert into edespatch (delivery_id, uuid, official_no) values (:i, :u, :n)").param("i", id).param("u", UUID.randomUUID()).param("n", "%s%d%09d".formatted(PREFIX, h.date().getYear(), no)).update();
            }
            jdbc.sql("""
                    update edespatch set alias = :a, plate = :p, driver_name = :dn, driver_surname = :ds, driver_id_no = :di, carrier_title = :ct, carrier_tax_no = :cn, despatch_time = :t where delivery_id = :i
                    """).param("a", nul(in.alias()), java.sql.Types.VARCHAR).param("p", nul(in.plate()), java.sql.Types.VARCHAR).param("dn", nul(in.driverName()), java.sql.Types.VARCHAR)
                    .param("ds", nul(in.driverSurname()), java.sql.Types.VARCHAR).param("di", nul(in.driverIdNo()), java.sql.Types.VARCHAR).param("ct", nul(in.carrierTitle()), java.sql.Types.VARCHAR)
                    .param("cn", nul(in.carrierTaxNo()), java.sql.Types.VARCHAR).param("t", LocalTime.parse(blank(in.time()) ? "09:00" : in.time())).param("i", id).update();
        });
        return state(id);
    }

    private String xml(long id, Head h, Stored s) {
        List<String> missing = missing(h);
        if (!missing.isEmpty()) throw ApiException.rule("Eksik bilgi: " + String.join(", ", missing));
        SettingsController.Settings c = settings.get();
        List<Ubl.DespatchLine> lines = jdbc.sql("select description as name, qty, unit from delivery_line where delivery_id = :d order by id").param("d", id).query(Ubl.DespatchLine.class).list();
        return Ubl.despatch(new Ubl.Despatch(s.officialNo(), s.uuid(), h.date(), s.despatchTime(),
                new Ubl.Party(c.companyName(), c.taxNo(), c.taxOffice(), c.address(), c.district(), c.city(), c.phone(), c.email()),
                new Ubl.Party(h.title(), h.taxNo(), h.taxOffice(), h.customerAddress(), h.district(), h.city(), h.phone(), h.email()), h.address(),
                new Ubl.Carrier(s.plate(), s.driverName(), s.driverSurname(), s.driverIdNo(), s.carrierTitle(), s.carrierTaxNo()), lines, "Takip no: " + h.no() + (blank(h.note()) ? "" : " - " + h.note())));
    }

    private Stored ready(long id) {
        Stored s = stored(id);
        if (s == null) throw ApiException.rule("Önce taşıyan bilgisini kaydedin");
        return s;
    }

    /** Belgenin dosyası: bağlantısı olmayan entegratörün ekranından yüklemek için. */
    @GetMapping("/xml")
    ResponseEntity<byte[]> download(@PathVariable long id) {
        Head h = head(id);
        Stored s = ready(id);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_XML).header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(s.officialNo() + ".xml").build().toString())
                .body(xml(id, h, s).getBytes(StandardCharsets.UTF_8));
    }

    /** Gönderir. Sonuç belirsizse (cevap gelmedi) belge "gönderiliyor" kalır; "Durumu sorgula" ile netleşir, yeniden gönderilmez. */
    @PostMapping("/send")
    State send(@PathVariable long id) {
        Head h = head(id);
        Stored s = ready(id);
        EInvoiceProvider p = einvoice.current();
        if (p == null) throw ApiException.rule("e-Fatura bağlantısı girilmemiş (Ayarlar, e-Fatura bağlantısı). Dosyayı indirip entegratörünüzün ekranından da yükleyebilirsiniz.");
        String xml = xml(id, h, s);
        if (jdbc.sql("update edespatch set status = 'SENDING', message = null where delivery_id = :i and status in ('READY','FAILED')").param("i", id).update() == 0)
            throw ApiException.rule("Bu e-İrsaliye zaten gönderilmiş ya da gönderiliyor");
        try {
            String remote = p.sendDespatch(new EInvoiceProvider.Despatch(s.officialNo(), s.uuid().toString(), xml, h.taxNo(), h.title(), s.alias()));
            jdbc.sql("update edespatch set status = 'SENT', remote_id = :r, sent_at = now() where delivery_id = :i").param("r", remote).param("i", id).update();
        } catch (EInvoiceProvider.Rejected e) {
            jdbc.sql("update edespatch set status = 'FAILED', message = :m where delivery_id = :i").param("m", cut(e.getMessage())).param("i", id).update();
        } catch (EInvoiceProvider.Unreachable e) {
            jdbc.sql("update edespatch set message = :m, remote_id = :r where delivery_id = :i").param("m", "Entegratörden cevap gelmedi. Gidip gitmediğini \"Durumu sorgula\" ile öğrenin.").param("r", s.uuid().toString()).param("i", id).update();
        }
        return state(id);
    }

    @PostMapping("/refresh")
    State refresh(@PathVariable long id) {
        head(id);
        Stored s = ready(id);
        EInvoiceProvider p = einvoice.current();
        if (p == null || s.remoteId() == null || !(s.status().equals("SENT") || s.status().equals("SENDING"))) return state(id);
        try {
            EInvoiceProvider.Status st = p.despatchStatus(s.remoteId());
            jdbc.sql("update edespatch set status = :s, message = :m where delivery_id = :i").param("s", st.state()).param("m", st.message() == null ? null : cut(st.message()), java.sql.Types.VARCHAR).param("i", id).update();
        } catch (EInvoiceProvider.Rejected e) {
            // Cevapsız kalan gönderim entegratörde yoksa yeniden gönderilebilsin
            if (s.status().equals("SENDING")) jdbc.sql("update edespatch set status = 'FAILED', message = :m where delivery_id = :i").param("m", cut(e.getMessage())).param("i", id).update();
            else throw ApiException.rule(e.getMessage());
        } catch (EInvoiceProvider.Unreachable e) {
            throw ApiException.rule("Entegratöre ulaşılamadı, biraz sonra yeniden deneyin");
        }
        return state(id);
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String nul(String s) {
        return blank(s) ? null : s.trim();
    }

    private static String cut(String s) {
        return s == null ? "" : s.length() <= 1000 ? s : s.substring(0, 1000);
    }
}
