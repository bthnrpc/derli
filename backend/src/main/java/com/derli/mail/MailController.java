package com.derli.mail;

import com.derli.billing.Invoice;
import com.derli.billing.InvoiceService;
import com.derli.common.ApiException;
import com.derli.common.Vault;
import com.derli.customer.Customer;
import com.derli.customer.CustomerRepository;
import com.derli.sale.SaleService;
import com.derli.security.AppUser;
import com.derli.security.CurrentUser;
import com.derli.settings.SettingsController;
import com.openhtmltopdf.outputdevice.helper.BaseRendererBuilder;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import jakarta.mail.internet.MimeMessage;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.sql.Types;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Belgeyi (fatura, teklif, satış) PDF'e çevirir ve müşteriye e-postayla gönderir.
 * Giden sunucu Ayarlar'dan girilir; şifre şifreli saklanır ve hiçbir cevapta geri dönmez.
 */
@RestController
@RequestMapping("/api/mail")
@RequiredArgsConstructor
public class MailController {
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private final JdbcClient jdbc;
    private final Vault vault;
    private final CurrentUser currentUser;
    private final SettingsController settings;
    private final InvoiceService invoices;
    private final SaleService sales;
    private final CustomerRepository customers;
    private final com.derli.collab.Activity activity;

    public record Settings(boolean ready, String host, Integer port, String security, String username, boolean hasPassword, String fromAddress, String fromName) {}
    public record SettingsInput(@NotBlank @Size(max = 200) String host, @NotNull @Min(1) @Max(65535) Integer port, @NotNull @Pattern(regexp = "STARTTLS|SSL|NONE") String security,
                                @Size(max = 200) String username, @Size(max = 200) String password, @NotBlank @Email @Size(max = 200) String fromAddress, @Size(max = 120) String fromName) {}
    public record TestInput(@NotBlank @Email String to) {}
    public record SendInput(@NotNull @Pattern(regexp = "INVOICE|SALE") String kind, @NotNull Long id, @NotBlank @Email @Size(max = 200) String to, @Size(max = 300) String subject, @Size(max = 4000) String message,
                            @Pattern(regexp = "sade|kutulu|kalin|cizgili|serit") String theme) {}
    public record Sent(String to, String subject, Instant sentAt, String sentBy) {}
    private record Saved(String host, int port, String security, String username, byte[] passwordEnc, String fromAddress, String fromName) {}
    private record Line(String description, BigDecimal qty, String unit, BigDecimal unitPrice, int vatRate, BigDecimal net) {}
    private record Doc(String kind, String no, LocalDate date, List<String[]> extra, String customer, String customerAddress, String customerTax, String customerEmail, List<Line> lines,
                       BigDecimal net, BigDecimal vat, List<String[]> totals, BigDecimal total, String note) {}

    // ---- Ayar

    @GetMapping("/settings")
    Settings get() {
        return saved().map(s -> new Settings(true, s.host(), s.port(), s.security(), s.username(), s.passwordEnc() != null, s.fromAddress(), s.fromName())).orElse(new Settings(false, "", 587, "STARTTLS", "", false, "", ""));
    }

    @PutMapping("/settings")
    void save(@Valid @RequestBody SettingsInput in) {
        if (currentUser.get().getRole() != AppUser.Role.ADMIN) throw ApiException.forbidden();
        boolean fresh = in.password() != null && !in.password().isBlank();
        byte[] password = fresh ? vault.encrypt(in.password()) : saved().map(Saved::passwordEnc).orElse(null);
        jdbc.sql("""
                insert into mail_settings (id, host, port, security, username, password_enc, from_address, from_name) values (1, :h, :p, :s, :u, :pw, :f, :n)
                on conflict (id) do update set host = excluded.host, port = excluded.port, security = excluded.security, username = excluded.username, password_enc = excluded.password_enc,
                  from_address = excluded.from_address, from_name = excluded.from_name
                """).param("h", in.host().trim()).param("p", in.port()).param("s", in.security()).param("u", blank(in.username()), Types.VARCHAR).param("pw", blank(in.username()) == null ? null : password, Types.BINARY)
                .param("f", in.fromAddress().trim()).param("n", blank(in.fromName()), Types.VARCHAR).update();
    }

    /** Ayarın çalıştığını görmek için deneme iletisi. */
    @PostMapping("/test")
    void test(@Valid @RequestBody TestInput in) {
        if (currentUser.get().getRole() != AppUser.Role.ADMIN) throw ApiException.forbidden();
        deliver(in.to(), "Derlip deneme iletisi", "E-posta ayarınız çalışıyor.", null, null);
        log("TEST", null, in.to(), "Derlip deneme iletisi");
    }

    // ---- Belge

    /** Belgenin PDF'i; e-postaya eklenen dosyanın aynısıdır. */
    @GetMapping("/pdf/{kind}/{id}")
    @Transactional(readOnly = true)
    public ResponseEntity<ByteArrayResource> pdf(@PathVariable String kind, @PathVariable long id, @RequestParam(defaultValue = "sade") String theme) {
        Doc d = doc(kind, id);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(d.no() + ".pdf", java.nio.charset.StandardCharsets.UTF_8).build().toString())
                .body(new ByteArrayResource(render(d, theme)));
    }

    @GetMapping("/sent/{kind}/{id}")
    List<Sent> sent(@PathVariable String kind, @PathVariable long id) {
        return jdbc.sql("select to_address, subject, sent_at, sent_by from mail_log where kind = :k and ref_id = :i order by id desc").param("k", kind).param("i", id)
                .query((rs, n) -> new Sent(rs.getString(1), rs.getString(2), rs.getTimestamp(3).toInstant(), rs.getString(4))).list();
    }

    @PostMapping("/send")
    @Transactional
    public void send(@Valid @RequestBody SendInput in) {
        Doc d = doc(in.kind(), in.id());
        String company = settings.get().companyName();
        String subject = in.subject() != null && !in.subject().isBlank() ? in.subject().trim() : (company.isBlank() ? "" : company + ": ") + d.kind() + " " + d.no();
        String body = in.message() != null && !in.message().isBlank() ? in.message().trim() : "Merhaba,\n\n" + d.no() + " numaralı " + d.kind().toLowerCase(new Locale("tr")) + " ektedir.\n\nİyi çalışmalar." + (company.isBlank() ? "" : "\n" + company);
        deliver(in.to(), subject, body, d.no() + ".pdf", render(d, in.theme() == null ? "sade" : in.theme()));
        log(in.kind(), in.id(), in.to(), subject);
        activity.log(in.kind(), in.id(), "E-postayla gönderildi: " + in.to());
    }

    private void log(String kind, Long id, String to, String subject) {
        jdbc.sql("insert into mail_log (kind, ref_id, to_address, subject, sent_by) values (:k, :i, :t, :s, :b)").param("k", kind).param("i", id, Types.BIGINT).param("t", to).param("s", subject.length() > 300 ? subject.substring(0, 300) : subject)
                .param("b", currentUser.get().getFullName()).update();
    }

    private Doc doc(String kind, long id) {
        if (kind.equals("INVOICE")) {
            Invoice i = invoices.find(id);
            Customer c = i.getCustomer();
            List<String[]> totals = new ArrayList<>();
            if (i.getWithheld() != null && i.getWithheld().signum() != 0) totals.add(new String[] {"KDV tevkifatı", money(i.getWithheld().negate())});
            return new Doc(i.getStatus() == Invoice.Status.DRAFT ? "Fatura taslağı" : "Fatura", i.getNo() == null ? "Taslak" : i.getNo(), i.getIssueDate(), i.getDueDate() == null ? List.of() : List.<String[]>of(new String[] {"Vade", i.getDueDate().format(DAY)}),
                    c.getTitle(), c.getAddress(), tax(c), c.getEmail(), i.getLines().stream().map(l -> new Line(l.getDescription(), l.getQty(), l.getUnit(), l.getUnitPrice(), l.getVatRate(), l.getNet())).toList(),
                    i.getNet(), i.getVat(), totals, i.getPayable(), null);
        }
        if (kind.equals("SALE")) {
            SaleService.Detail d = sales.get(id);
            SaleService.Sale s = d.sale();
            Customer c = customers.findById(s.customerId()).orElseThrow(() -> ApiException.notFound("Müşteri"));
            return new Doc(s.status().equals("QUOTE") ? "Teklif" : "Satış", s.no(), s.orderDate(), s.validUntil() == null ? List.of() : List.<String[]>of(new String[] {"Geçerlilik", s.validUntil().format(DAY)}),
                    c.getTitle(), c.getAddress(), tax(c), c.getEmail(), d.lines().stream().map(l -> new Line(l.description(), l.qty(), l.unit(), l.unitPrice(), l.vatRate(), l.net())).toList(),
                    s.net(), s.vat(), List.of(), s.total(), s.note());
        }
        throw ApiException.rule("Bu belge türü gönderilemez");
    }

    private static String tax(Customer c) {
        String office = c.getTaxOffice() == null ? "" : c.getTaxOffice(), no = c.getTaxNo() == null || c.getTaxNo().isBlank() ? "" : "VKN " + c.getTaxNo();
        return (office + (office.isBlank() || no.isBlank() ? "" : ", ") + no).trim();
    }

    // ---- PDF

    private byte[] render(Doc d, String theme) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PdfRendererBuilder b = new PdfRendererBuilder();
            b.useFont(() -> MailController.class.getResourceAsStream("/net/sf/jasperreports/fonts/dejavu/DejaVuSans.ttf"), "DejaVu Sans", 400, BaseRendererBuilder.FontStyle.NORMAL, true);
            b.useFont(() -> MailController.class.getResourceAsStream("/net/sf/jasperreports/fonts/dejavu/DejaVuSans-Bold.ttf"), "DejaVu Sans", 700, BaseRendererBuilder.FontStyle.NORMAL, true);
            b.withHtmlContent(html(d, theme), null);
            b.toStream(out);
            b.run();
            return out.toByteArray();
        } catch (java.io.IOException e) {
            throw new IllegalStateException("PDF üretilemedi", e);
        }
    }

    /** Belgenin XHTML'i. PDF çevirici CSS 2.1 bilir: yerleşim tabloyla yapılır, esnek kutu ve ızgara kullanılmaz. */
    private String html(Doc d, String theme) {
        var s = settings.get();
        String place = String.join(", ", java.util.stream.Stream.of(s.address(), s.district(), s.city()).filter(x -> x != null && !x.isBlank()).toList());
        String companyTax = String.join(", ", java.util.stream.Stream.of(s.taxOffice(), s.taxNo() == null || s.taxNo().isBlank() ? "" : "VKN " + s.taxNo()).filter(x -> x != null && !x.isBlank()).toList());
        String contact = String.join(", ", java.util.stream.Stream.of(s.phone(), s.email()).filter(x -> x != null && !x.isBlank()).toList());
        StringBuilder h = new StringBuilder();
        h.append("<html><head><style>").append(CSS).append("</style></head><body class=\"t-").append(esc(theme)).append("\">");
        h.append("<table class=\"head\"><tr><td><div class=\"company\">").append(esc(s.companyName().isBlank() ? "Firma adı" : s.companyName())).append("</div>").append(p(place)).append(p(companyTax)).append(p(contact))
                .append("</td><td class=\"title\"><div class=\"kind\">").append(esc(d.kind())).append("</div><div class=\"no\">").append(esc(d.no())).append("</div></td></tr></table>");
        h.append("<table class=\"meta\"><tr><td><div class=\"label\">Müşteri</div><div class=\"customer\">").append(esc(d.customer())).append("</div>").append(p(d.customerAddress())).append(p(d.customerTax())).append("</td><td class=\"facts\"><table>");
        if (d.date() != null) h.append("<tr><td>Tarih</td><td class=\"num\"><b>").append(d.date().format(DAY)).append("</b></td></tr>");
        for (String[] e : d.extra()) h.append("<tr><td>").append(esc(e[0])).append("</td><td class=\"num\"><b>").append(esc(e[1])).append("</b></td></tr>");
        h.append("</table></td></tr></table>");
        h.append("<table class=\"lines\"><thead><tr><th>Açıklama</th><th class=\"num\">Miktar</th><th class=\"num\">Birim fiyat</th><th class=\"num\">KDV</th><th class=\"num\">Tutar</th></tr></thead><tbody>");
        for (Line l : d.lines())
            h.append("<tr><td>").append(esc(l.description())).append("</td><td class=\"num\">").append(esc(l.qty().stripTrailingZeros().toPlainString().replace('.', ','))).append(' ').append(esc(l.unit())).append("</td><td class=\"num\">").append(money(l.unitPrice()))
                    .append("</td><td class=\"num\">%").append(l.vatRate()).append("</td><td class=\"num\">").append(money(l.net())).append("</td></tr>");
        h.append("</tbody></table><table class=\"foot\"><tr><td class=\"note\">");
        if (d.note() != null && !d.note().isBlank()) h.append("<div class=\"label\">Not</div><p>").append(esc(d.note()).replace("\n", "<br/>")).append("</p>");
        h.append("</td><td class=\"totals\"><table><tr><td>Ara toplam</td><td class=\"num\"><b>").append(money(d.net())).append("</b></td></tr><tr><td>KDV</td><td class=\"num\"><b>").append(money(d.vat())).append("</b></td></tr>");
        for (String[] e : d.totals()) h.append("<tr><td>").append(esc(e[0])).append("</td><td class=\"num\"><b>").append(e[1]).append("</b></td></tr>");
        h.append("<tr class=\"grand\"><td>Genel toplam</td><td class=\"num\">").append(money(d.total())).append("</td></tr></table></td></tr></table></body></html>");
        return h.toString();
    }

    private static final String CSS = """
            @page { size: A4; margin: 16mm; }
            body { font-family: 'DejaVu Sans'; font-size: 9.5pt; line-height: 1.45; color: #1f2d38; }
            table { width: 100%; border-collapse: collapse; } td, th { vertical-align: top; text-align: left; }
            p { margin: 0; color: #5b6c79; } .num { text-align: right; white-space: nowrap; }
            .label { font-size: 7.5pt; font-weight: 700; letter-spacing: 1px; text-transform: uppercase; color: #5b6c79; margin-bottom: 3px; }
            .head td { padding-bottom: 14pt; border-bottom: 2px solid #1f2d38; } .company { font-size: 14pt; font-weight: 700; margin-bottom: 3px; }
            .title { text-align: right; } .kind { font-size: 19pt; font-weight: 700; } .no { font-size: 11pt; font-weight: 700; color: #5b6c79; }
            .meta { margin: 18pt 0; } .customer { font-size: 11.5pt; font-weight: 700; } .facts { width: 38%; } .facts td { padding: 1pt 0; color: #5b6c79; } .facts b { color: #1f2d38; }
            .lines th { padding: 6pt 7pt; font-size: 8.5pt; color: #5b6c79; border-bottom: 1px solid #1f2d38; } .lines td { padding: 7pt; border-bottom: 1px solid #d5dee5; }
            .foot { margin-top: 18pt; } .totals { width: 42%; } .totals td { padding: 2pt 0; color: #5b6c79; } .totals b { color: #1f2d38; }
            .totals .grand td { padding-top: 6pt; border-top: 2px solid #1f2d38; font-size: 12pt; font-weight: 700; color: #1f2d38; }
            .t-kutulu .head td { padding: 12pt; border: 1px solid #1f2d38; } .t-kutulu .lines { border: 1px solid #d5dee5; } .t-kutulu .lines th { background: #eef3f6; border-bottom: 1px solid #d5dee5; }
            .t-kutulu .lines td, .t-kutulu .lines th { border-left: 1px solid #d5dee5; }
            .t-kalin .head td { padding: 16pt; background: #1f2d38; border: 0; color: #ffffff; } .t-kalin .head p, .t-kalin .no { color: #c8d4dc; } .t-kalin .kind { text-transform: uppercase; font-size: 23pt; }
            .t-kalin .lines th { background: #1f2d38; color: #ffffff; border: 0; } .t-kalin .totals .grand td { padding: 7pt 8pt; background: #1f2d38; color: #ffffff; border: 0; }
            .t-cizgili .head td { border-bottom: 1px solid #d5dee5; } .t-cizgili .lines td { border: 0; } .t-cizgili .lines tbody tr:nth-child(odd) td { background: #f2f6f9; } .t-cizgili .lines th { border-bottom: 2px solid #0f6a88; color: #0f6a88; }
            .t-serit { border-left: 10pt solid #0f6a88; padding-left: 14pt; } .t-serit .head td { border-bottom: 1px solid #d5dee5; } .t-serit .kind, .t-serit .company { color: #0f6a88; }
            .t-serit .lines th { border-bottom: 2px solid #0f6a88; } .t-serit .totals .grand td { border-top-color: #0f6a88; color: #0f6a88; }
            """;

    private static String p(String text) {
        return text == null || text.isBlank() ? "" : "<p>" + esc(text) + "</p>";
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static String money(BigDecimal v) {
        DecimalFormatSymbols sym = new DecimalFormatSymbols(new Locale("tr", "TR"));
        return new DecimalFormat("#,##0.00", sym).format(v == null ? BigDecimal.ZERO : v) + " ₺";
    }

    // ---- Gönderim

    private void deliver(String to, String subject, String text, String fileName, byte[] pdf) {
        Saved s = saved().orElseThrow(() -> ApiException.rule("E-posta ayarı yapılmamış. Ayarlar, E-posta bölümünden giden sunucuyu girin"));
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(s.host());
        sender.setPort(s.port());
        sender.setDefaultEncoding("UTF-8");
        Properties props = sender.getJavaMailProperties();
        props.put("mail.smtp.connectiontimeout", "10000");
        props.put("mail.smtp.timeout", "20000");
        props.put("mail.smtp.writetimeout", "20000");
        if (s.security().equals("STARTTLS")) { props.put("mail.smtp.starttls.enable", "true"); props.put("mail.smtp.starttls.required", "true"); }
        if (s.security().equals("SSL")) props.put("mail.smtp.ssl.enable", "true");
        if (s.username() != null) {
            props.put("mail.smtp.auth", "true");
            sender.setUsername(s.username());
            if (s.passwordEnc() != null) sender.setPassword(vault.decrypt(s.passwordEnc()));
        }
        try {
            MimeMessage msg = sender.createMimeMessage();
            MimeMessageHelper m = new MimeMessageHelper(msg, pdf != null, "UTF-8");
            if (s.fromName() == null) m.setFrom(s.fromAddress()); else m.setFrom(s.fromAddress(), s.fromName());
            m.setTo(to);
            m.setSubject(subject);
            m.setText(text);
            if (pdf != null) m.addAttachment(fileName, new ByteArrayResource(pdf), "application/pdf");
            sender.send(msg);
        } catch (MailException | jakarta.mail.MessagingException | java.io.UnsupportedEncodingException e) {
            String why = e.getMessage() == null ? "" : e.getMessage();
            throw ApiException.rule("E-posta gönderilemedi. Sunucu adresini, kapıyı ve şifreyi kontrol edin" + (why.contains("Authentication") || why.contains("535") ? " (sunucu kullanıcı adı ya da şifreyi kabul etmedi)" : ""));
        }
    }

    private java.util.Optional<Saved> saved() {
        return jdbc.sql("select host, port, security, username, password_enc, from_address, from_name from mail_settings where id = 1")
                .query((rs, n) -> new Saved(rs.getString(1), rs.getInt(2), rs.getString(3), rs.getString(4), rs.getBytes(5), rs.getString(6), rs.getString(7))).optional();
    }

    private static String blank(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }
}
