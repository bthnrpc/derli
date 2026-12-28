package com.derli.purchase;

import com.derli.common.ApiException;
import com.derli.integration.EInvoiceController;
import com.derli.integration.EInvoiceProvider;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

/**
 * Gelen faturalar: tedarikçinin kestiği e-Fatura entegratörden çekilir ya da entegratörün ekranından indirilen dosya (XML ya da ZIP) yüklenir.
 * Fatura kendiliğinden alışa dönmez: burada bekler, kullanıcı gözden geçirip "Alışa çevir" der; alış formu dolu açılır (tedarikçi vergi numarasından,
 * kalemler daha önce yapılan eşlemeden). Stok, cari ve gider yine alış kaydedilince, PurchaseController üzerinden işler.
 * Aynı fatura iki kez alınmaz (belge kimliği tekildir); elle girilmiş aynı numaralı alış varsa gösterilir.
 */
@RestController
@RequestMapping("/api/incoming")
public class IncomingController {
    private static final String CBC = "urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2", CAC = "urn:oasis:names:specification:ubl:schema:xsd:CommonAggregateComponents-2";

    public record Row(Long id, String no, String supplierTaxNo, String supplierTitle, LocalDate docDate, BigDecimal total, String currency, String status, Long purchaseId, String source, Long supplierId) {}
    public record Line(String description, BigDecimal qty, String unit, BigDecimal unitPrice, int vatRate, BigDecimal net, Long productId) {}
    public record Party(String title, String taxNo, String taxOffice, String address, String district, String city, String phone, String email) {}
    /** orderId: bu faturanın karşıladığı açık satınalma siparişi (varsa); alış o siparişe sayılır. */
    public record Detail(Row invoice, LocalDate dueDate, BigDecimal net, BigDecimal vat, Party supplier, List<Line> lines, Long duplicatePurchaseId, Long orderId, String orderNo) {}
    public record Fetched(int added, int known, String message) {}
    public record Mapping(@Size(max = 300) String name, Long productId) {}
    public record DoneInput(@NotNull Long purchaseId, @Size(max = 300) List<@Valid Mapping> lines) {}

    private final JdbcClient jdbc;
    private final EInvoiceController einvoice;
    private final org.springframework.context.ApplicationEventPublisher events;

    IncomingController(JdbcClient jdbc, EInvoiceController einvoice, org.springframework.context.ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.einvoice = einvoice;
        this.events = events;
    }

    private static final String SELECT = """
            select i.id, i.no, i.supplier_tax_no, i.supplier_title, i.doc_date, i.total, i.currency, i.status, i.purchase_id, i.source,
                   (select s.id from supplier s where s.tax_no = i.supplier_tax_no and i.supplier_tax_no is not null order by s.active desc, s.id limit 1) as supplier_id
            from incoming_invoice i
            """;

    @GetMapping
    List<Row> list(@RequestParam(defaultValue = "NEW") String status) {
        return jdbc.sql(SELECT + " where i.status = :s order by i.doc_date desc, i.id desc limit 300").param("s", status).query(Row.class).list();
    }

    @GetMapping("/count")
    long waiting() {
        return jdbc.sql("select count(*) from incoming_invoice where status = 'NEW'").query(Long.class).single();
    }

    // ---- Alma

    /** Entegratörden son 30 günün gelen faturalarını çeker. */
    @PostMapping("/fetch")
    Fetched fetch() {
        return pull(false);
    }

    /**
     * Elle ("Entegratörden al" düğmesi) ve kendiliğinden (otomasyon kuralı, her sabah) çekme aynı yoldur: belge kimliği tekil olduğu için
     * birinin aldığı faturayı öbürü yeniden açmaz; yok sayılan ya da alışa çevrilen fatura da geri gelmez.
     * auto: kendiliğinden çekildiyse her yeni fatura için "gelen.fatura" olayı yayınlanır (haber veren kural yazılabilsin diye).
     */
    public Fetched pull(boolean auto) {
        EInvoiceProvider p = einvoice.current();
        if (p == null) throw ApiException.rule("e-Fatura bağlantısı girilmemiş (Ayarlar, e-Fatura bağlantısı). Faturayı dosya olarak da yükleyebilirsiniz.");
        List<EInvoiceProvider.Incoming> found;
        try {
            found = p.inbox(LocalDate.now().minusDays(30));
        } catch (EInvoiceProvider.Rejected e) {
            throw ApiException.rule(e.getMessage());
        } catch (EInvoiceProvider.Unreachable e) {
            throw ApiException.rule("Entegratöre ulaşılamadı, biraz sonra yeniden deneyin");
        }
        int added = 0, known = 0;
        for (EInvoiceProvider.Incoming x : found) {
            Long id;
            try {
                id = store(x.xml(), "entegrator");
            } catch (ApiException e) {
                continue; // okunamayan tek belge diğerlerini durdurmaz
            }
            if (id == null) known++;
            else {
                added++;
                if (auto) events.publishEvent(new com.derli.common.Happened("gelen.fatura", id));
            }
        }
        return new Fetched(added, known, added == 0 ? "Yeni gelen fatura yok" : added + " fatura alındı");
    }

    /** Entegratörün ekranından indirilen fatura: tek XML ya da içinde XML'ler olan ZIP. Bağlantısı olmayan entegratörle de böyle çalışılır. */
    @PostMapping("/upload")
    Fetched upload(@RequestParam("file") MultipartFile file) throws IOException {
        if (file.isEmpty()) throw ApiException.rule("Dosya boş");
        if (file.getSize() > 10 * 1024 * 1024) throw ApiException.rule("Dosya en fazla 10 MB olabilir");
        byte[] bytes = file.getBytes();
        List<String> docs = new ArrayList<>();
        if (bytes.length > 3 && bytes[0] == 'P' && bytes[1] == 'K') {
            try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
                ZipEntry e;
                int count = 0;
                while ((e = zip.getNextEntry()) != null && count++ < 200) {
                    if (e.isDirectory() || !e.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".xml")) continue;
                    byte[] one = zip.readNBytes(5 * 1024 * 1024);
                    docs.add(new String(one, StandardCharsets.UTF_8));
                }
            }
        } else docs.add(new String(bytes, StandardCharsets.UTF_8));
        int added = 0, known = 0, bad = 0;
        for (String xml : docs) {
            try {
                if (store(xml, "dosya") != null) added++; else known++;
            } catch (ApiException e) {
                bad++;
            }
        }
        if (added == 0 && known == 0) throw ApiException.rule("Dosyada okunabilen bir e-Fatura bulunamadı. Entegratörünüzden faturayı XML (UBL) olarak indirin.");
        return new Fetched(added, known, added + " fatura alındı" + (known > 0 ? ", " + known + " tanesi zaten vardı" : "") + (bad > 0 ? ", " + bad + " dosya okunamadı" : ""));
    }

    /** Belgeyi okuyup kaydeder ve numarasını döner; aynı belge daha önce alındıysa null döner. */
    Long store(String xml, String source) {
        Element inv = invoice(xml);
        String uuid = text(inv, CBC, "UUID"), no = text(inv, CBC, "ID");
        if (uuid.isBlank() || no.isBlank()) throw ApiException.rule("Belgede fatura numarası yok");
        Party s = party(first(inv, CAC, "AccountingSupplierParty"));
        Element total = first(inv, CAC, "LegalMonetaryTotal");
        BigDecimal net = amount(total, "TaxExclusiveAmount"), payable = amount(total, "PayableAmount"), gross = amount(total, "TaxInclusiveAmount");
        BigDecimal all = gross.signum() > 0 ? gross : payable;
        String due = "";
        Element means = first(inv, CAC, "PaymentMeans");
        if (means != null) due = text(means, CBC, "PaymentDueDate");
        String currency = text(inv, CBC, "DocumentCurrencyCode");
        return jdbc.sql("""
                insert into incoming_invoice (uuid, no, supplier_tax_no, supplier_title, doc_date, due_date, net, vat, total, currency, xml, source)
                values (:u, :n, :t, :ti, :d, :due, :net, :vat, :tot, :c, :x, :s) on conflict (uuid) do nothing returning id
                """).param("u", cut(uuid, 60)).param("n", cut(no, 60)).param("t", s.taxNo(), java.sql.Types.VARCHAR).param("ti", cut(s.title().isBlank() ? "Adı okunamadı" : s.title(), 200))
                .param("d", date(text(inv, CBC, "IssueDate"), LocalDate.now())).param("due", date(due, null), java.sql.Types.DATE).param("net", net).param("vat", all.subtract(net).max(BigDecimal.ZERO)).param("tot", all)
                .param("c", currency.length() == 3 ? currency : "TRY").param("x", xml).param("s", source).query(Long.class).optional().orElse(null);
    }

    // ---- Gözden geçirme

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    Detail get(@PathVariable Long id) {
        Row row = jdbc.sql(SELECT + " where i.id = :id").param("id", id).query(Row.class).optional().orElseThrow(() -> ApiException.notFound("Gelen fatura"));
        record Extra(String xml, LocalDate dueDate, BigDecimal net, BigDecimal vat) {}
        Extra x = jdbc.sql("select xml, due_date, net, vat from incoming_invoice where id = :id").param("id", id).query(Extra.class).single();
        Element inv = invoice(x.xml());
        List<Line> lines = new ArrayList<>();
        NodeList nodes = inv.getElementsByTagNameNS(CAC, "InvoiceLine");
        for (int i = 0; i < nodes.getLength(); i++) {
            Element l = (Element) nodes.item(i);
            Element item = first(l, CAC, "Item"), price = first(l, CAC, "Price"), qty = first(l, CBC, "InvoicedQuantity");
            String name = cut(item == null ? "" : text(item, CBC, "Name"), 300);
            BigDecimal q = qty == null ? BigDecimal.ONE : number(qty.getTextContent()), lineNet = amount(l, "LineExtensionAmount");
            if (q.signum() <= 0) q = BigDecimal.ONE;
            BigDecimal unitPrice = price == null ? BigDecimal.ZERO : amount(price, "PriceAmount");
            // İskontolu satırda birim fiyat, satırın net tutarından hesaplanır: alışa giren maliyet gerçek ödenen olsun
            if (lineNet.signum() > 0) unitPrice = lineNet.divide(q, 4, RoundingMode.HALF_UP);
            Element sub = first(l, CAC, "TaxSubtotal");
            int vat = sub == null ? 0 : number(text(sub, CBC, "Percent")).intValue();
            Long product = row.supplierId() == null || name.isBlank() ? null : jdbc.sql("select product_id from supplier_item where supplier_id = :s and their_name = :n")
                    .param("s", row.supplierId()).param("n", name).query(Long.class).optional().orElse(null);
            lines.add(new Line(name, q, unit(qty == null ? "" : qty.getAttribute("unitCode")), unitPrice, vat, lineNet, product));
        }
        Long duplicate = row.supplierId() == null ? null : jdbc.sql("select id from purchase where supplier_id = :s and no = :n and status <> 'CANCELLED' order by id limit 1")
                .param("s", row.supplierId()).param("n", row.no()).query(Long.class).optional().orElse(null);
        // Açık sipariş: önce faturadaki ürünlerden birini bekleyen sipariş, yoksa tedarikçinin tek açık siparişi. Birden çok aday varsa seçilmez (kullanıcı alışı siparişten açar).
        record Order(Long id, String no) {}
        Order order = null;
        if (row.supplierId() != null && row.status().equals("NEW")) {
            List<Long> products = lines.stream().map(Line::productId).filter(java.util.Objects::nonNull).distinct().toList();
            List<Order> open = jdbc.sql("select id, no from purchase_order where supplier_id = :s and status in ('SENT','PARTIAL') order by id").param("s", row.supplierId()).query(Order.class).list();
            List<Order> waiting = products.isEmpty() ? List.of() : jdbc.sql("""
                    select distinct o.id, o.no from purchase_order o join purchase_order_line l on l.order_id = o.id
                    where o.supplier_id = :s and o.status in ('SENT','PARTIAL') and l.product_id in (:p) and l.received_qty < l.qty order by o.id
                    """).param("s", row.supplierId()).param("p", products).query(Order.class).list();
            order = waiting.size() == 1 ? waiting.get(0) : waiting.isEmpty() && open.size() == 1 ? open.get(0) : null;
        }
        return new Detail(row, x.dueDate(), x.net(), x.vat(), party(first(inv, CAC, "AccountingSupplierParty")), lines, duplicate, order == null ? null : order.id(), order == null ? null : order.no());
    }

    @GetMapping("/{id}/xml")
    org.springframework.http.ResponseEntity<byte[]> xml(@PathVariable Long id) {
        record Doc(String no, String xml) {}
        Doc d = jdbc.sql("select no, xml from incoming_invoice where id = :id").param("id", id).query(Doc.class).optional().orElseThrow(() -> ApiException.notFound("Gelen fatura"));
        return org.springframework.http.ResponseEntity.ok().contentType(org.springframework.http.MediaType.APPLICATION_XML)
                .header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION, org.springframework.http.ContentDisposition.attachment().filename(d.no().replaceAll("[^A-Za-z0-9_-]", "_") + ".xml").build().toString())
                .body(d.xml().getBytes(StandardCharsets.UTF_8));
    }

    /** Faturadaki tedarikçinin kartını açar (vergi numarası bizde yoksa). */
    @PostMapping("/{id}/supplier")
    @Transactional
    Row supplier(@PathVariable Long id) {
        Detail d = get(id);
        if (d.invoice().supplierId() != null) return d.invoice();
        Party p = d.supplier();
        jdbc.sql("insert into supplier (title, tax_no, tax_office, phone, email, city, address, payment_days, active) values (:t, :n, :o, :ph, :e, :c, :a, 30, true)")
                .param("t", cut(p.title().isBlank() ? d.invoice().supplierTitle() : p.title(), 200)).param("n", p.taxNo(), java.sql.Types.VARCHAR).param("o", nullIfBlank(cut(p.taxOffice(), 80)), java.sql.Types.VARCHAR)
                .param("ph", nullIfBlank(cut(p.phone(), 40)), java.sql.Types.VARCHAR).param("e", p.email().contains("@") ? cut(p.email(), 120) : null, java.sql.Types.VARCHAR)
                .param("c", nullIfBlank(cut(p.city(), 60)), java.sql.Types.VARCHAR).param("a", nullIfBlank(cut((p.address() + " " + p.district()).trim(), 500)), java.sql.Types.VARCHAR).update();
        return get(id).invoice();
    }

    /** Alış kaydedilince çağrılır: fatura alışa bağlanır ve kalem eşlemeleri hatırlanır. */
    @PostMapping("/{id}/done")
    @Transactional
    void done(@PathVariable Long id, @Valid @RequestBody DoneInput in) {
        Row row = get(id).invoice();
        Long supplier = jdbc.sql("select supplier_id from purchase where id = :p").param("p", in.purchaseId()).query(Long.class).optional().orElseThrow(() -> ApiException.notFound("Alış"));
        jdbc.sql("update incoming_invoice set status = 'DONE', purchase_id = :p where id = :id").param("p", in.purchaseId()).param("id", row.id()).update();
        if (in.lines() != null) for (Mapping m : in.lines())
            if (m.productId() != null && m.name() != null && !m.name().isBlank())
                jdbc.sql("insert into supplier_item (supplier_id, their_name, product_id) values (:s, :n, :p) on conflict (supplier_id, their_name) do update set product_id = excluded.product_id")
                        .param("s", supplier).param("n", m.name().trim()).param("p", m.productId()).update();
    }

    @PostMapping("/{id}/ignore")
    void ignore(@PathVariable Long id) {
        if (jdbc.sql("update incoming_invoice set status = 'IGNORED' where id = :id and status = 'NEW'").param("id", id).update() == 0) throw ApiException.rule("Bu fatura bekleyenler arasında değil");
    }

    @PostMapping("/{id}/restore")
    void restore(@PathVariable Long id) {
        if (jdbc.sql("update incoming_invoice set status = 'NEW', purchase_id = null where id = :id and status <> 'NEW'").param("id", id).update() == 0) throw ApiException.rule("Bu fatura zaten bekleyenler arasında");
    }

    // ---- UBL okuma

    private static Element invoice(String xml) {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(true);
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            Document d = f.newDocumentBuilder().parse(new InputSource(new StringReader(xml.strip().replaceFirst("^\\uFEFF", ""))));
            Element root = d.getDocumentElement();
            if ("Invoice".equals(root.getLocalName())) return root;
            // Zarf içinde gelen belge
            NodeList all = d.getElementsByTagNameNS("*", "Invoice");
            if (all.getLength() > 0) return (Element) all.item(0);
        } catch (Exception e) {
            throw ApiException.rule("Dosya okunamadı: e-Fatura (UBL) biçiminde değil");
        }
        throw ApiException.rule("Dosyada fatura yok");
    }

    private static Element first(Element in, String ns, String name) {
        if (in == null) return null;
        for (Node n = in.getFirstChild(); n != null; n = n.getNextSibling())
            if (n instanceof Element e && ns.equals(e.getNamespaceURI()) && name.equals(e.getLocalName())) return e;
        NodeList deep = in.getElementsByTagNameNS(ns, name);
        return deep.getLength() == 0 ? null : (Element) deep.item(0);
    }

    private static String text(Element in, String ns, String name) {
        Element e = first(in, ns, name);
        return e == null ? "" : e.getTextContent().trim();
    }

    private static BigDecimal amount(Element in, String name) {
        return in == null ? BigDecimal.ZERO : number(text(in, CBC, name)).setScale(4, RoundingMode.HALF_UP);
    }

    private static BigDecimal number(String s) {
        try {
            return s == null || s.isBlank() ? BigDecimal.ZERO : new BigDecimal(s.trim());
        } catch (NumberFormatException e) {
            return BigDecimal.ZERO;
        }
    }

    private static LocalDate date(String s, LocalDate fallback) {
        try {
            return s == null || s.length() < 10 ? fallback : LocalDate.parse(s.substring(0, 10));
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    private static Party party(Element side) {
        Element p = side == null ? null : first(side, CAC, "Party");
        if (p == null) return new Party("", null, "", "", "", "", "", "");
        String taxNo = null;
        NodeList ids = p.getElementsByTagNameNS(CBC, "ID");
        for (int i = 0; i < ids.getLength(); i++) {
            Element e = (Element) ids.item(i);
            String scheme = e.getAttribute("schemeID"), v = e.getTextContent().trim();
            if ((scheme.equals("VKN") || scheme.equals("TCKN")) && v.matches("[0-9]{10,11}")) { taxNo = v; break; }
        }
        Element name = first(p, CAC, "PartyName"), person = first(p, CAC, "Person"), address = first(p, CAC, "PostalAddress"), tax = first(p, CAC, "PartyTaxScheme"), contact = first(p, CAC, "Contact");
        String title = name == null ? "" : text(name, CBC, "Name");
        if (title.isBlank() && person != null) title = (text(person, CBC, "FirstName") + " " + text(person, CBC, "FamilyName")).trim();
        return new Party(title, taxNo, tax == null ? "" : text(tax, CBC, "Name"), address == null ? "" : (text(address, CBC, "StreetName") + " " + text(address, CBC, "BuildingNumber")).trim(),
                address == null ? "" : text(address, CBC, "CitySubdivisionName"), address == null ? "" : text(address, CBC, "CityName"), contact == null ? "" : text(contact, CBC, "Telephone"),
                contact == null ? "" : text(contact, CBC, "ElectronicMail"));
    }

    /** UBL birim kodunun gündelik adı; bilinmeyen kod "Adet" sayılır. */
    private static String unit(String code) {
        return switch (code == null ? "" : code) {
            case "KGM" -> "Kg";
            case "LTR" -> "Litre";
            case "MTR" -> "Metre";
            case "MTK" -> "m²";
            case "HUR" -> "Saat";
            case "DAY" -> "Gün";
            case "MON" -> "Ay";
            case "PA" -> "Paket";
            case "BX" -> "Kutu";
            default -> "Adet";
        };
    }

    private static String cut(String s, int max) {
        return s == null ? "" : s.length() <= max ? s : s.substring(0, max);
    }

    private static String nullIfBlank(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
