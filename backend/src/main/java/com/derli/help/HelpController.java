package com.derli.help;

import com.derli.collab.Activity;
import com.derli.collab.RecordAccess;
import com.derli.collab.SimpleRecords;
import com.derli.common.ApiException;
import com.derli.common.DocumentNumbers;
import com.derli.common.Paging;
import com.derli.security.AppUser;
import com.derli.security.CurrentUser;
import com.derli.work.Notifier;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.sql.Types;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * Yardım masası (Odoo'daki yardım masasının sade hali): müşterinin sorusu, şikâyeti ve isteği. Servis kaydından farkı: cihaz, parça ve ücret yoktur;
 * yazışmadır. Talep ofisten ya da (açılırsa) herkese açık formdan gelir; konu türü tanım listesidir (HELP_TYPE). Durumlar sabittir, çünkü süre
 * hesabı onlara bakar: OPEN bizde bekliyor, WAITING müşterinin cevabı bekleniyor, SOLVED çözüldü, CANCELLED iptal. Cevap süresi hedefi
 * (saat) ayardır; hedefi geçen açık talep "geciken" sayılır. Müşteri talebini formun verdiği bağlantıdan izler ve oradan cevap yazar.
 */
@RestController
@RequiredArgsConstructor
@Transactional
public class HelpController {
    private static final String FROM = " from help_request h left join customer c on c.id = h.customer_id left join definition t on t.id = h.type_id left join app_user u on u.id = h.assignee_user_id";
    private static final String LATE = "h.status = 'OPEN' and h.due_at is not null and h.due_at < now()";
    private static final String COLS = """
            select h.id, h.no, h.subject, h.customer_id, coalesce(c.title, h.contact_name, h.email) as who, h.type_id, t.name as type_name, h.priority, h.status, h.assignee_user_id, u.full_name as assignee,
                   h.from_form, h.due_at, (h.status = 'OPEN' and h.due_at is not null and h.due_at < now()) as late, h.created_at
            """;
    private static final Map<String, String> SORT = Map.of("no", "h.id", "subject", "tr_norm(h.subject)", "who", "tr_norm(coalesce(c.title, h.contact_name, h.email, ''))", "due", "h.due_at", "status", "h.status",
            "priority", "case h.priority when 'HIGH' then 0 when 'NORMAL' then 1 else 2 end", "assignee", "u.full_name");

    private final JdbcClient jdbc;
    private final DocumentNumbers numbers;
    private final CurrentUser currentUser;
    private final Activity activity;
    private final Notifier notifier;
    private final com.derli.mail.MailController mail;
    private final org.springframework.context.ApplicationEventPublisher happenings;

    public record Row(Long id, String no, String subject, Long customerId, String who, Long typeId, String typeName, String priority, String status, Long assigneeUserId, String assignee, boolean fromForm, Instant dueAt,
                      boolean late, Instant createdAt) {}
    /** mailed: cevap müşteriye e-postayla da gitti. */
    public record Message(Long id, boolean fromCustomer, String author, String body, Instant createdAt, boolean mailed) {}
    public record Detail(Row request, String contactName, String email, String phone, String token, Instant firstReplyAt, Instant closedAt, List<Message> messages) {}
    public record Input(@NotBlank @Size(max = 200) String subject, @Size(max = 8000) String body, Long customerId, @Size(max = 120) String contactName, @Email @Size(max = 160) String email, @Size(max = 40) String phone,
                        Long typeId, @Pattern(regexp = "LOW|NORMAL|HIGH") String priority, Long assigneeUserId) {}
    public record Reply(@NotBlank @Size(max = 8000) String body) {}
    public record Status(@NotNull @Pattern(regexp = "OPEN|WAITING|SOLVED|CANCELLED") String status) {}
    public record Option(Long id, String name) {}
    public record Options(List<Option> types, List<Option> users) {}
    /** mail: ofisin cevabı ve formdan gelen talebin alındı bilgisi müşteriye e-postayla da gider (Ayarlar, E-posta'daki hesaptan). */
    public record Settings(@NotNull @Min(1) @Max(720) Integer slaHours, boolean publicForm, Boolean mail) {}

    @GetMapping("/api/help/options")
    @Transactional(readOnly = true)
    Options options() {
        return new Options(types(), jdbc.sql("select a.id, a.full_name as name from app_user a where a.active and " + com.derli.security.Access.sqlCan("a", com.derli.security.Access.DESTEK) + " order by a.full_name").query(Option.class).list());
    }

    private List<Option> types() {
        return jdbc.sql("select id, name from definition where kind = 'HELP_TYPE' and active order by sort, name").query(Option.class).list();
    }

    @GetMapping("/api/help/settings")
    @Transactional(readOnly = true)
    Settings settings() {
        return jdbc.sql("select help_sla_hours, help_public, help_mail from app_settings").query((rs, n) -> new Settings(rs.getInt(1), rs.getBoolean(2), rs.getBoolean(3))).single();
    }

    @PutMapping("/api/help/settings")
    Settings saveSettings(@Valid @RequestBody Settings in) {
        if (currentUser.get().getRole() != AppUser.Role.ADMIN) throw ApiException.forbidden();
        jdbc.sql("update app_settings set help_sla_hours = :h, help_public = :p, help_mail = coalesce(:m, help_mail)").param("h", in.slaHours()).param("p", in.publicForm()).param("m", in.mail(), java.sql.Types.BOOLEAN).update();
        return settings();
    }

    /** f: acik (bizde bekleyen, varsayılan), bekleyen (müşteri bekleniyor), geciken, cozulen, hepsi. kim=ben: bana atananlar. */
    @GetMapping("/api/help/page")
    @Transactional(readOnly = true)
    Paging.Page<Row> page(@RequestParam Map<String, String> p, @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        Paging.Where base = new Paging.Where();
        if (has(p, "q")) base.and(Paging.search("h.search", "c.search"), "q", p.get("q").trim());
        if (has(p, "customerId")) base.and("h.customer_id = :customer", "customer", Long.parseLong(p.get("customerId")));
        if ("ben".equals(p.get("kim"))) base.and("h.assignee_user_id = :me", "me", currentUser.get().getId());
        if (has(p, "type")) base.and("h.type_id = :type", "type", Long.parseLong(p.get("type")));
        Paging.Where full = base.copy();
        switch (p.getOrDefault("f", "acik")) {
            case "acik" -> full.and("h.status = 'OPEN'");
            case "bekleyen" -> full.and("h.status = 'WAITING'");
            case "geciken" -> full.and(LATE);
            case "cozulen" -> full.and("h.status = 'SOLVED'");
            default -> { }
        }
        List<Row> rows = full.bind(jdbc.sql(COLS + FROM + full.sql() + " order by " + Paging.order(SORT, p.get("sort"), "true".equals(p.get("desc")), "h.due_at nulls last, h.id desc") + " limit :limit offset :offset"))
                .param("limit", Paging.size(size)).param("offset", Paging.offset(page, size)).query(Row.class).list();
        long total = full.bind(jdbc.sql("select count(*)" + FROM + full.sql())).query(Long.class).single();
        Map<String, Object> facets = new LinkedHashMap<>();
        if (!Paging.first(page)) return new Paging.Page<>(rows, total, facets);
        facets.put("counts", base.bind(jdbc.sql("select count(*) filter (where h.status = 'OPEN'), count(*) filter (where h.status = 'WAITING'), count(*) filter (where " + LATE + "), count(*) filter (where h.status = 'SOLVED')"
                + FROM + base.sql())).query((rs, n) -> Map.of("acik", rs.getLong(1), "bekleyen", rs.getLong(2), "geciken", rs.getLong(3), "cozulen", rs.getLong(4))).single());
        return new Paging.Page<>(rows, total, facets);
    }

    @GetMapping("/api/help/{id}")
    @Transactional(readOnly = true)
    public Detail get(@PathVariable Long id) {
        Row r = jdbc.sql(COLS + FROM + " where h.id = :id").param("id", id).query(Row.class).optional().orElseThrow(() -> ApiException.notFound("Destek talebi"));
        List<Message> messages = messages(id);
        return jdbc.sql("select contact_name, email, phone, token, first_reply_at, closed_at from help_request where id = :id").param("id", id).query((rs, n) -> new Detail(r, rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getTimestamp(5) == null ? null : rs.getTimestamp(5).toInstant(), rs.getTimestamp(6) == null ? null : rs.getTimestamp(6).toInstant(), messages)).single();
    }

    private List<Message> messages(Long id) {
        return jdbc.sql("select id, from_customer, author, body, created_at, mailed from help_message where request_id = :id order by id").param("id", id).query(Message.class).list();
    }

    @PostMapping("/api/help")
    Detail create(@Valid @RequestBody Input in) {
        if (in.customerId() == null && blank(in.contactName()) == null && blank(in.email()) == null) throw ApiException.rule("Müşteri seçin ya da talep edenin adını yazın");
        String who = in.customerId() != null ? jdbc.sql("select title from customer where id = :c").param("c", in.customerId()).query(String.class).optional().orElseThrow(() -> ApiException.notFound("Müşteri"))
                : blank(in.contactName()) != null ? in.contactName().trim() : in.email().trim();
        Long id = open(in, false);
        if (blank(in.body()) != null) message(id, true, who, in.body().trim());
        activity.flow("HELP", id, "Talep açıldı");
        happenings.publishEvent(new com.derli.common.Happened("destek.acildi", id));
        return get(id);
    }

    /** Müşteri portalından gelen talep: müşteri kartına bağlı açılır, ofise bildirilir; yazışma talebin izleme sayfasından sürer. */
    public void fromPortal(Long customerId, String subject, String body) {
        var c = jdbc.sql("select title, email, phone from customer where id = :c").param("c", customerId).query((rs, n) -> new String[] {rs.getString(1), rs.getString(2), rs.getString(3)}).single();
        Long id = open(new Input(subject, null, customerId, null, null, c[2], null, "NORMAL", null), true);
        message(id, true, c[0], body.trim());
        activity.flowBy(c[0], "HELP", id, "Talep müşteri portalından geldi");
        happenings.publishEvent(new com.derli.common.Happened("destek.acildi", id));
        String no = jdbc.sql("select no from help_request where id = :id").param("id", id).query(String.class).single();
        notifier.sendFromOutside(office(), "Yeni destek talebi: " + no + " " + subject.trim(), "/destek/" + id);
    }

    private Long open(Input in, boolean fromForm) {
        if (in.typeId() != null && jdbc.sql("select count(*) from definition where id = :i and kind = 'HELP_TYPE'").param("i", in.typeId()).query(Long.class).single() == 0) throw ApiException.notFound("Konu türü");
        return jdbc.sql("""
                insert into help_request (no, token, subject, customer_id, contact_name, email, phone, type_id, priority, assignee_user_id, from_form, due_at)
                values (:no, :token, :subject, :c, :contact, :email, :phone, :type, :priority, :assignee, :form, now() + make_interval(hours => (select help_sla_hours from app_settings))) returning id
                """).param("no", numbers.next("DST")).param("token", UUID.randomUUID().toString().replace("-", "")).param("subject", in.subject().trim()).param("c", in.customerId(), Types.BIGINT)
                .param("contact", blank(in.contactName()), Types.VARCHAR).param("email", blank(in.email()), Types.VARCHAR).param("phone", blank(in.phone()), Types.VARCHAR).param("type", in.typeId(), Types.BIGINT)
                .param("priority", in.priority() == null ? "NORMAL" : in.priority()).param("assignee", in.assigneeUserId(), Types.BIGINT).param("form", fromForm).query(Long.class).single();
    }

    @PutMapping("/api/help/{id}")
    Detail update(@PathVariable Long id, @Valid @RequestBody Input in) {
        Detail d = get(id);
        jdbc.sql("update help_request set subject = :subject, customer_id = :c, contact_name = :contact, email = :email, phone = :phone, type_id = :type, priority = :priority, assignee_user_id = :assignee where id = :id")
                .param("subject", in.subject().trim()).param("c", in.customerId(), Types.BIGINT).param("contact", blank(in.contactName()), Types.VARCHAR).param("email", blank(in.email()), Types.VARCHAR)
                .param("phone", blank(in.phone()), Types.VARCHAR).param("type", in.typeId(), Types.BIGINT).param("priority", in.priority() == null ? "NORMAL" : in.priority()).param("assignee", in.assigneeUserId(), Types.BIGINT)
                .param("id", id).update();
        if (in.assigneeUserId() != null && !in.assigneeUserId().equals(d.request().assigneeUserId())) {
            notifier.send(List.of(in.assigneeUserId()), "Size destek talebi atandı: " + d.request().no() + " " + in.subject().trim(), "/destek/" + id);
            activity.log("HELP", id, "Atandı: " + jdbc.sql("select full_name from app_user where id = :u").param("u", in.assigneeUserId()).query(String.class).single());
        }
        return get(id);
    }

    /** Ofisin cevabı: müşteri izleme sayfasında görür. Talep "müşteri bekleniyor" olur ve süre hedefi durur. */
    @PostMapping("/api/help/{id}/messages")
    Detail reply(@PathVariable Long id, @Valid @RequestBody Reply in) {
        Detail d = get(id);
        if (d.request().status().equals("CANCELLED")) throw ApiException.rule("İptal edilmiş talebe cevap yazılmaz");
        message(id, false, currentUser.get().getFullName(), in.body().trim());
        // Cevap müşteriye e-postayla da gider; gönderilemezse cevap yine kayıtlıdır, müşteri izleme sayfasından okur
        if (Boolean.TRUE.equals(settings().mail()) && d.email() != null && mail.trySend(d.email(), d.request().no() + " " + d.request().subject(),
                in.body().trim() + "\n\n" + currentUser.get().getFullName() + trackLink(d.token())))
            jdbc.sql("update help_message set mailed = true where id = (select max(id) from help_message where request_id = :id)").param("id", id).update();
        jdbc.sql("update help_request set first_reply_at = coalesce(first_reply_at, now()), status = case when status = 'OPEN' then 'WAITING' else status end, assignee_user_id = coalesce(assignee_user_id, :me) where id = :id")
                .param("me", currentUser.get().getId()).param("id", id).update();
        if (d.request().status().equals("OPEN")) activity.flow("HELP", id, "Cevaplandı, müşteri bekleniyor");
        return get(id);
    }

    @PostMapping("/api/help/{id}/status")
    Detail status(@PathVariable Long id, @Valid @RequestBody Status in) {
        Detail d = get(id);
        if (d.request().status().equals(in.status())) return d;
        boolean closed = in.status().equals("SOLVED") || in.status().equals("CANCELLED");
        // Yeniden bize dönen talebin süre hedefi baştan başlar
        jdbc.sql("update help_request set status = :s, closed_at = case when :closed then now() else null end,"
                + " due_at = case when :s = 'OPEN' then now() + make_interval(hours => (select help_sla_hours from app_settings)) else due_at end where id = :id")
                .param("s", in.status()).param("closed", closed).param("id", id).update();
        activity.flow("HELP", id, Map.of("OPEN", "Yeniden açıldı", "WAITING", "Müşteri bekleniyor", "SOLVED", "Çözüldü", "CANCELLED", "İptal edildi").get(in.status()));
        return get(id);
    }

    /** E-postanın sonuna eklenen izleme bağlantısı; herkese açık form kapalıysa bağlantı verilmez. Adres isteğin geldiği alan adından kurulur (firma kendi adresini görür). */
    private String trackLink(String token) {
        if (!settings().publicForm()) return "";
        return "\n\nYazışmayı görmek ve cevap yazmak için: " + org.springframework.web.servlet.support.ServletUriComponentsBuilder.fromCurrentContextPath().path("/destek-takip/" + token).build().toUriString();
    }

    private void message(Long id, boolean fromCustomer, String author, String body) {
        jdbc.sql("insert into help_message (request_id, from_customer, author, body) values (:r, :f, :a, :b)").param("r", id).param("f", fromCustomer).param("a", author.length() > 120 ? author.substring(0, 120) : author).param("b", body).update();
    }

    // ---- Herkese açık form ve izleme sayfası (oturum gerekmez; Ayarlar'dan açılmadıkça çalışmaz)

    public record PublicInfo(boolean open, String firm, List<Option> types) {}
    public record PublicInput(@NotBlank @Size(max = 120) String name, @NotBlank @Email @Size(max = 160) String email, @Size(max = 40) String phone, @NotBlank @Size(max = 200) String subject, @NotBlank @Size(max = 8000) String body,
                              Long typeId, String website) {}
    public record PublicCreated(String no, String token) {}
    /** Müşterinin gördüğü: ofis çalışanının adı gösterilmez. */
    public record PublicMessage(boolean fromCustomer, String body, Instant createdAt) {}
    public record PublicView(String no, String subject, String status, Instant createdAt, List<PublicMessage> messages) {}

    @GetMapping("/api/public/help/info")
    @Transactional(readOnly = true)
    PublicInfo info() {
        boolean open = settings().publicForm();
        return new PublicInfo(open, open ? jdbc.sql("select company_name from app_settings").query(String.class).optional().orElse(null) : null, open ? types() : List.of());
    }

    @PostMapping("/api/public/help")
    PublicCreated submit(@Valid @RequestBody PublicInput in) {
        if (!settings().publicForm()) throw ApiException.notFound("Form");
        // Kötüye kullanıma karşı: gizli alanı dolduran (robot) sessizce yok sayılır; saatte en çok 30 form talebi alınır
        if (blank(in.website()) != null) return new PublicCreated("DST", "0");
        if (jdbc.sql("select count(*) from help_request where from_form and created_at > now() - interval '1 hour'").query(Long.class).single() >= 30)
            throw ApiException.rule("Şu anda çok fazla talep var. Lütfen biraz sonra yeniden deneyin ya da bizi arayın");
        // Aynı e-postalı müşteri kartı tekse talep ona bağlanır
        List<Long> known = jdbc.sql("select id from customer where lower(email) = lower(:e) limit 2").param("e", in.email().trim()).query(Long.class).list();
        Long id = open(new Input(in.subject(), null, known.size() == 1 ? known.get(0) : null, in.name(), in.email(), in.phone(), in.typeId(), "NORMAL", null), true);
        message(id, true, in.name().trim(), in.body().trim());
        activity.flowBy(in.name().trim(), "HELP", id, "Talep formdan geldi");
        happenings.publishEvent(new com.derli.common.Happened("destek.acildi", id));
        Object[] x = jdbc.sql("select no, token from help_request where id = :id").param("id", id).query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2)}).single();
        notifier.sendFromOutside(office(), "Yeni destek talebi: " + x[0] + " " + in.subject().trim(), "/destek/" + id);
        if (Boolean.TRUE.equals(settings().mail())) mail.trySend(in.email().trim(), x[0] + " " + in.subject().trim(), "Talebinizi aldık, en kısa sürede dönüş yapacağız. Talep numaranız: " + x[0] + trackLink((String) x[1]));
        return new PublicCreated((String) x[0], (String) x[1]);
    }

    @GetMapping("/api/public/help/{token}")
    @Transactional(readOnly = true)
    PublicView track(@PathVariable String token) {
        Long id = byToken(token);
        List<PublicMessage> messages = messages(id).stream().map(m -> new PublicMessage(m.fromCustomer(), m.body(), m.createdAt())).toList();
        return jdbc.sql("select no, subject, status, created_at from help_request where id = :id").param("id", id).query((rs, n) -> new PublicView(rs.getString(1), rs.getString(2), rs.getString(3), rs.getTimestamp(4).toInstant(), messages)).single();
    }

    /** Müşterinin izleme sayfasından yazdığı cevap: talep yeniden bize döner, sorumlusuna (yoksa ofise) bildirim gider. */
    @PostMapping("/api/public/help/{token}/messages")
    PublicView answer(@PathVariable String token, @Valid @RequestBody Reply in) {
        Long id = byToken(token);
        Object[] x = jdbc.sql("select status, coalesce(contact_name, email, 'Müşteri'), assignee_user_id, no from help_request where id = :id").param("id", id)
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getObject(3), rs.getString(4)}).single();
        if (x[0].equals("CANCELLED")) throw ApiException.rule("Bu talep kapatılmış");
        if (jdbc.sql("select count(*) from help_message where request_id = :id and from_customer and created_at > now() - interval '1 hour'").param("id", id).query(Long.class).single() >= 20)
            throw ApiException.rule("Çok fazla ileti gönderildi. Lütfen biraz sonra yeniden deneyin");
        message(id, true, (String) x[1], in.body().trim());
        jdbc.sql("update help_request set status = 'OPEN', closed_at = null, due_at = now() + make_interval(hours => (select help_sla_hours from app_settings)) where id = :id").param("id", id).update();
        if (!x[0].equals("OPEN")) activity.flowBy((String) x[1], "HELP", id, "Müşteri cevap yazdı, talep yeniden açık");
        notifier.sendFromOutside(x[2] != null ? List.of(((Number) x[2]).longValue()) : office(), "Müşteri cevap yazdı: " + x[3], "/destek/" + id);
        return track(token);
    }

    private Long byToken(String token) {
        if (!settings().publicForm()) throw ApiException.notFound("Talep");
        return jdbc.sql("select id from help_request where token = :t").param("t", token).query(Long.class).optional().orElseThrow(() -> ApiException.notFound("Talep"));
    }

    private List<Long> office() {
        return jdbc.sql("select a.id from app_user a where a.active and " + com.derli.security.Access.sqlCan("a", com.derli.security.Access.DESTEK)).query(Long.class).list();
    }

    private static boolean has(Map<String, String> p, String key) {
        return p.get(key) != null && !p.get(key).isBlank();
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    @Configuration
    static class Records {
        @Bean
        RecordAccess helpRecord(JdbcClient jdbc) {
            return SimpleRecords.of(jdbc, "HELP", "help_request", "no || ' ' || subject", "/destek/");
        }
    }
}
