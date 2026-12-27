package com.derli.portal;

import com.derli.collab.Activity;
import com.derli.common.ApiException;
import com.derli.common.Happened;
import com.derli.customer.Balances;
import com.derli.customer.Statements;
import com.derli.help.HelpController;
import com.derli.mail.MailController;
import com.derli.security.Access;
import com.derli.security.CurrentUser;
import com.derli.settings.Modules;
import com.derli.work.Notifier;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/**
 * Müşteri portalı (Odoo'daki portalın sade hali): müşteriye gizli bir bağlantı verilir; müşteri giriş yapmadan, şifre olmadan kendi faturalarını
 * (PDF'iyle), tekliflerini, servis kayıtlarının durumunu ve hesap hareketlerini görür, teklifi onaylar ya da reddeder, destek talebi bırakır.
 * Portal hiçbir kaydı kendisi tutmaz ve para, stok, belge üretmez: var olan kayıtları yalnızca o müşteriye süzerek gösterir. Teklifin onayı cevaptır;
 * teklifi satışa çevirmek ofisin işidir. Bağlantı uzun ve tahmin edilemezdir; ofis istediği an kapatır ya da yeniler (eski bağlantı çalışmaz).
 * Hangi bölümün görüneceğini açık uygulamalar belirler. Uçlar /api/public/portal altındadır ve oturum istemez.
 */
@RestController
@RequiredArgsConstructor
@Transactional
public class PortalController {
    private final JdbcClient jdbc;
    private final Modules modules;
    private final Balances balances;
    private final Statements statements;
    private final MailController mail;
    private final Activity activity;
    private final Notifier notifier;
    private final CurrentUser currentUser;
    private final HelpController help;
    private final ApplicationEventPublisher events;

    // ---- Ofis tarafı: bağlantıyı vermek, yenilemek, kapatmak

    public record Link(boolean active, String url, Instant createdAt, Instant lastSeen, String email, boolean mailReady) {}
    public record MailInput(@NotBlank @Email @Size(max = 200) String to) {}
    public record Answer(String answer, Instant at, String note) {}

    @GetMapping("/api/portal/customer/{id}")
    @Transactional(readOnly = true)
    Link link(@PathVariable Long id) {
        String email = jdbc.sql("select email from customer where id = :c").param("c", id).query(String.class).optional().orElse(null);
        return jdbc.sql("select active, token, created_at, last_seen from customer_portal where customer_id = :c").param("c", id)
                .query((rs, n) -> new Link(rs.getBoolean(1), url(rs.getString(2)), rs.getTimestamp(3).toInstant(), rs.getTimestamp(4) == null ? null : rs.getTimestamp(4).toInstant(), email, mail.ready())).optional()
                .orElse(new Link(false, null, null, null, email, mail.ready()));
    }

    private static String url(String token) {
        return ServletUriComponentsBuilder.fromCurrentContextPath().path("/portal/" + token).build().toUriString();
    }

    /** Bağlantıyı açar ya da yeniler: her çağrıda yeni bağlantı üretilir, eskisi çalışmaz olur. */
    @PostMapping("/api/portal/customer/{id}")
    Link open(@PathVariable Long id) {
        if (jdbc.sql("select count(*) from customer where id = :c").param("c", id).query(Long.class).single() == 0) throw ApiException.notFound("Müşteri");
        byte[] raw = new byte[24];
        new SecureRandom().nextBytes(raw);
        jdbc.sql("insert into customer_portal (customer_id, token, created_by) values (:c, :t, :u) on conflict (customer_id) do update set token = excluded.token, active = true, created_at = now(), created_by = excluded.created_by, last_seen = null")
                .param("c", id).param("t", HexFormat.of().formatHex(raw)).param("u", currentUser.get().getFullName()).update();
        activity.log("CUSTOMER", id, "Portal bağlantısı verildi");
        return link(id);
    }

    @DeleteMapping("/api/portal/customer/{id}")
    Link close(@PathVariable Long id) {
        jdbc.sql("update customer_portal set active = false where customer_id = :c").param("c", id).update();
        activity.log("CUSTOMER", id, "Portal bağlantısı kapatıldı");
        return link(id);
    }

    @PostMapping("/api/portal/customer/{id}/mail")
    Link send(@PathVariable Long id, @Valid @RequestBody MailInput in) {
        Link l = link(id);
        if (!l.active()) throw ApiException.rule("Önce portal bağlantısını açın");
        String firm = jdbc.sql("select company_name from app_settings limit 1").query(String.class).optional().orElse("");
        String title = jdbc.sql("select title from customer where id = :c").param("c", id).query(String.class).single();
        if (!mail.trySend(in.to().trim(), firm + " müşteri sayfanız", "Sayın " + title + ",\n\nFaturalarınızı, tekliflerinizi ve hesap durumunuzu aşağıdaki bağlantıdan görebilirsiniz. Bağlantı size özeldir, başkasıyla paylaşmayın.\n\n" + l.url() + "\n\n" + firm))
            throw ApiException.rule("E-posta gönderilemedi. Ayarlar, E-posta bölümünü kontrol edin");
        activity.log("CUSTOMER", id, "Portal bağlantısı e-postayla gönderildi: " + in.to().trim());
        return l;
    }

    public record Given(Long customerId, String customer, String email, boolean active, Instant createdAt, Instant lastSeen, String createdBy) {}

    /** Bağlantı verilmiş müşteriler: kime verildi, en son ne zaman açtı. */
    @GetMapping("/api/portal/links")
    @Transactional(readOnly = true)
    List<Given> links() {
        return jdbc.sql("select p.customer_id, c.title as customer, c.email, p.active, p.created_at, p.last_seen, p.created_by from customer_portal p join customer c on c.id = p.customer_id order by p.active desc, p.last_seen desc nulls last, c.title limit 1000")
                .query(Given.class).list();
    }

    /** Satış sayfası: müşterinin portaldan teklife verdiği cevap. */
    @GetMapping("/api/portal/sale/{id}")
    @Transactional(readOnly = true)
    Answer answer(@PathVariable Long id) {
        return jdbc.sql("select portal_answer, portal_answer_at, portal_note from sale_order where id = :s").param("s", id)
                .query((rs, n) -> new Answer(rs.getString(1), rs.getTimestamp(2) == null ? null : rs.getTimestamp(2).toInstant(), rs.getString(3))).optional().orElseThrow(() -> ApiException.notFound("Satış"));
    }

    // ---- Müşteri tarafı: oturum yok, kimlik bağlantıdaki anahtardır

    public record Home(String company, String phone, String email, String customer, BigDecimal balance, BigDecimal overdue, boolean invoices, boolean quotes, boolean tickets, boolean help) {}
    public record InvoiceRow(Long id, String no, LocalDate date, LocalDate due, BigDecimal payable, BigDecimal open) {}
    public record QuoteLine(String description, BigDecimal qty, String unit, BigDecimal unitPrice, BigDecimal net) {}
    public record Quote(Long id, String no, LocalDate date, LocalDate validUntil, BigDecimal net, BigDecimal vat, BigDecimal total, String note, String status, String answer, Instant answeredAt, List<QuoteLine> lines) {}
    public record TicketRow(String no, LocalDate opened, LocalDate completed, String state, boolean open, String device, String complaint, String resolution) {}
    public record HelpRow(String no, String subject, String status, Instant createdAt, String token) {}
    public record Reply(@NotNull Boolean accept, @Size(max = 500) String note) {}
    public record HelpInput(@NotBlank @Size(max = 200) String subject, @NotBlank @Size(max = 8000) String body) {}

    /** Anahtarın müşterisi. Kapalı uygulamada, kapatılmış ya da bilinmeyen bağlantıda sayfa "bulunamadı" der (var olup olmadığı belli edilmez). */
    private long customer(String token) {
        if (!modules.has(Modules.PORTAL) || token == null || token.length() < 32) throw ApiException.notFound("Sayfa");
        Long id = jdbc.sql("select customer_id from customer_portal where token = :t and active").param("t", token).query(Long.class).optional().orElseThrow(() -> ApiException.notFound("Sayfa"));
        jdbc.sql("update customer_portal set last_seen = now() where customer_id = :c and (last_seen is null or last_seen < now() - interval '10 minutes')").param("c", id).update();
        return id;
    }

    /** Okuma işlerinin dayandığı sınıflar oturumdaki kullanıcıya bakar; portal isteğinde kullanıcı yoktur, iş firmanın ilk yöneticisi adına okunur. Değişiklik yapan işlerde kullanılmaz. */
    private <T> T asOffice(Supplier<T> job) {
        String admin = jdbc.sql("select username from app_user where role = 'ADMIN' and active order by id limit 1").query(String.class).optional().orElseThrow(() -> ApiException.notFound("Sayfa"));
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(admin, null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        try {
            return job.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @GetMapping("/api/public/portal/{token}")
    Home home(@PathVariable String token) {
        long c = customer(token);
        var firm = jdbc.sql("select company_name, phone, email from app_settings limit 1").query((rs, n) -> new String[] {rs.getString(1), rs.getString(2), rs.getString(3)}).single();
        Balances.Balance b = asOffice(() -> balances.of(c));
        return new Home(firm[0], firm[1], firm[2], jdbc.sql("select title from customer where id = :c").param("c", c).query(String.class).single(), b.balance(), b.overdue(),
                modules.has(Modules.SATIS), modules.has(Modules.SATIS), modules.has(Modules.SERVIS), modules.has(Modules.DESTEK));
    }

    @GetMapping("/api/public/portal/{token}/invoices")
    List<InvoiceRow> invoices(@PathVariable String token) {
        long c = customer(token);
        if (!modules.has(Modules.SATIS)) return List.of();
        Map<Long, BigDecimal> open = asOffice(() -> balances.openByInvoice(c));
        return jdbc.sql("select id, no, issue_date, due_date, payable from invoice where customer_id = :c and status = 'ISSUED' order by issue_date desc, id desc limit 200").param("c", c)
                .query((rs, n) -> new InvoiceRow(rs.getLong(1), rs.getString(2), rs.getDate(3).toLocalDate(), rs.getDate(4) == null ? null : rs.getDate(4).toLocalDate(), rs.getBigDecimal(5), open.getOrDefault(rs.getLong(1), BigDecimal.ZERO))).list();
    }

    @GetMapping("/api/public/portal/{token}/invoices/{id}/pdf")
    ResponseEntity<ByteArrayResource> invoicePdf(@PathVariable String token, @PathVariable long id) {
        long c = customer(token);
        if (!modules.has(Modules.SATIS) || jdbc.sql("select count(*) from invoice where id = :i and customer_id = :c and status = 'ISSUED'").param("i", id).param("c", c).query(Long.class).single() == 0) throw ApiException.notFound("Fatura");
        return asOffice(() -> mail.pdf("INVOICE", id, "sade", null, null, false, null));
    }

    @GetMapping("/api/public/portal/{token}/quotes")
    List<Quote> quotes(@PathVariable String token) {
        long c = customer(token);
        if (!modules.has(Modules.SATIS)) return List.of();
        return jdbc.sql("select id, no, order_date, valid_until, net, vat, total, note, status, portal_answer, portal_answer_at from sale_order where customer_id = :c and (status = 'QUOTE' or portal_answer is not null) and source_kind is null order by id desc limit 50")
                .param("c", c).query((rs, n) -> new Quote(rs.getLong(1), rs.getString(2), rs.getDate(3).toLocalDate(), rs.getDate(4) == null ? null : rs.getDate(4).toLocalDate(), rs.getBigDecimal(5), rs.getBigDecimal(6), rs.getBigDecimal(7), rs.getString(8),
                        rs.getString(9), rs.getString(10), rs.getTimestamp(11) == null ? null : rs.getTimestamp(11).toInstant(),
                        jdbc.sql("select description, qty, unit, unit_price, net from sale_order_line where order_id = :o order by id").param("o", rs.getLong(1)).query(QuoteLine.class).list())).list();
    }

    /** Müşterinin teklife cevabı. Teklif satışa dönmez: ofise bildirim gider, satışa çevirmek onun işidir. Cevap, teklif hâlâ açıkken değiştirilebilir. */
    @PostMapping("/api/public/portal/{token}/quotes/{id}")
    List<Quote> reply(@PathVariable String token, @PathVariable long id, @Valid @RequestBody Reply in) {
        long c = customer(token);
        var q = jdbc.sql("select no, created_by from sale_order where id = :i and customer_id = :c and status = 'QUOTE' and source_kind is null").param("i", id).param("c", c)
                .query((rs, n) -> new String[] {rs.getString(1), rs.getString(2)}).optional().orElseThrow(() -> ApiException.rule("Bu teklif artık cevaplanamıyor"));
        String title = jdbc.sql("select title from customer where id = :c").param("c", c).query(String.class).single();
        String note = in.note() == null || in.note().isBlank() ? null : in.note().trim();
        jdbc.sql("update sale_order set portal_answer = :a, portal_answer_at = now(), portal_note = :n where id = :i").param("a", in.accept() ? "ACCEPTED" : "REJECTED").param("n", note, java.sql.Types.VARCHAR).param("i", id).update();
        String what = in.accept() ? "Müşteri teklifi portaldan onayladı" : "Müşteri teklifi portaldan reddetti";
        activity.flowBy(title, "SALE", id, what + (note == null ? "" : ": " + note));
        notifier.sendFromOutside(jdbc.sql("select a.id from app_user a where a.active and (a.username = :u or " + Access.sqlCan("a", Access.SATIS) + ")").param("u", q[1]).query(Long.class).list(), q[0] + ": " + what + " (" + title + ")", "/satislar/" + id);
        events.publishEvent(new Happened("teklif.cevaplandi", id));
        return quotes(token);
    }

    @GetMapping("/api/public/portal/{token}/tickets")
    List<TicketRow> tickets(@PathVariable String token) {
        long c = customer(token);
        if (!modules.has(Modules.SERVIS)) return List.of();
        return jdbc.sql("""
                select t.no, t.opened_at::date, t.completed_at::date, coalesce(st.name, ''), t.status in ('OPEN','IN_PROGRESS','WAITING_PART'), nullif(concat_ws(' ', d.brand, d.model), ''), t.complaint, t.resolution
                from ticket t left join ticket_state st on st.id = t.state_id left join device d on d.id = t.device_id where t.customer_id = :c and t.status <> 'CANCELLED' order by t.id desc limit 100
                """).param("c", c).query((rs, n) -> new TicketRow(rs.getString(1), rs.getDate(2).toLocalDate(), rs.getDate(3) == null ? null : rs.getDate(3).toLocalDate(), rs.getString(4), rs.getBoolean(5), rs.getString(6), rs.getString(7), rs.getString(8))).list();
    }

    /** Son on iki ayın hesap hareketleri ve ödenmemiş belgeler; ekstreyle aynı hesaptır. */
    @GetMapping("/api/public/portal/{token}/statement")
    Statements.Statement statement(@PathVariable String token) {
        long c = customer(token);
        return asOffice(() -> statements.of(c, LocalDate.now().minusMonths(12).withDayOfMonth(1), LocalDate.now(), true));
    }

    @GetMapping("/api/public/portal/{token}/help")
    List<HelpRow> helpList(@PathVariable String token) {
        long c = customer(token);
        if (!modules.has(Modules.DESTEK)) return List.of();
        return jdbc.sql("select no, subject, status, created_at, token from help_request where customer_id = :c and status <> 'CANCELLED' order by id desc limit 50").param("c", c)
                .query((rs, n) -> new HelpRow(rs.getString(1), rs.getString(2), rs.getString(3), rs.getTimestamp(4).toInstant(), rs.getString(5))).list();
    }

    /** Portaldan destek talebi: müşteri kartına bağlı açılır; yazışma var olan izleme sayfasından sürer. Saatte en çok beş talep. */
    @PostMapping("/api/public/portal/{token}/help")
    List<HelpRow> helpOpen(@PathVariable String token, @Valid @RequestBody HelpInput in) {
        long c = customer(token);
        if (!modules.has(Modules.DESTEK)) throw ApiException.notFound("Sayfa");
        if (jdbc.sql("select count(*) from help_request where customer_id = :c and created_at > now() - interval '1 hour'").param("c", c).query(Long.class).single() >= 5)
            throw ApiException.rule("Kısa sürede çok talep açtınız. Lütfen biraz sonra yeniden deneyin ya da bizi arayın");
        help.fromPortal(c, in.subject(), in.body());
        return helpList(token);
    }
}
