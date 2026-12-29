package com.derli.recruit;

import com.derli.collab.Activity;
import com.derli.collab.RecordAccess;
import com.derli.collab.SimpleRecords;
import com.derli.common.ApiException;
import com.derli.common.DocumentNumbers;
import com.derli.common.Paging;
import com.derli.security.Access;
import com.derli.security.AppUser;
import com.derli.security.CurrentUser;
import com.derli.work.Notifier;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * İşe alım (Odoo'daki işe alımın sade hali): açık pozisyon ve o pozisyona başvuran adaylar. Aşamalar tanım listesidir (RECRUIT_STAGE);
 * aday açıkken aşamalar arasında gezer, sonunda işe alınır ya da elenir. "İşe al" adaydan çalışan kartı açar (ad, telefon, e-posta, görev, bölüm, giriş günü);
 * ücret ve özlük bilgisi çalışan kartında tamamlanır. Pozisyonun herkese açık başvuru formu açılabilir: aday giriş yapmadan başvurur,
 * başvuru için açık rızası kaydedilir (consent_at). Elenen adayın kaydı kendiliğinden silinmez; firma silmek istediğini siler.
 */
@RestController
@RequiredArgsConstructor
@Transactional
public class RecruitController {
    private static final String O_COLS = """
            select o.id, o.no, o.title, o.department_id, d.name as department, o.headcount, o.status, o.description, o.form_open, o.form_key, o.owner_user_id, u.full_name as owner, o.created_at,
                   (select count(*) from candidate c where c.opening_id = o.id and c.status = 'OPEN') as open,
                   (select count(*) from candidate c where c.opening_id = o.id and c.status = 'HIRED') as hired,
                   (select count(*) from candidate c where c.opening_id = o.id) as total
            from job_opening o left join department d on d.id = o.department_id left join app_user u on u.id = o.owner_user_id
            """;
    private static final String C_FROM = " from candidate c join job_opening o on o.id = c.opening_id join definition st on st.id = c.stage_id";
    private static final String C_COLS = "select c.id, c.opening_id, o.title as opening_title, c.name, c.phone, c.email, c.stage_id, st.name as stage, c.status, c.source, c.expected_salary, c.from_form, c.created_at";
    private static final Map<String, String> SORT = Map.of("name", "tr_norm(c.name)", "opening", "tr_norm(o.title)", "stage", "st.sort", "created", "c.created_at", "status", "c.status");

    private final JdbcClient jdbc;
    private final DocumentNumbers numbers;
    private final CurrentUser currentUser;
    private final Activity activity;
    private final Notifier notifier;

    public record Opening(Long id, String no, String title, Long departmentId, String department, int headcount, String status, String description, boolean formOpen, String formKey, Long ownerUserId, String owner,
                          Instant createdAt, long open, long hired, long total) {}
    public record OpeningInput(@NotBlank @Size(max = 200) String title, Long departmentId, @Min(1) @Max(500) Integer headcount, @Size(max = 4000) String description, Boolean formOpen, Long ownerUserId) {}
    public record Candidate(Long id, Long openingId, String openingTitle, String name, String phone, String email, Long stageId, String stage, String status, String source, BigDecimal expectedSalary, boolean fromForm, Instant createdAt) {}
    public record Detail(Candidate candidate, String note, String rejectReason, Long personId, Instant consentAt, Instant closedAt, String openingStatus) {}
    public record CandidateInput(@NotNull Long openingId, @NotBlank @Size(max = 160) String name, @Size(max = 40) String phone, @Email @Size(max = 160) String email, Long stageId, @Size(max = 120) String source,
                                 @PositiveOrZero @Digits(integer = 12, fraction = 2) BigDecimal expectedSalary, @Size(max = 4000) String note) {}
    public record Stage(@NotNull Long stageId) {}
    public record Reject(@Size(max = 300) String reason) {}
    public record Hire(@NotNull LocalDate startedOn, @Size(max = 120) String title) {}
    public record Named(Long id, String name) {}
    public record Options(List<Named> stages, List<Named> openings, List<Named> departments, List<Named> users) {}
    public record Notice(@Size(max = 4000) String text) {}

    @GetMapping("/api/recruit/options")
    @Transactional(readOnly = true)
    Options options() {
        return new Options(stages(), jdbc.sql("select id, title as name from job_opening where status = 'OPEN' order by tr_norm(title)").query(Named.class).list(),
                jdbc.sql("select id, name from department order by tr_norm(name)").query(Named.class).list(),
                jdbc.sql("select a.id, a.full_name as name from app_user a where a.active and " + Access.sqlCan("a", Access.ISEALIM) + " order by a.full_name").query(Named.class).list());
    }

    private List<Named> stages() {
        return jdbc.sql("select id, name from definition where kind = 'RECRUIT_STAGE' and active order by sort, name").query(Named.class).list();
    }

    // ---- Pozisyonlar

    /** f: acik (varsayılan), kapali, hepsi. Pozisyon sayısı azdır; liste sayfasızdır (en çok 500). */
    @GetMapping("/api/recruit/openings")
    @Transactional(readOnly = true)
    List<Opening> openings(@RequestParam(defaultValue = "acik") String f) {
        return jdbc.sql(O_COLS + " where (:f = 'hepsi' or o.status = :s) order by (o.status = 'OPEN') desc, o.id desc limit 500").param("f", f).param("s", f.equals("kapali") ? "CLOSED" : "OPEN").query(Opening.class).list();
    }

    @GetMapping("/api/recruit/openings/{id}")
    @Transactional(readOnly = true)
    public Opening opening(@PathVariable Long id) {
        return jdbc.sql(O_COLS + " where o.id = :id").param("id", id).query(Opening.class).optional().orElseThrow(() -> ApiException.notFound("Pozisyon"));
    }

    @PostMapping("/api/recruit/openings")
    Opening createOpening(@Valid @RequestBody OpeningInput in) {
        Long id = bind(jdbc.sql("insert into job_opening (no, title, department_id, headcount, description, form_open, form_key, owner_user_id) values (:no, :t, :d, :h, :x, :f, :k, :o) returning id"), in)
                .param("no", numbers.next("POZ")).param("k", UUID.randomUUID().toString().replace("-", "")).param("o", in.ownerUserId() != null ? in.ownerUserId() : currentUser.get().getId()).query(Long.class).single();
        activity.flow("OPENING", id, "Pozisyon açıldı");
        return opening(id);
    }

    @PutMapping("/api/recruit/openings/{id}")
    Opening updateOpening(@PathVariable Long id, @Valid @RequestBody OpeningInput in) {
        Opening old = opening(id);
        bind(jdbc.sql("update job_opening set title = :t, department_id = :d, headcount = :h, description = :x, form_open = :f, owner_user_id = :o where id = :id"), in).param("o", in.ownerUserId(), Types.BIGINT).param("id", id).update();
        if (old.formOpen() != Boolean.TRUE.equals(in.formOpen())) activity.log("OPENING", id, Boolean.TRUE.equals(in.formOpen()) ? "Başvuru formu açıldı" : "Başvuru formu kapatıldı");
        else activity.log("OPENING", id, "Bilgiler güncellendi");
        return opening(id);
    }

    private JdbcClient.StatementSpec bind(JdbcClient.StatementSpec spec, OpeningInput in) {
        if (in.departmentId() != null && jdbc.sql("select count(*) from department where id = :d").param("d", in.departmentId()).query(Long.class).single() == 0) throw ApiException.notFound("Bölüm");
        return spec.param("t", in.title().trim()).param("d", in.departmentId(), Types.BIGINT).param("h", in.headcount() == null ? 1 : in.headcount()).param("x", blank(in.description()), Types.VARCHAR).param("f", Boolean.TRUE.equals(in.formOpen()));
    }

    /** Pozisyon kapanınca başvuru formu da kapanır; açık adaylar olduğu gibi kalır (elenmiş sayılmaz). */
    @PostMapping("/api/recruit/openings/{id}/close")
    Opening close(@PathVariable Long id) {
        if (!opening(id).status().equals("OPEN")) throw ApiException.rule("Pozisyon zaten kapalı");
        jdbc.sql("update job_opening set status = 'CLOSED', closed_at = now(), form_open = false where id = :id").param("id", id).update();
        activity.flow("OPENING", id, "Pozisyon kapatıldı");
        return opening(id);
    }

    @PostMapping("/api/recruit/openings/{id}/reopen")
    Opening reopenOpening(@PathVariable Long id) {
        if (opening(id).status().equals("OPEN")) throw ApiException.rule("Pozisyon zaten açık");
        jdbc.sql("update job_opening set status = 'OPEN', closed_at = null where id = :id").param("id", id).update();
        activity.flow("OPENING", id, "Pozisyon yeniden açıldı");
        return opening(id);
    }

    @DeleteMapping("/api/recruit/openings/{id}")
    void deleteOpening(@PathVariable Long id) {
        if (opening(id).total() > 0) throw ApiException.rule("Bu pozisyona aday yazılmış; silmek yerine kapatın");
        jdbc.sql("delete from job_opening where id = :id").param("id", id).update();
    }

    // ---- Adaylar

    /** f: acik (varsayılan), alinan, elenen, hepsi. openingId: pozisyon. stage: aşama. */
    @GetMapping("/api/recruit/candidates/page")
    @Transactional(readOnly = true)
    Paging.Page<Candidate> page(@RequestParam Map<String, String> p, @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        Paging.Where base = new Paging.Where();
        if (has(p, "q")) base.and(Paging.search("c.search", "o.search"), "q", p.get("q").trim());
        if (has(p, "openingId")) base.and("c.opening_id = :opening", "opening", Long.parseLong(p.get("openingId")));
        Paging.Where full = base.copy();
        switch (p.getOrDefault("f", "acik")) {
            case "acik" -> full.and("c.status = 'OPEN'");
            case "alinan" -> full.and("c.status = 'HIRED'");
            case "elenen" -> full.and("c.status = 'REJECTED'");
            default -> { }
        }
        if (has(p, "stage")) full.and("c.stage_id = :stage", "stage", Long.parseLong(p.get("stage")));
        List<Candidate> rows = full.bind(jdbc.sql(C_COLS + C_FROM + full.sql() + " order by " + Paging.order(SORT, p.get("sort"), "true".equals(p.get("desc")), "c.id desc") + " limit :limit offset :offset"))
                .param("limit", Paging.size(size)).param("offset", Paging.offset(page, size)).query(Candidate.class).list();
        long total = full.bind(jdbc.sql("select count(*)" + C_FROM + full.sql())).query(Long.class).single();
        Map<String, Object> facets = new LinkedHashMap<>();
        if (Paging.first(page))
            facets.put("counts", base.bind(jdbc.sql("select count(*) filter (where c.status = 'OPEN'), count(*) filter (where c.status = 'HIRED'), count(*) filter (where c.status = 'REJECTED')" + C_FROM + base.sql()))
                    .query((rs, n) -> Map.of("acik", rs.getLong(1), "alinan", rs.getLong(2), "elenen", rs.getLong(3))).single());
        return new Paging.Page<>(rows, total, facets);
    }

    /** Pano: açık adaylar (en çok 500), aşama sırasıyla; pozisyon verilirse yalnız onun adayları. */
    @GetMapping("/api/recruit/candidates/board")
    @Transactional(readOnly = true)
    List<Candidate> board(@RequestParam(defaultValue = "0") long openingId) {
        return jdbc.sql(C_COLS + C_FROM + " where c.status = 'OPEN' and (:o = 0 or c.opening_id = :o) order by st.sort, c.id desc limit 500").param("o", openingId).query(Candidate.class).list();
    }

    @GetMapping("/api/recruit/candidates/{id}")
    @Transactional(readOnly = true)
    public Detail candidate(@PathVariable Long id) {
        Candidate c = jdbc.sql(C_COLS + C_FROM + " where c.id = :id").param("id", id).query(Candidate.class).optional().orElseThrow(() -> ApiException.notFound("Aday"));
        return jdbc.sql("select c.note, c.reject_reason, c.person_id, c.consent_at, c.closed_at, o.status from candidate c join job_opening o on o.id = c.opening_id where c.id = :id").param("id", id).query((rs, n) ->
                new Detail(c, rs.getString(1), rs.getString(2), (Long) rs.getObject(3), instant(rs.getTimestamp(4)), instant(rs.getTimestamp(5)), rs.getString(6))).single();
    }

    @PostMapping("/api/recruit/candidates")
    Detail create(@Valid @RequestBody CandidateInput in) {
        Long id = insert(in, false);
        activity.flow("CANDIDATE", id, "Aday eklendi");
        return candidate(id);
    }

    private Long insert(CandidateInput in, boolean fromForm) {
        opening(in.openingId());
        Long stage = in.stageId() != null ? stageName(in.stageId()).id() : stages().stream().findFirst().map(Named::id).orElseThrow(() -> ApiException.rule("Önce Ayarlar'dan en az bir işe alım aşaması tanımlayın"));
        return jdbc.sql("""
                insert into candidate (opening_id, name, phone, email, stage_id, source, expected_salary, note, from_form, consent_at)
                values (:o, :n, :p, :e, :s, :src, :sal, :note, :f, case when :f then now() end) returning id
                """).param("o", in.openingId()).param("n", in.name().trim()).param("p", blank(in.phone()), Types.VARCHAR).param("e", blank(in.email()), Types.VARCHAR).param("s", stage).param("src", blank(in.source()), Types.VARCHAR)
                .param("sal", in.expectedSalary(), Types.NUMERIC).param("note", blank(in.note()), Types.VARCHAR).param("f", fromForm).query(Long.class).single();
    }

    @PutMapping("/api/recruit/candidates/{id}")
    Detail update(@PathVariable Long id, @Valid @RequestBody CandidateInput in) {
        Detail d = candidate(id);
        opening(in.openingId());
        jdbc.sql("update candidate set opening_id = :o, name = :n, phone = :p, email = :e, source = :src, expected_salary = :sal, note = :note where id = :id").param("o", in.openingId()).param("n", in.name().trim())
                .param("p", blank(in.phone()), Types.VARCHAR).param("e", blank(in.email()), Types.VARCHAR).param("src", blank(in.source()), Types.VARCHAR).param("sal", in.expectedSalary(), Types.NUMERIC)
                .param("note", blank(in.note()), Types.VARCHAR).param("id", id).update();
        if (in.stageId() != null && !in.stageId().equals(d.candidate().stageId()) && d.candidate().status().equals("OPEN")) stage(id, new Stage(in.stageId()));
        activity.log("CANDIDATE", id, "Bilgiler güncellendi");
        return candidate(id);
    }

    private Named stageName(Long id) {
        return jdbc.sql("select id, name from definition where id = :i and kind = 'RECRUIT_STAGE'").param("i", id).query(Named.class).optional().orElseThrow(() -> ApiException.notFound("Aşama"));
    }

    @PutMapping("/api/recruit/candidates/{id}/stage")
    Detail stage(@PathVariable Long id, @Valid @RequestBody Stage in) {
        Detail d = candidate(id);
        if (!d.candidate().status().equals("OPEN")) throw ApiException.rule("Kapanmış adayın aşaması değişmez; önce yeniden açın");
        Named s = stageName(in.stageId());
        if (s.id().equals(d.candidate().stageId())) return d;
        jdbc.sql("update candidate set stage_id = :s where id = :id").param("s", s.id()).param("id", id).update();
        activity.flow("CANDIDATE", id, d.candidate().stage() + " → " + s.name());
        return candidate(id);
    }

    @PostMapping("/api/recruit/candidates/{id}/reject")
    Detail reject(@PathVariable Long id, @Valid @RequestBody Reject in) {
        if (!candidate(id).candidate().status().equals("OPEN")) throw ApiException.rule("Aday zaten kapanmış");
        jdbc.sql("update candidate set status = 'REJECTED', closed_at = now(), reject_reason = :r where id = :id").param("r", blank(in.reason()), Types.VARCHAR).param("id", id).update();
        activity.flow("CANDIDATE", id, "Elendi" + (blank(in.reason()) == null ? "" : ": " + in.reason().trim()));
        return candidate(id);
    }

    @PostMapping("/api/recruit/candidates/{id}/reopen")
    Detail reopen(@PathVariable Long id) {
        Detail d = candidate(id);
        if (d.candidate().status().equals("OPEN")) throw ApiException.rule("Aday zaten açık");
        if (d.personId() != null) throw ApiException.rule("Bu adaydan çalışan kartı açılmış; işe alım geri alınmaz. Çalışan kartını Çalışanlar ekranından yönetin");
        jdbc.sql("update candidate set status = 'OPEN', closed_at = null, reject_reason = null where id = :id").param("id", id).update();
        activity.flow("CANDIDATE", id, "Yeniden açıldı");
        return candidate(id);
    }

    /** İşe al: adaydan çalışan kartı açılır. Görev verilmezse pozisyonun adı, bölüm pozisyonun bölümüdür; ücret ve özlük çalışan kartında tamamlanır. */
    @PostMapping("/api/recruit/candidates/{id}/hire")
    Detail hire(@PathVariable Long id, @Valid @RequestBody Hire in) {
        Detail d = candidate(id);
        Candidate c = d.candidate();
        if (!c.status().equals("OPEN")) throw ApiException.rule("Aday zaten kapanmış");
        Opening o = opening(c.openingId());
        Long person = jdbc.sql("insert into person (name, annual_leave_days, skills, active, title, phone, email, started_on, department_id) values (:n, 14, '[]'::jsonb, true, :t, :p, :e, :s, :d) returning id")
                .param("n", cut(c.name(), 120)).param("t", cut(blank(in.title()) != null ? in.title().trim() : o.title(), 120)).param("p", c.phone(), Types.VARCHAR).param("e", cut(c.email(), 120), Types.VARCHAR).param("s", in.startedOn())
                .param("d", o.departmentId(), Types.BIGINT).query(Long.class).single();
        jdbc.sql("update candidate set status = 'HIRED', closed_at = now(), person_id = :p where id = :id").param("p", person).param("id", id).update();
        activity.flow("CANDIDATE", id, "İşe alındı; çalışan kartı açıldı");
        activity.log("OPENING", o.id(), "İşe alındı: " + c.name());
        return candidate(id);
    }

    @DeleteMapping("/api/recruit/candidates/{id}")
    void delete(@PathVariable Long id) {
        candidate(id);
        jdbc.sql("delete from attachment where entity = 'CANDIDATE' and entity_id = :id").param("id", id).update();
        jdbc.sql("delete from comment where entity = 'CANDIDATE' and entity_id = :id").param("id", id).update();
        jdbc.sql("delete from activity where entity = 'CANDIDATE' and entity_id = :id").param("id", id).update();
        jdbc.sql("delete from candidate where id = :id").param("id", id).update();
    }

    // ---- Başvuru formundaki bilgilendirme yazısı (yalnız yönetici değiştirir)

    @GetMapping("/api/recruit/notice")
    @Transactional(readOnly = true)
    Notice notice() {
        return new Notice(jdbc.sql("select recruit_notice from app_settings").query(String.class).optional().orElse(null));
    }

    @PutMapping("/api/recruit/notice")
    Notice saveNotice(@Valid @RequestBody Notice in) {
        if (currentUser.get().getRole() != AppUser.Role.ADMIN) throw ApiException.forbidden();
        jdbc.sql("update app_settings set recruit_notice = :t").param("t", blank(in.text()), Types.VARCHAR).update();
        return notice();
    }

    // ---- Herkese açık başvuru formu

    public record PublicInfo(String title, String company, String description, String notice) {}
    public record PublicInput(@NotBlank @Size(max = 160) String name, @NotBlank @Email @Size(max = 160) String email, @Size(max = 40) String phone, @Size(max = 4000) String note, boolean consent, String website) {}
    public record PublicDone(boolean ok) {}

    private Opening byKey(String key) {
        Long id = jdbc.sql("select id from job_opening where form_key = :k and form_open and status = 'OPEN'").param("k", key).query(Long.class).optional().orElseThrow(() -> ApiException.notFound("Başvuru formu"));
        return opening(id);
    }

    @GetMapping("/api/public/recruit/{key}")
    @Transactional(readOnly = true)
    PublicInfo info(@PathVariable String key) {
        Opening o = byKey(key);
        return new PublicInfo(o.title(), jdbc.sql("select company_name from app_settings").query(String.class).optional().orElse(null), o.description(), notice().text());
    }

    @PostMapping("/api/public/recruit/{key}")
    PublicDone apply(@PathVariable String key, @Valid @RequestBody PublicInput in) {
        Opening o = byKey(key);
        // Kötüye kullanıma karşı: gizli alanı dolduran (robot) sessizce yok sayılır; saatte en çok 30 başvuru alınır
        if (blank(in.website()) != null) return new PublicDone(true);
        if (!in.consent()) throw ApiException.rule("Başvurmak için bilgilerinizin başvurunuzun değerlendirilmesi amacıyla saklanmasını kabul etmelisiniz");
        if (jdbc.sql("select count(*) from candidate where from_form and created_at > now() - interval '1 hour'").query(Long.class).single() >= 30)
            throw ApiException.rule("Şu anda çok fazla başvuru var. Lütfen biraz sonra yeniden deneyin");
        if (jdbc.sql("select count(*) from candidate where opening_id = :o and lower(email) = lower(:e) and created_at > now() - interval '30 days'").param("o", o.id()).param("e", in.email().trim()).query(Long.class).single() > 0)
            throw ApiException.rule("Bu pozisyona bu e-posta adresiyle başvurunuz var");
        Long id = insert(new CandidateInput(o.id(), in.name(), in.phone(), in.email(), null, "Başvuru formu", null, in.note()), true);
        activity.flowBy(in.name().trim(), "CANDIDATE", id, "Başvuru formundan geldi");
        notifier.sendFromOutside(o.ownerUserId() != null ? List.of(o.ownerUserId()) : jdbc.sql("select a.id from app_user a where a.active and " + Access.sqlCan("a", Access.ISEALIM)).query(Long.class).list(),
                "Yeni başvuru: " + in.name().trim() + ", " + o.title(), "/ise-alim/aday/" + id);
        return new PublicDone(true);
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    private static Instant instant(java.sql.Timestamp t) {
        return t == null ? null : t.toInstant();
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
        RecordAccess openingRecord(JdbcClient jdbc) {
            return SimpleRecords.of(jdbc, "OPENING", "job_opening", "no || ' ' || title", "/ise-alim/pozisyon/");
        }

        @Bean
        RecordAccess candidateRecord(JdbcClient jdbc) {
            return SimpleRecords.of(jdbc, "CANDIDATE", "candidate", "name", "/ise-alim/aday/");
        }
    }
}
