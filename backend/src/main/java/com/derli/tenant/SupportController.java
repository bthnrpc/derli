package com.derli.tenant;

import com.derli.common.ApiException;
import com.derli.mail.MailController;
import com.derli.security.AppUser;
import com.derli.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;

/**
 * Derlip'e yaz: programı kullanan her kullanıcı hata bildirir, soru sorar, istekte bulunur; kurulumu işleten (ana adresin yöneticisi) bütün firmaların taleplerini tek listede görür ve cevaplar.
 * Kayıtlar ana veritabanındadır; firmanın kendi veritabanına yalnızca "cevap geldi" bildirimi yazılır. Bu, firmanın kendi müşterileri için olan Yardım masası uygulamasından ayrıdır.
 * Kullanıcı yalnızca kendi yazdığını, firmanın yöneticisi firmasının bütün taleplerini görür. Tek firmalı kurulumda talepler aynı kurulumun yöneticisine düşer.
 */
@Slf4j
@RestController
public class SupportController {
    public record Ticket(Long id, String tenant, String firm, String username, String fullName, String email, String kind, String message, String page, String browser, String status, Instant createdAt, Instant updatedAt) {}
    public record Reply(Long id, boolean fromUs, String author, String body, Instant createdAt) {}
    public record Detail(Ticket ticket, List<Reply> replies) {}
    public record Input(@NotBlank @Pattern(regexp = "HATA|SORU|ISTEK") String kind, @NotBlank @Size(max = 5000) String message, @Size(max = 300) String page, @Size(max = 300) String browser) {}
    public record ReplyInput(@NotBlank @Size(max = 5000) String body) {}
    public record Inbox(List<Ticket> tickets, long open) {}

    private final Tenants tenants;
    private final CurrentUser currentUser;
    private final MailController mail;

    SupportController(Tenants tenants, CurrentUser currentUser, MailController mail) {
        this.tenants = tenants;
        this.currentUser = currentUser;
        this.mail = mail;
    }

    private JdbcClient base() {
        return JdbcClient.create(tenants.base());
    }

    private static final String TICKET = "select id, tenant, firm, username, full_name, email, kind, message, page, browser, status, created_at, updated_at from support_ticket";

    private static String here() {
        String slug = Tenants.current();
        return slug == null ? "-" : slug;
    }

    private List<Reply> replies(Long id) {
        return base().sql("select id, from_us, author, body, created_at from support_reply where ticket_id = :t order by id").param("t", id).query(Reply.class).list();
    }

    // ---- Firmanın kullanıcısı

    @GetMapping("/api/support")
    List<Ticket> mine() {
        AppUser u = currentUser.get();
        return base().sql(TICKET + " where tenant = :t and (:admin or username = :u) order by id desc limit 200").param("t", here()).param("admin", u.getRole() == AppUser.Role.ADMIN).param("u", u.getUsername())
                .query(Ticket.class).list();
    }

    @PostMapping("/api/support")
    Detail create(@Valid @RequestBody Input in) {
        AppUser u = currentUser.get();
        String slug = here();
        String firm = slug.equals("-") ? "Ana kurulum" : base().sql("select name from tenant where slug = :s").param("s", slug).query(String.class).optional().orElse(slug);
        if (base().sql("select count(*) from support_ticket where tenant = :t and username = :u and created_at > now() - interval '1 hour'").param("t", slug).param("u", u.getUsername()).query(Long.class).single() >= 20)
            throw ApiException.rule("Bir saatte çok fazla talep yazdınız; biraz sonra yeniden deneyin");
        Long id = base().sql("insert into support_ticket (tenant, firm, username, full_name, email, kind, message, page, browser) values (:t, :f, :u, :n, :e, :k, :m, :p, :b) returning id").param("t", slug).param("f", firm)
                .param("u", u.getUsername()).param("n", u.getFullName()).param("e", u.getEmail(), java.sql.Types.VARCHAR).param("k", in.kind()).param("m", in.message().trim())
                .param("p", blank(in.page()), java.sql.Types.VARCHAR).param("b", blank(in.browser()), java.sql.Types.VARCHAR).query(Long.class).single();
        String label = switch (in.kind()) {
            case "HATA" -> "Hata bildirimi";
            case "ISTEK" -> "İstek";
            default -> "Soru";
        };
        String summary = label + ": " + firm + ", " + u.getFullName();
        // Kurulumu işletenlere haber: ana veritabanındaki yöneticilere bildirim, iletişim adresi girildiyse e-posta
        base().sql("insert into notification (user_id, message, link) select id, :m, :l from app_user where role = 'ADMIN' and active and not service").param("m", summary).param("l", "/firmalar/destek/" + id).update();
        try {
            String to = base().sql("select contact_email from app_settings limit 1").query(String.class).optional().orElse(null);
            if (to != null && !to.isBlank()) mail.sendFromPlatform(to, "Derlip: " + summary, in.message().trim() + "\n\nSayfa: " + (in.page() == null ? "-" : in.page()));
        } catch (RuntimeException e) {
            log.info("Destek talebi e-postası gönderilemedi: {}", e.getMessage());
        }
        return new Detail(one(id), replies(id));
    }

    private Ticket one(Long id) {
        return base().sql(TICKET + " where id = :id").param("id", id).query(Ticket.class).optional().orElseThrow(() -> ApiException.notFound("Talep"));
    }

    /** Talep bu firmanınsa ve kullanıcı yazanıysa (ya da firmanın yöneticisiyse) döner. */
    private Ticket own(Long id) {
        Ticket t = one(id);
        AppUser u = currentUser.get();
        if (!t.tenant().equals(here()) || !(u.getRole() == AppUser.Role.ADMIN || t.username().equals(u.getUsername()))) throw ApiException.notFound("Talep");
        return t;
    }

    @GetMapping("/api/support/{id}")
    Detail get(@PathVariable Long id) {
        return new Detail(own(id), replies(id));
    }

    @PostMapping("/api/support/{id}/reply")
    Detail reply(@PathVariable Long id, @Valid @RequestBody ReplyInput in) {
        Ticket t = own(id);
        base().sql("insert into support_reply (ticket_id, from_us, author, body) values (:t, false, :a, :b)").param("t", id).param("a", currentUser.get().getFullName()).param("b", in.body().trim()).update();
        base().sql("update support_ticket set status = 'OPEN', updated_at = now() where id = :id").param("id", id).update();
        base().sql("insert into notification (user_id, message, link) select id, :m, :l from app_user where role = 'ADMIN' and active and not service").param("m", "Talebe cevap yazıldı: " + t.firm() + ", " + t.fullName())
                .param("l", "/firmalar/destek/" + id).update();
        return get(id);
    }

    // ---- Kurulumu işleten (ana adresin yöneticisi; tek firmalı kurulumda kurulumun yöneticisi)

    private void host() {
        if (tenants.enabled() && Tenants.current() != null) throw ApiException.notFound("Sayfa");
    }

    @GetMapping("/api/firms/support")
    Inbox inbox(@RequestParam(defaultValue = "OPEN") String status) {
        host();
        return new Inbox(base().sql(TICKET + " where (:s = 'ALL' or status = :s) order by updated_at desc limit 300").param("s", status).query(Ticket.class).list(),
                base().sql("select count(*) from support_ticket where status = 'OPEN'").query(Long.class).single());
    }

    @GetMapping("/api/firms/support/{id}")
    Detail read(@PathVariable Long id) {
        host();
        return new Detail(one(id), replies(id));
    }

    /** Cevap yazılır; talebi yazan kullanıcıya kendi firmasında bildirim, e-postası varsa e-posta gider. */
    @PostMapping("/api/firms/support/{id}/reply")
    Detail answer(@PathVariable Long id, @Valid @RequestBody ReplyInput in) {
        host();
        Ticket t = one(id);
        base().sql("insert into support_reply (ticket_id, from_us, author, body) values (:t, true, :a, :b)").param("t", id).param("a", "Derlip destek").param("b", in.body().trim()).update();
        base().sql("update support_ticket set status = 'ANSWERED', updated_at = now() where id = :id").param("id", id).update();
        String note = "Derlip'e yazdığınız talebe cevap geldi";
        try {
            if (t.tenant().equals("-")) base().sql("insert into notification (user_id, message, link) select id, :m, :l from app_user where username = :u and active").param("m", note).param("l", "/yardim/" + id).param("u", t.username()).update();
            else tenants.inFirm(t.tenant(), db -> db.sql("insert into notification (user_id, message, link) select id, :m, :l from app_user where username = :u and active").param("m", note).param("l", "/yardim/" + id)
                    .param("u", t.username()).update());
            if (t.email() != null && !t.email().isBlank()) mail.sendFromPlatform(t.email(), "Derlip: talebinize cevap geldi", in.body().trim() + "\n\nCevap yazmak için Derlip'te sağ üstteki hesap menüsünden \"Derlip'e yaz\"a girin.");
        } catch (RuntimeException e) {
            log.info("Destek cevabının bildirimi gönderilemedi ({}): {}", t.tenant(), e.getMessage());
        }
        return read(id);
    }

    @PostMapping("/api/firms/support/{id}/close")
    Detail close(@PathVariable Long id) {
        host();
        base().sql("update support_ticket set status = 'CLOSED', updated_at = now() where id = :id").param("id", id).update();
        return read(id);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
