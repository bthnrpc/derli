package com.derli.request;

import com.derli.collab.Activity;
import com.derli.collab.RecordAccess;
import com.derli.common.ApiException;
import com.derli.common.DocumentNumbers;
import com.derli.security.AppUser;
import com.derli.security.CurrentUser;
import com.derli.settings.Modules;
import com.derli.work.Notifier;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * Talep ve onay (kullanıcı kararı, 21 Aralık 2026): çalışan bir şey ister, onay zinciri sırayla karara bağlar, onaylanınca işlem yapılır.
 * Ortak kısım (talebi açmak, onaylayanı bulmak, sırayla onaya sunmak, bildirim, ret, geçmiş) tek kez burada yazılıdır; tür tanım listesidir
 * (REQUEST_TYPE) ve onay zinciri türe göre Ayarlar'dan belirlenir (approval_rule). Türün davranışı onaylanınca ne olacağını söyler:
 * PURCHASE satınalma talebidir (alınan şeyin nereye gideceği ve bütçesi talepte yazılır, onaylanınca alış bu talepten açılır), OTHER yalnızca onaydır.
 * Her çalışan kendi talebini açar ve görür; onaylayan kendisine geleni, ofis ve yönetici hepsini görür.
 */
@RestController
@RequestMapping("/api/requests")
@RequiredArgsConstructor
@Transactional
public class RequestController {
    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    private final com.derli.security.Access access;
    private final Activity activity;
    private final Notifier notifier;
    private final DocumentNumbers numbers;
    private final Modules modules;
    private final org.springframework.context.ApplicationEventPublisher events;
    private final com.derli.finance.MoneyService money;

    /**
     * Talep karara bağlandı (outcome: APPROVED, REJECTED, CANCELLED). Talebi başka bir modül açtıysa sonucu bu olayla öğrenir ve kendi kaydını
     * günceller; talep yapısı o modülü bilmez. sourceKind ve sourceId talebi açan modülün verdiği kayıttır (izinde LEAVE ve izin numarası).
     * Dinleyen yalnızca kendi sourceKind'ına bakar.
     */
    public record Decided(Long requestId, String behavior, String outcome, String sourceKind, Long sourceId) {}

    public record Input(@NotNull Long typeId, @NotBlank @Size(max = 200) String title, @Size(max = 2000) String description, @PositiveOrZero @Digits(integer = 13, fraction = 2) BigDecimal amount,
                        LocalDate neededOn, @Pattern(regexp = "STOCK|CONSUME|ASSET|JOB") String useKind, Long departmentId, Long projectId, Long ticketId, Long budgetId,
                        Long expenseTypeId, @PastOrPresent LocalDate spentOn) {}
    public record Row(Long id, String no, Long typeId, String typeName, String behavior, Long userId, String requester, String title, BigDecimal amount, LocalDate neededOn, String status,
                      String useKind, Long budgetId, String budgetName, Instant createdAt, String waitingFor, boolean mine, boolean canDecide) {}
    public record Step(int stepNo, String who, Long approverUserId, String approver, String status, Instant decidedAt, String decidedBy, String note) {}
    /** budgetRemaining: bütçede bu talep dışında kalan tutar (bu talep onaylıysa onun ayırdığı düşülmeden). */
    public record Detail(Row request, String description, Long departmentId, String departmentName, Long projectId, String projectName, Long ticketId, String ticketNo,
                         Long purchaseId, String purchaseNo, BigDecimal budgetRemaining, List<Step> steps, boolean canCancel, boolean canPurchase,
                         String expenseTypeName, LocalDate spentOn, LocalDate paidOn, String paidMethod, boolean canPay) {}
    public record Pay(@NotNull Long methodId, @NotNull @PastOrPresent LocalDate date) {}
    public record Decision(@Size(max = 500) String note) {}
    public record Option(Long id, String name) {}
    public record TypeOption(Long id, String name, String behavior) {}
    public record BudgetOption(Long id, String name, BigDecimal remaining) {}
    /** purchase: satınalma modülü açık (bütçe ve "nereye gidecek" sorulur). projects: proje modülü açıksa seçilebilir projeler. */
    public record Options(List<TypeOption> types, List<Option> departments, List<BudgetOption> budgets, List<Option> projects, Long myDepartmentId, boolean purchase, List<Option> expenseTypes) {}
    public record Summary(long mine, long toDecide, long toPurchase) {}
    public record Rule(@Min(1) @Max(20) int stepNo, @NotNull @Pattern(regexp = "MANAGER|DEPT_HEAD|BUDGET_OWNER|USER") String who, Long userId,
                       @NotNull @PositiveOrZero @Digits(integer = 13, fraction = 2) BigDecimal minAmount) {}

    private static final String SELECT = """
            select r.id, r.no, r.type_id, d.name as type_name, d.behavior, r.user_id, u.full_name as requester, r.title, r.amount, r.needed_on, r.status, r.use_kind, r.budget_id, b.name as budget_name, r.created_at,
                   (select coalesce(au.full_name, 'Yönetici') from request_step s left join app_user au on au.id = s.approver_user_id where s.request_id = r.id and s.status = 'PENDING') as waiting_for,
                   r.user_id = :me as mine,
                   exists (select 1 from request_step s where s.request_id = r.id and s.status = 'PENDING' and (s.approver_user_id = :me or :admin)) as can_decide
            from request r join definition d on d.id = r.type_id join app_user u on u.id = r.user_id left join budget b on b.id = r.budget_id
            """;
    /** Kullanıcının görebildiği talepler: kendisinin açtığı, onay zincirinde yer aldığı, ya da ofis ve yöneticiyse hepsi. */
    private static final String VISIBLE = " (:office or r.user_id = :me or exists (select 1 from request_step s where s.request_id = r.id and s.approver_user_id = :me)) ";

    private boolean admin() {
        return currentUser.get().getRole() == AppUser.Role.ADMIN;
    }

    private boolean office() {
        return access.has("talep.hepsi");
    }

    private JdbcClient.StatementSpec scoped(String sql) {
        return jdbc.sql(sql).param("me", currentUser.get().getId()).param("admin", admin()).param("office", office());
    }

    /** scope: mine (benim taleplerim), decide (onayımı bekleyenler), purchase (onaylanmış, alınmayı bekleyen satınalma talepleri), all (görebildiklerimin hepsi). */
    @GetMapping
    List<Row> list(@RequestParam(defaultValue = "mine") String scope) {
        String where = switch (scope) {
            case "decide" -> " where exists (select 1 from request_step s where s.request_id = r.id and s.status = 'PENDING' and (s.approver_user_id = :me or :admin))";
            case "purchase" -> " where :office and r.status = 'APPROVED' and d.behavior = 'PURCHASE'";
            case "all" -> " where" + VISIBLE;
            default -> " where r.user_id = :me";
        };
        return scoped(SELECT + where + " order by (r.status = 'PENDING') desc, r.id desc limit 500").query(Row.class).list();
    }

    @GetMapping("/summary")
    Summary summary() {
        return scoped("""
                select (select count(*) from request where user_id = :me and status = 'PENDING') as mine,
                       (select count(*) from request_step s where s.status = 'PENDING' and (s.approver_user_id = :me or :admin)) as to_decide,
                       (select count(*) from request r join definition d on d.id = r.type_id where :office and r.status = 'APPROVED' and d.behavior = 'PURCHASE') as to_purchase
                """).query(Summary.class).single();
    }

    @GetMapping("/options")
    Options options() {
        boolean purchase = modules.has(Modules.SATINALMA);
        return new Options(
                // İzin talebi buradan açılmaz: tarihleri ve türüyle Mesaim ekranından istenir, talep kendiliğinden doğar
                jdbc.sql("select id, name, behavior from definition where kind = 'REQUEST_TYPE' and active and coalesce(behavior, '') <> 'LEAVE' order by sort, name").query(TypeOption.class).list(),
                jdbc.sql("select id, name from department order by name").query(Option.class).list(),
                !purchase ? List.of() : jdbc.sql("""
                        select b.id, b.name, b.amount - coalesce((select sum(l.net) from purchase_line l join purchase p on p.id = l.purchase_id where l.budget_id = b.id and p.status = 'POSTED'), 0)
                                             - coalesce((select sum(amount) from request where budget_id = b.id and status = 'APPROVED'), 0) as remaining
                        from budget b where b.active and current_date <= b.to_day order by b.name
                        """).query(BudgetOption.class).list(),
                !modules.has(Modules.PROJE) ? List.of() : jdbc.sql("select id, name from project order by name limit 500").query(Option.class).list(),
                jdbc.sql("select department_id from person where user_id = :u").param("u", currentUser.get().getId()).query(Long.class).optional().orElse(null), purchase,
                jdbc.sql("select id, name from definition where kind = 'EXPENSE_TYPE' and active order by sort, name").query(Option.class).list());
    }

    @GetMapping("/{id}")
    Detail get(@PathVariable Long id) {
        Row r = scoped(SELECT + " where r.id = :id and" + VISIBLE).param("id", id).query(Row.class).optional().orElseThrow(() -> ApiException.notFound("Talep"));
        Object[] x = jdbc.sql("""
                select r.description, r.department_id, d.name, r.project_id, pr.name, r.ticket_id, t.no, r.purchase_id, p.no
                from request r left join department d on d.id = r.department_id left join project pr on pr.id = r.project_id left join ticket t on t.id = r.ticket_id left join purchase p on p.id = r.purchase_id where r.id = :id
                """).param("id", id).query((rs, i) -> new Object[] {rs.getString(1), rs.getObject(2), rs.getString(3), rs.getObject(4), rs.getString(5), rs.getObject(6), rs.getString(7), rs.getObject(8), rs.getString(9)}).single();
        BigDecimal remaining = r.budgetId() == null ? null : jdbc.sql("""
                select b.amount - coalesce((select sum(l.net) from purchase_line l join purchase p on p.id = l.purchase_id where l.budget_id = b.id and p.status = 'POSTED'), 0)
                       - coalesce((select sum(amount) from request where budget_id = b.id and status = 'APPROVED' and id <> :r), 0) from budget b where b.id = :b
                """).param("b", r.budgetId()).param("r", id).query(BigDecimal.class).single();
        List<Step> steps = jdbc.sql("""
                select s.step_no, s.who, s.approver_user_id, coalesce(u.full_name, 'Yönetici') as approver, s.status, s.decided_at, s.decided_by, s.note
                from request_step s left join app_user u on u.id = s.approver_user_id where s.request_id = :id order by s.step_no
                """).param("id", id).query((rs, i) -> new Step(rs.getInt(1), rs.getString(2), (Long) rs.getObject(3), rs.getString(4), rs.getString(5),
                rs.getTimestamp(6) == null ? null : rs.getTimestamp(6).toInstant(), rs.getString(7), rs.getString(8))).list();
        boolean open = r.status().equals("PENDING") || r.status().equals("APPROVED");
        Object[] e = jdbc.sql("select d.name, r.spent_on, r.paid_on, r.paid_method from request r left join definition d on d.id = r.expense_type_id where r.id = :id").param("id", id)
                .query((rs, i) -> new Object[] {rs.getString(1), rs.getObject(2, LocalDate.class), rs.getObject(3, LocalDate.class), rs.getString(4)}).single();
        return new Detail(r, (String) x[0], num(x[1]), (String) x[2], num(x[3]), (String) x[4], num(x[5]), (String) x[6], num(x[7]), (String) x[8], remaining, steps,
                open && (r.mine() || admin()), office() && r.status().equals("APPROVED") && "PURCHASE".equals(r.behavior()) && modules.has(Modules.SATINALMA),
                (String) e[0], (LocalDate) e[1], (LocalDate) e[2], (String) e[3], office() && r.status().equals("APPROVED") && "EXPENSE".equals(r.behavior()));
    }

    /**
     * Onaylanmış masraf çalışana ödenir: para seçilen yöntemin kasasından ya da bankasından çıkar, talep kapanır. Ödenen masraf kazanç raporunda
     * gider olur ve yazıldığı bütçeden düşer.
     */
    @PostMapping("/{id}/pay")
    Detail pay(@PathVariable Long id, @Valid @RequestBody Pay in) {
        Detail d = get(id);
        if (!d.canPay()) throw ApiException.rule("Yalnızca onaylanmış masraf ödenir");
        String method = jdbc.sql("select name from definition where id = :i and kind = 'PAYMENT_METHOD'").param("i", in.methodId()).query(String.class).optional().orElseThrow(() -> ApiException.notFound("Ödeme yöntemi"));
        money.post(money.accountOf(in.methodId()), in.date(), d.request().amount().negate(), "EXPENSE", d.request().requester() + " (masraf " + d.request().no() + ")", null);
        jdbc.sql("update request set status = 'DONE', paid_on = :d, paid_method = :m where id = :r").param("d", in.date()).param("m", method).param("r", id).update();
        activity.flow("REQUEST", id, "Ödendi: " + d.request().amount().toPlainString() + " ₺, " + method);
        notifier.send(List.of(d.request().userId()), "Masrafınız ödendi: " + d.request().no() + " " + d.request().title(), "/talepler/" + id);
        return get(id);
    }

    private static Long num(Object o) {
        return o == null ? null : ((Number) o).longValue();
    }

    @PostMapping
    Detail create(@Valid @RequestBody Input in) {
        AppUser me = currentUser.get();
        String behavior = jdbc.sql("select behavior from definition where id = :i and kind = 'REQUEST_TYPE' and active").param("i", in.typeId()).query(String.class).optional().orElseThrow(() -> ApiException.notFound("Talep türü"));
        boolean purchase = "PURCHASE".equals(behavior), expense = "EXPENSE".equals(behavior);
        if (expense) {
            if (in.amount() == null || in.amount().signum() <= 0) throw ApiException.rule("Masrafın tutarı yazılmalı");
            if (in.expenseTypeId() == null || jdbc.sql("select count(*) from definition where id = :i and kind = 'EXPENSE_TYPE'").param("i", in.expenseTypeId()).query(Long.class).single() == 0)
                throw ApiException.rule("Masrafın türü seçilmeli");
        }
        // Nereye gideceği, bütçe ve iş yalnızca satınalma talebinde ve satınalma modülü açıkken sorulur; sorulmayan bilgi saklanmaz
        // Masraf da bir harcamadır: bütçeye yazılabilir
        boolean detailed = purchase && modules.has(Modules.SATINALMA);
        boolean budgeted = detailed || (expense && modules.has(Modules.SATINALMA));
        String use = detailed ? in.useKind() : null;
        Long project = detailed && "JOB".equals(use) ? in.projectId() : null, ticket = detailed && "JOB".equals(use) ? in.ticketId() : null, budget = budgeted ? in.budgetId() : null;
        if ("LEAVE".equals(behavior)) throw ApiException.rule("İzin, Mesaim ekranındaki izin isteğinden istenir");
        if (purchase && in.amount() == null) throw ApiException.rule("Satınalma talebinde tahmini tutar yazılmalı");
        if ("JOB".equals(use) && (project == null) == (ticket == null)) throw ApiException.rule("İş için istenen şeyde bir proje ya da bir servis kaydı seçilmeli");
        if (project != null && (!modules.has(Modules.PROJE) || count("project", project) == 0)) throw ApiException.notFound("Proje");
        if (ticket != null && (!modules.has(Modules.SERVIS) || count("ticket", ticket) == 0)) throw ApiException.notFound("Servis kaydı");
        if (in.departmentId() != null && count("department", in.departmentId()) == 0) throw ApiException.notFound("Birim");
        if (budget != null && jdbc.sql("select count(*) from budget where id = :i and active").param("i", budget).query(Long.class).single() == 0) throw ApiException.rule("Seçilen bütçe yok ya da kapatılmış");
        Long person = jdbc.sql("select id from person where user_id = :u").param("u", me.getId()).query(Long.class).optional().orElse(null);
        String no = numbers.next("TLP");
        Long id = jdbc.sql("""
                insert into request (no, type_id, user_id, person_id, title, description, amount, needed_on, use_kind, department_id, project_id, ticket_id, budget_id, expense_type_id, spent_on)
                values (:no, :t, :u, :p, :title, :d, :a, :n, :use, :dep, :prj, :tk, :b, :et, :so) returning id
                """).param("et", expense ? in.expenseTypeId() : null, Types.BIGINT).param("so", expense ? (in.spentOn() != null ? in.spentOn() : LocalDate.now()) : null, Types.DATE).param("no", no).param("t", in.typeId()).param("u", me.getId()).param("p", person, Types.BIGINT).param("title", in.title().trim())
                .param("d", in.description() == null || in.description().isBlank() ? null : in.description().trim(), Types.VARCHAR).param("a", in.amount(), Types.NUMERIC).param("n", in.neededOn(), Types.DATE)
                .param("use", use, Types.VARCHAR).param("dep", in.departmentId(), Types.BIGINT).param("prj", project, Types.BIGINT).param("tk", ticket, Types.BIGINT).param("b", budget, Types.BIGINT).query(Long.class).single();
        activity.flow("REQUEST", id, "Talep açıldı");
        chain(id, in.typeId(), me.getId(), person, in.amount() == null ? BigDecimal.ZERO : in.amount(), in.departmentId(), budget);
        advance(id, no, in.title().trim(), me.getId());
        return get(id);
    }

    /**
     * Başka bir modülün işini onaya sokar (izin; aynı kalıpla masraf, avans, fazla mesai). Yeni modül için yapılacaklar:
     *  1. Türün davranışı tanımlanır (definition.behavior; izinde LEAVE) ve hazır talep türü ile onay kuralı eklenir.
     *  2. Modül kendi kaydını yazar ve burayı çağırır: sourceKind kendi adı, sourceId kendi kaydı. amount ve budgetId varsa tutar sınırlı adımlar
     *     ve bütçe sahibi adımı da devreye girer.
     *  3. Modül {@link Decided} olayını dinler ve kendi sourceKind'ı geldiğinde kaydını günceller.
     *  4. Kaydı talep dışından karara bağlar ya da silerse {@link #closeLinked} ile talebi de kapatır.
     * Tür tanımlı ya da aktif değilse boş döner ve çağıran onaysız (eski) yoluyla devam eder.
     */
    public java.util.Optional<Long> openFor(String behavior, Long userId, Long personId, String title, String description, String sourceKind, Long sourceId, BigDecimal amount, Long budgetId) {
        var type = jdbc.sql("select id from definition where kind = 'REQUEST_TYPE' and behavior = :b and active order by sort limit 1").param("b", behavior).query(Long.class).optional();
        if (type.isEmpty()) return java.util.Optional.empty();
        String no = numbers.next("TLP");
        Long department = personId == null ? null : jdbc.sql("select department_id from person where id = :p").param("p", personId).query(Long.class).optional().orElse(null);
        Long id = jdbc.sql("insert into request (no, type_id, user_id, person_id, title, description, department_id, amount, budget_id, source_kind, source_id) values (:no, :t, :u, :p, :title, :d, :dep, :a, :b, :sk, :si) returning id")
                .param("no", no).param("t", type.get()).param("u", userId).param("p", personId, Types.BIGINT).param("title", title).param("d", description, Types.VARCHAR).param("dep", department, Types.BIGINT)
                .param("a", amount, Types.NUMERIC).param("b", budgetId, Types.BIGINT).param("sk", sourceKind).param("si", sourceId).query(Long.class).single();
        activity.flow("REQUEST", id, "Talep açıldı");
        chain(id, type.get(), userId, personId, amount == null ? BigDecimal.ZERO : amount, department, budgetId);
        advance(id, no, title, userId);
        return java.util.Optional.of(id);
    }

    /** Kaynak kayıt talep dışından karara bağlandı ya da silindi: talep de kapanır. Olay yayınlanmaz, çünkü kararı veren zaten o modüldür. */
    public void closeLinked(String sourceKind, Long sourceId, String outcome) {
        jdbc.sql("select id from request where source_kind = :k and source_id = :i and status = 'PENDING'").param("k", sourceKind).param("i", sourceId).query(Long.class).optional().ifPresent(id -> {
            String by = currentUser.get().getFullName();
            if (outcome.equals("CANCELLED")) jdbc.sql("delete from request_step where request_id = :r and status in ('WAITING','PENDING')").param("r", id).update();
            else {
                jdbc.sql("update request_step set status = :s, decided_at = now(), decided_by = :by where request_id = :r and status = 'PENDING'").param("s", outcome).param("by", by).param("r", id).update();
                jdbc.sql("delete from request_step where request_id = :r and status = 'WAITING'").param("r", id).update();
            }
            jdbc.sql("update request set status = :s, decided_at = now() where id = :r").param("s", outcome).param("r", id).update();
            activity.flow("REQUEST", id, outcome.equals("APPROVED") ? by + " onayladı" : outcome.equals("REJECTED") ? by + " reddetti" : "İptal edildi");
        });
    }

    private void publish(Long id, String outcome) {
        var x = jdbc.sql("select d.behavior, r.source_kind, r.source_id from request r join definition d on d.id = r.type_id where r.id = :r").param("r", id).query((rs, i) -> new Object[] {rs.getString(1), rs.getString(2), rs.getObject(3)}).single();
        events.publishEvent(new Decided(id, (String) x[0], outcome, (String) x[1], num(x[2])));
    }

    /**
     * Onay zincirini kurar: türün kurallarından tutarı tutan adımlar alınır, her adımın onaylayanı bulunur. Bütçe sahibi adımı bütçesiz talepte atlanır.
     * Onaylayanı bulunamayan ya da talep edenin kendisi olan adım yöneticiye düşer; aynı kişi art arda iki kez onaylamaz.
     */
    private void chain(Long id, Long typeId, Long requester, Long person, BigDecimal amount, Long departmentId, Long budgetId) {
        record R(int stepNo, String who, Long userId) {}
        List<R> rules = jdbc.sql("select step_no, who, user_id from approval_rule where type_id = :t and min_amount <= :a order by step_no").param("t", typeId).param("a", amount)
                .query((rs, i) -> new R(rs.getInt(1), rs.getString(2), (Long) rs.getObject(3))).list();
        int n = 0;
        Long previous = requester;
        boolean any = false;
        for (R r : rules) {
            if (r.who().equals("BUDGET_OWNER") && budgetId == null) continue;
            Long approver = switch (r.who()) {
                case "MANAGER" -> person == null ? null : managerOf(person);
                case "DEPT_HEAD" -> departmentId == null ? null : userOf("select manager_id from department where id = :i", departmentId);
                case "BUDGET_OWNER" -> userOf("select owner_id from budget where id = :i", budgetId);
                default -> r.userId();
            };
            if (approver != null && approver.equals(requester)) approver = null;
            // Aynı kişi (ya da art arda iki kez "yönetici") üst üste onaylamaz
            if (any && java.util.Objects.equals(approver, previous)) continue;
            jdbc.sql("insert into request_step (request_id, step_no, who, approver_user_id) values (:r, :n, :w, :u)").param("r", id).param("n", ++n).param("w", r.who()).param("u", approver, Types.BIGINT).update();
            previous = approver;
            any = true;
        }
        // Onaysız talep olmaz: kural tanımlı değilse ya da hiçbiri devreye girmediyse amir (yoksa yönetici) onaylar
        if (!any) {
            Long manager = person == null ? null : managerOf(person);
            jdbc.sql("insert into request_step (request_id, step_no, who, approver_user_id) values (:r, 1, 'MANAGER', :u)").param("r", id).param("u", requester.equals(manager) ? null : manager, Types.BIGINT).update();
        }
    }

    /** Çalışanın amiri: biriminin yöneticisi; birimin yöneticisi kendisiyse üst birimin yöneticisi. Kullanıcısı olmayan amir sayılmaz. */
    private Long managerOf(Long person) {
        return jdbc.sql("""
                with recursive up as (
                  select d.id, d.parent_id, d.manager_id, 1 as depth from department d join person p on p.department_id = d.id where p.id = :p
                  union all select d.id, d.parent_id, d.manager_id, up.depth + 1 from department d join up on up.parent_id = d.id where up.depth < 20)
                select m.user_id from up join person m on m.id = up.manager_id where up.manager_id <> :p and m.user_id is not null and m.active order by up.depth limit 1
                """).param("p", person).query(Long.class).optional().orElse(null);
    }

    private Long userOf(String personSql, Long id) {
        return jdbc.sql("select p.user_id from person p where p.id = (" + personSql + ") and p.active").param("i", id).query(Long.class).optional().orElse(null);
    }

    /** Sıradaki adımı onaya sunar; adım kalmadıysa talep onaylanmıştır. */
    private void advance(Long id, String no, String title, Long requester) {
        var next = jdbc.sql("select id, approver_user_id from request_step where request_id = :r and status = 'WAITING' order by step_no limit 1").param("r", id)
                .query((rs, i) -> new Object[] {rs.getLong(1), rs.getObject(2)}).optional();
        if (next.isEmpty()) {
            jdbc.sql("update request set status = 'APPROVED', decided_at = now() where id = :r").param("r", id).update();
            activity.flow("REQUEST", id, "Onaylandı");
            notifier.send(List.of(requester), "Talebiniz onaylandı: " + no + " " + title, "/talepler/" + id);
            publish(id, "APPROVED");
            // Satınalma talebi onaylanınca alışı yapacak olan ofise haber gider
            if (jdbc.sql("select d.behavior from request r join definition d on d.id = r.type_id where r.id = :r").param("r", id).query(String.class).single().equals("PURCHASE"))
                notifier.send(jdbc.sql("select a.id from app_user a where a.active and " + com.derli.security.Access.sqlHas("a", "talep.hepsi")).query(Long.class).list(), "Onaylanan talep alınmayı bekliyor: " + no + " " + title, "/talepler/" + id);
            return;
        }
        jdbc.sql("update request_step set status = 'PENDING' where id = :s").param("s", next.get()[0]).update();
        Long approver = num(next.get()[1]);
        List<Long> to = approver != null ? List.of(approver) : jdbc.sql("select id from app_user where role = 'ADMIN' and active").query(Long.class).list();
        notifier.send(to, "Onayınızı bekleyen talep: " + no + " " + title, "/talepler/" + id);
    }

    @PostMapping("/{id}/approve")
    Detail approve(@PathVariable Long id, @Valid @RequestBody Decision in) {
        Row r = decide(id, "APPROVED", in.note());
        activity.flow("REQUEST", id, currentUser.get().getFullName() + " onayladı" + note(in.note()));
        advance(id, r.no(), r.title(), r.userId());
        return get(id);
    }

    @PostMapping("/{id}/reject")
    Detail reject(@PathVariable Long id, @Valid @RequestBody Decision in) {
        if (in.note() == null || in.note().isBlank()) throw ApiException.rule("Reddederken nedenini yazın");
        Row r = decide(id, "REJECTED", in.note());
        jdbc.sql("update request set status = 'REJECTED', decided_at = now() where id = :r").param("r", id).update();
        activity.flow("REQUEST", id, currentUser.get().getFullName() + " reddetti" + note(in.note()));
        notifier.send(List.of(r.userId()), "Talebiniz reddedildi: " + r.no() + " " + r.title(), "/talepler/" + id);
        publish(id, "REJECTED");
        return get(id);
    }

    private Row decide(Long id, String status, String note) {
        Row r = get(id).request();
        if (!r.status().equals("PENDING")) throw ApiException.rule("Talep onay beklemiyor");
        if (!r.canDecide()) throw ApiException.forbidden();
        jdbc.sql("update request_step set status = :s, decided_at = now(), decided_by = :by, note = :n where request_id = :r and status = 'PENDING'").param("s", status).param("by", currentUser.get().getFullName())
                .param("n", note == null || note.isBlank() ? null : note.trim(), Types.VARCHAR).param("r", id).update();
        return r;
    }

    private static String note(String s) {
        return s == null || s.isBlank() ? "" : ": " + s.trim();
    }

    /** Talebi açan (ya da yönetici) vazgeçer; alınmış talep iptal edilemez, önce alış iptal edilir. */
    @PostMapping("/{id}/cancel")
    Detail cancel(@PathVariable Long id) {
        if (!get(id).canCancel()) throw ApiException.rule("Bu talep iptal edilemez");
        jdbc.sql("update request set status = 'CANCELLED', decided_at = now() where id = :r").param("r", id).update();
        jdbc.sql("delete from request_step where request_id = :r and status in ('WAITING','PENDING')").param("r", id).update();
        activity.flow("REQUEST", id, "İptal edildi");
        publish(id, "CANCELLED");
        return get(id);
    }

    /** Türün onay zinciri; Ayarlar > Talep ve onay. */
    @GetMapping("/rules/{typeId}")
    List<Rule> rules(@PathVariable Long typeId) {
        return jdbc.sql("select step_no, who, user_id, min_amount from approval_rule where type_id = :t order by step_no").param("t", typeId)
                .query((rs, i) -> new Rule(rs.getInt(1), rs.getString(2), (Long) rs.getObject(3), rs.getBigDecimal(4))).list();
    }

    /** Zincir baştan yazılır. Açık taleplerin zinciri değişmez, yeni kural sonraki taleplerde geçerlidir. */
    @PutMapping("/rules/{typeId}")
    List<Rule> setRules(@PathVariable Long typeId, @Valid @RequestBody @Size(max = 20) List<@Valid Rule> in) {
        if (!admin()) throw ApiException.forbidden();
        if (jdbc.sql("select count(*) from definition where id = :i and kind = 'REQUEST_TYPE'").param("i", typeId).query(Long.class).single() == 0) throw ApiException.notFound("Talep türü");
        jdbc.sql("delete from approval_rule where type_id = :t").param("t", typeId).update();
        int n = 0;
        for (Rule r : in) {
            if (r.who().equals("USER") && (r.userId() == null || count("app_user", r.userId()) == 0)) throw ApiException.rule("Onaylayacak kullanıcı seçilmeli");
            jdbc.sql("insert into approval_rule (type_id, step_no, who, user_id, min_amount) values (:t, :n, :w, :u, :m)").param("t", typeId).param("n", ++n).param("w", r.who())
                    .param("u", r.who().equals("USER") ? r.userId() : null, Types.BIGINT).param("m", r.minAmount()).update();
        }
        return rules(typeId);
    }

    private long count(String table, Long id) {
        return jdbc.sql("select count(*) from " + table + " where id = :i").param("i", id).query(Long.class).single();
    }

    /** Not, dosya ve geçmiş: talebi görebilen herkes. */
    @org.springframework.context.annotation.Configuration
    static class Records {
        @Bean
        RecordAccess requestRecord(@org.springframework.context.annotation.Lazy RequestController requests, JdbcClient jdbc) {
            return new RecordAccess() {
                @Override
                public String entity() {
                    return "REQUEST";
                }

                @Override
                public void read(Long id) {
                    requests.get(id);
                }

                @Override
                public boolean comments() {
                    return true;
                }

                @Override
                public String title(Long id) {
                    return jdbc.sql("select no || ' ' || title from request where id = :i").param("i", id).query(String.class).optional().orElse("Talep");
                }

                @Override
                public String link(Long id) {
                    return "/talepler/" + id;
                }

                @Override
                public boolean visibleTo(Long id, Long userId) {
                    return jdbc.sql("""
                            select count(*) from request r where r.id = :i and (r.user_id = :u or exists (select 1 from request_step s where s.request_id = r.id and s.approver_user_id = :u)
                              or exists (select 1 from app_user a where a.id = :u and """ + com.derli.security.Access.sqlHas("a", "talep.hepsi") + "))").param("i", id).param("u", userId).query(Long.class).single() > 0;
                }
            };
        }
    }
}
