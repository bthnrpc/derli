package com.derli.lead;

import com.derli.collab.Activity;
import com.derli.collab.RecordAccess;
import com.derli.collab.SimpleRecords;
import com.derli.common.ApiException;
import com.derli.common.DocumentNumbers;
import com.derli.common.Paging;
import com.derli.customer.Customer;
import com.derli.customer.CustomerRepository;
import com.derli.security.CurrentUser;
import com.derli.settings.Modules;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * Fırsat takibi (Odoo'daki CRM'in sade hali): henüz satışa dönmemiş iş ihtimali. Aşamalar tanım listesidir (LEAD_STAGE), firma değiştirir;
 * fırsat açıkken aşamalar arasında gezer, sonunda kazanılır ya da nedeniyle (LEAD_LOST_REASON) kaybedilir. Müşteri kartı olmadan açılabilir
 * (firma ve kişi adı yazılır); "Müşteriye çevir" kartı açar. Teklif Satış uygulamasında yazılır ve fırsata bağlanır; fırsat para ve stok tutmaz.
 * Beklenen gelir = tutar; ağırlıklı gelir = tutar x olasılık.
 */
@RestController
@RequestMapping("/api/leads")
@RequiredArgsConstructor
@Transactional
public class LeadController {
    private static final String FROM = " from lead l join definition st on st.id = l.stage_id left join customer c on c.id = l.customer_id left join app_user u on u.id = l.owner_user_id";
    private static final String COLS = """
            select l.id, l.no, l.title, l.customer_id, coalesce(c.title, l.company_name, l.contact_name) as who, l.contact_name, l.phone, l.email, l.stage_id, st.name as stage, l.status,
                   l.expected_amount, l.probability, l.expected_close, l.owner_user_id, u.full_name as owner, l.created_at
            """;
    private static final Map<String, String> SORT = Map.of("no", "l.id", "title", "tr_norm(l.title)", "who", "tr_norm(coalesce(c.title, l.company_name, l.contact_name, ''))", "amount", "l.expected_amount",
            "close", "l.expected_close", "stage", "st.sort", "owner", "u.full_name");

    private final JdbcClient jdbc;
    private final DocumentNumbers numbers;
    private final CurrentUser currentUser;
    private final com.derli.security.Access access;
    private final Activity activity;
    private final CustomerRepository customers;
    private final Modules modules;
    private final org.springframework.context.ApplicationEventPublisher happenings;

    public record Row(Long id, String no, String title, Long customerId, String who, String contactName, String phone, String email, Long stageId, String stage, String status,
                      BigDecimal expectedAmount, int probability, LocalDate expectedClose, Long ownerUserId, String owner, Instant createdAt) {}
    public record Detail(Row lead, String companyName, Long sourceId, String sourceName, Long lostReasonId, String lostReason, String note, Long saleId, String saleNo, String saleStatus, Instant closedAt) {}
    public record Input(@NotBlank @Size(max = 200) String title, Long customerId, @Size(max = 200) String companyName, @Size(max = 120) String contactName, @Size(max = 40) String phone, @Email @Size(max = 160) String email,
                        Long sourceId, Long stageId, @PositiveOrZero @Digits(integer = 12, fraction = 2) BigDecimal expectedAmount, @Min(0) @Max(100) Integer probability, LocalDate expectedClose, Long ownerUserId, @Size(max = 4000) String note) {}
    public record Stage(@NotNull Long stageId) {}
    public record Lost(@NotNull Long reasonId, @Size(max = 500) String note) {}
    public record SaleLink(Long saleId) {}
    public record Option(Long id, String name) {}
    public record Options(List<Option> stages, List<Option> reasons, List<Option> sources, List<Option> users, boolean sales) {}

    @GetMapping("/options")
    @Transactional(readOnly = true)
    Options options() {
        return new Options(defs("LEAD_STAGE"), defs("LEAD_LOST_REASON"), defs("CUSTOMER_SOURCE"),
                jdbc.sql("select a.id, a.full_name as name from app_user a where a.active and " + com.derli.security.Access.sqlCan("a", com.derli.security.Access.FIRSAT) + " order by a.full_name").query(Option.class).list(), modules.has(Modules.SATIS));
    }

    private List<Option> defs(String kind) {
        return jdbc.sql("select id, name from definition where kind = :k and active order by sort, name").param("k", kind).query(Option.class).list();
    }

    /** f: acik (varsayılan), kazanilan, kaybedilen, hepsi. stage: aşama. kim=ben: yalnızca benimkiler. Özet açık fırsatların aşamalara dağılımıdır. */
    @GetMapping("/page")
    @Transactional(readOnly = true)
    Paging.Page<Row> page(@RequestParam Map<String, String> p, @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        Paging.Where base = new Paging.Where();
        if (has(p, "q")) base.and(Paging.search("l.search", "c.search"), "q", p.get("q").trim());
        if (has(p, "customerId")) base.and("l.customer_id = :customer", "customer", Long.parseLong(p.get("customerId")));
        if ("ben".equals(p.get("kim"))) base.and("l.owner_user_id = :me", "me", currentUser.get().getId());
        if (!access.has("firsat.hepsi")) base.and("l.owner_user_id is null or l.owner_user_id = :self", "self", currentUser.get().getId());
        Paging.Where full = base.copy();
        String f = p.getOrDefault("f", "acik");
        if (f.equals("acik")) full.and("l.status = 'OPEN'");
        else if (f.equals("kazanilan")) full.and("l.status = 'WON'");
        else if (f.equals("kaybedilen")) full.and("l.status = 'LOST'");
        if (has(p, "stage")) full.and("l.stage_id = :stage", "stage", Long.parseLong(p.get("stage")));
        List<Row> rows = full.bind(jdbc.sql(COLS + FROM + full.sql() + " order by " + Paging.order(SORT, p.get("sort"), "true".equals(p.get("desc")), "l.id desc") + " limit :limit offset :offset"))
                .param("limit", Paging.size(size)).param("offset", Paging.offset(page, size)).query(Row.class).list();
        long total = full.bind(jdbc.sql("select count(*)" + FROM + full.sql())).query(Long.class).single();
        Map<String, Object> facets = new LinkedHashMap<>();
        if (!Paging.first(page)) return new Paging.Page<>(rows, total, facets);
        Paging.Where open = base.copy().and("l.status = 'OPEN'");
        List<Map<String, Object>> stages = new ArrayList<>();
        open.bind(jdbc.sql("select st.id, st.name, count(*), coalesce(sum(l.expected_amount), 0)" + FROM + open.sql() + " group by st.id, st.name, st.sort order by st.sort, st.name"))
                .query((rs, n) -> stages.add(Map.of("id", rs.getLong(1), "name", rs.getString(2), "count", rs.getLong(3), "amount", rs.getBigDecimal(4)))).list();
        facets.put("stages", stages);
        facets.put("counts", base.bind(jdbc.sql("select count(*) filter (where l.status = 'OPEN'), count(*) filter (where l.status = 'WON'), count(*) filter (where l.status = 'LOST')" + FROM + base.sql()))
                .query((rs, n) -> Map.of("acik", rs.getLong(1), "kazanilan", rs.getLong(2), "kaybedilen", rs.getLong(3))).single());
        // Listenin toplamları süzgecin aynı koşuluyla: beklenen ve olasılıkla ağırlıklı gelir
        facets.put("sums", full.bind(jdbc.sql("select coalesce(sum(l.expected_amount), 0), coalesce(sum(l.expected_amount * l.probability / 100.0), 0)" + FROM + full.sql()))
                .query((rs, n) -> Map.of("expected", rs.getBigDecimal(1), "weighted", rs.getBigDecimal(2).setScale(2, java.math.RoundingMode.HALF_UP))).single());
        return new Paging.Page<>(rows, total, facets);
    }

    /** "Bütün fırsatları görür" izni olmayan yalnızca kendi fırsatını ve sahipsiz olanı açar. */
    private void guard(Long id) {
        if (access.has("firsat.hepsi")) return;
        Long owner = jdbc.sql("select owner_user_id from lead where id = :id").param("id", id).query((rs, n) -> (Long) rs.getObject(1)).optional().orElse(null);
        if (owner != null && !owner.equals(currentUser.get().getId())) throw ApiException.forbidden();
    }

    /** Pano: açık fırsatlar (en çok 500), aşama sırasıyla. */
    @GetMapping("/board")
    @Transactional(readOnly = true)
    List<Row> board(@RequestParam(required = false) String kim) {
        boolean mine = "ben".equals(kim);
        return jdbc.sql(COLS + FROM + " where l.status = 'OPEN' and (:all or l.owner_user_id = :me) and (:wide or l.owner_user_id is null or l.owner_user_id = :me) order by st.sort, l.expected_close nulls last, l.id desc limit 500")
                .param("all", !mine).param("wide", access.has("firsat.hepsi")).param("me", currentUser.get().getId()).query(Row.class).list();
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public Detail get(@PathVariable Long id) {
        guard(id);
        Row r = jdbc.sql(COLS + FROM + " where l.id = :id").param("id", id).query(Row.class).optional().orElseThrow(() -> ApiException.notFound("Fırsat"));
        return jdbc.sql("""
                select l.company_name, l.source_id, sd.name, l.lost_reason_id, lr.name, l.note, l.sale_id, s.no, s.status, l.closed_at
                from lead l left join definition sd on sd.id = l.source_id left join definition lr on lr.id = l.lost_reason_id left join sale_order s on s.id = l.sale_id where l.id = :id
                """).param("id", id).query((rs, n) -> new Detail(r, rs.getString(1), (Long) rs.getObject(2), rs.getString(3), (Long) rs.getObject(4), rs.getString(5), rs.getString(6), (Long) rs.getObject(7), rs.getString(8), rs.getString(9),
                rs.getTimestamp(10) == null ? null : rs.getTimestamp(10).toInstant())).single();
    }

    @PostMapping
    Detail create(@Valid @RequestBody Input in) {
        check(in);
        Long stage = in.stageId() != null ? in.stageId() : jdbc.sql("select id from definition where kind = 'LEAD_STAGE' and active order by sort, name limit 1").query(Long.class).optional()
                .orElseThrow(() -> ApiException.rule("Önce Ayarlar'dan en az bir fırsat aşaması tanımlayın"));
        Long id = bind(jdbc.sql("""
                insert into lead (no, title, customer_id, company_name, contact_name, phone, email, source_id, stage_id, expected_amount, probability, expected_close, owner_user_id, note)
                values (:no, :title, :c, :company, :contact, :phone, :email, :source, :stage, :amount, :prob, :close, :owner, :note) returning id
                """), in).param("no", numbers.next("FRS")).param("stage", stage).param("owner", in.ownerUserId() != null ? in.ownerUserId() : currentUser.get().getId()).query(Long.class).single();
        activity.flow("LEAD", id, "Fırsat açıldı");
        return get(id);
    }

    @PutMapping("/{id}")
    Detail update(@PathVariable Long id, @Valid @RequestBody Input in) {
        guard(id);
        Detail d = get(id);
        check(in);
        bind(jdbc.sql("""
                update lead set title = :title, customer_id = :c, company_name = :company, contact_name = :contact, phone = :phone, email = :email, source_id = :source, expected_amount = :amount,
                       probability = :prob, expected_close = :close, owner_user_id = :owner, note = :note where id = :id
                """), in).param("owner", in.ownerUserId(), Types.BIGINT).param("id", id).update();
        if (in.stageId() != null && !in.stageId().equals(d.lead().stageId())) stage(id, new Stage(in.stageId()));
        activity.log("LEAD", id, "Bilgiler güncellendi");
        return get(id);
    }

    private JdbcClient.StatementSpec bind(JdbcClient.StatementSpec spec, Input in) {
        return spec.param("title", in.title().trim()).param("c", in.customerId(), Types.BIGINT).param("company", blank(in.companyName()), Types.VARCHAR).param("contact", blank(in.contactName()), Types.VARCHAR)
                .param("phone", blank(in.phone()), Types.VARCHAR).param("email", blank(in.email()), Types.VARCHAR).param("source", in.sourceId(), Types.BIGINT).param("amount", in.expectedAmount(), Types.NUMERIC)
                .param("prob", in.probability() == null ? 50 : in.probability()).param("close", in.expectedClose(), Types.DATE).param("note", blank(in.note()), Types.VARCHAR);
    }

    private void check(Input in) {
        if (in.customerId() == null && blank(in.companyName()) == null && blank(in.contactName()) == null) throw ApiException.rule("Müşteri seçin ya da firma ya da kişi adı yazın");
        if (in.customerId() != null && !customers.existsById(in.customerId())) throw ApiException.notFound("Müşteri");
        if (in.stageId() != null) stageName(in.stageId());
    }

    private String stageName(Long stageId) {
        return jdbc.sql("select name from definition where id = :i and kind = 'LEAD_STAGE'").param("i", stageId).query(String.class).optional().orElseThrow(() -> ApiException.notFound("Aşama"));
    }

    @PutMapping("/{id}/stage")
    Detail stage(@PathVariable Long id, @Valid @RequestBody Stage in) {
        guard(id);
        Detail d = get(id);
        if (!d.lead().status().equals("OPEN")) throw ApiException.rule("Kapanmış fırsatın aşaması değişmez; önce yeniden açın");
        String name = stageName(in.stageId());
        if (in.stageId().equals(d.lead().stageId())) return d;
        jdbc.sql("update lead set stage_id = :s where id = :id").param("s", in.stageId()).param("id", id).update();
        activity.flow("LEAD", id, d.lead().stage() + " → " + name);
        return get(id);
    }

    @PostMapping("/{id}/won")
    Detail won(@PathVariable Long id) {
        guard(id);
        if (!get(id).lead().status().equals("OPEN")) throw ApiException.rule("Fırsat zaten kapanmış");
        jdbc.sql("update lead set status = 'WON', probability = 100, closed_at = now(), lost_reason_id = null where id = :id").param("id", id).update();
        activity.flow("LEAD", id, "Kazanıldı");
        happenings.publishEvent(new com.derli.common.Happened("firsat.kazanildi", id));
        return get(id);
    }

    @PostMapping("/{id}/lost")
    Detail lost(@PathVariable Long id, @Valid @RequestBody Lost in) {
        guard(id);
        if (!get(id).lead().status().equals("OPEN")) throw ApiException.rule("Fırsat zaten kapanmış");
        String reason = jdbc.sql("select name from definition where id = :i and kind = 'LEAD_LOST_REASON'").param("i", in.reasonId()).query(String.class).optional().orElseThrow(() -> ApiException.notFound("Neden"));
        jdbc.sql("update lead set status = 'LOST', probability = 0, closed_at = now(), lost_reason_id = :r where id = :id").param("r", in.reasonId()).param("id", id).update();
        activity.flow("LEAD", id, "Kaybedildi: " + reason + (blank(in.note()) == null ? "" : " (" + in.note().trim() + ")"));
        return get(id);
    }

    @PostMapping("/{id}/reopen")
    Detail reopen(@PathVariable Long id) {
        guard(id);
        if (get(id).lead().status().equals("OPEN")) throw ApiException.rule("Fırsat zaten açık");
        jdbc.sql("update lead set status = 'OPEN', probability = 50, closed_at = null, lost_reason_id = null where id = :id").param("id", id).update();
        activity.flow("LEAD", id, "Yeniden açıldı");
        return get(id);
    }

    /** Müşteri kartı olmayan fırsattan kart açar: firma adı (yoksa kişi adı) unvan olur, telefon, e-posta ve edinme şekli taşınır. */
    @PostMapping("/{id}/customer")
    Detail toCustomer(@PathVariable Long id) {
        guard(id);
        Detail d = get(id);
        if (d.lead().customerId() != null) throw ApiException.rule("Fırsat zaten bir müşteriye bağlı");
        Customer c = new Customer();
        c.setTitle(d.companyName() != null ? d.companyName() : d.lead().contactName());
        c.setPhone(d.lead().phone());
        c.setEmail(d.lead().email());
        // Davranışı olan edinme şekli (referans, personel) ek bilgi ister; o zaman kartta sonradan seçilir
        if (d.sourceId() != null && jdbc.sql("select behavior from definition where id = :i").param("i", d.sourceId()).query(String.class).optional().orElse(null) == null) c.setSourceId(d.sourceId());
        Long customerId = customers.save(c).getId();
        jdbc.sql("update lead set customer_id = :c where id = :id").param("c", customerId).param("id", id).update();
        activity.log("LEAD", id, "Müşteri kartı açıldı: " + c.getTitle());
        activity.log("CUSTOMER", customerId, "Fırsattan açıldı: " + d.lead().no());
        return get(id);
    }

    /** Satış uygulamasında yazılan teklif fırsata bağlanır (boş gönderilirse bağ kalkar). Teklifin tutarı fırsatın beklenen tutarı olur. */
    @PutMapping("/{id}/sale")
    Detail link(@PathVariable Long id, @RequestBody SaleLink in) {
        guard(id);
        Detail d = get(id);
        if (in.saleId() == null) {
            jdbc.sql("update lead set sale_id = null where id = :id").param("id", id).update();
            return get(id);
        }
        if (!modules.has(Modules.SATIS)) throw ApiException.rule("Teklif bağlamak için Satış uygulaması açık olmalı");
        var sale = jdbc.sql("select no, customer_id, net from sale_order where id = :s").param("s", in.saleId()).query((rs, n) -> new Object[] {rs.getString(1), rs.getLong(2), rs.getBigDecimal(3)}).optional()
                .orElseThrow(() -> ApiException.notFound("Teklif"));
        if (d.lead().customerId() == null || !d.lead().customerId().equals(sale[1])) throw ApiException.rule("Teklif bu fırsatın müşterisine ait değil");
        jdbc.sql("update lead set sale_id = :s, expected_amount = :a where id = :id").param("s", in.saleId()).param("a", sale[2]).param("id", id).update();
        activity.flow("LEAD", id, "Teklif bağlandı: " + sale[0]);
        return get(id);
    }

    @DeleteMapping("/{id}")
    void delete(@PathVariable Long id) {
        guard(id);
        get(id);
        jdbc.sql("delete from lead where id = :id").param("id", id).update();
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
        RecordAccess leadRecord(JdbcClient jdbc) {
            return SimpleRecords.of(jdbc, "LEAD", "lead", "no || ' ' || title", "/firsatlar/");
        }
    }
}
