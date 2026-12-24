package com.derli.purchase;

import com.derli.common.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * Bütçe: harcamanın ne için yapıldığını söyleyen etiket ve ona ayrılan tutar. Birime bağlı olabilir ("Pazarlama 2027") ya da olmayabilir ("2027 Fuarı").
 * Harcanan: bu bütçeye yazılmış alış satırlarının KDV hariç toplamı (iptal edilen alış sayılmaz).
 * Bekleyen: onaylanmış ama henüz alınmamış taleplerin tahmini tutarı. Kalan = ayrılan - harcanan - bekleyen.
 * Aşım engellenmez, gösterilir: kararı onaylayan verir.
 */
@RestController
@RequestMapping("/api/budgets")
@RequiredArgsConstructor
@Transactional
public class BudgetController {
    private final JdbcClient jdbc;
    private final com.derli.collab.Activity activity;

    public record Input(@NotBlank @Size(max = 120) String name, @NotNull LocalDate fromDay, @NotNull LocalDate toDay, @NotNull @PositiveOrZero @Digits(integer = 13, fraction = 2) BigDecimal amount,
                        Long departmentId, Long projectId, Long ownerId, @Size(max = 500) String note, boolean active) {}
    public record Budget(Long id, String name, LocalDate fromDay, LocalDate toDay, BigDecimal amount, Long departmentId, String departmentName, Long projectId, String projectName,
                         Long ownerId, String ownerName, String note, boolean active, BigDecimal spent, BigDecimal reserved, BigDecimal asked, BigDecimal remaining) {}
    /** Bütçeden düşen alış satırı. */
    public record Spend(Long purchaseId, String purchaseNo, LocalDate date, String supplier, String description, String useKind, BigDecimal net) {}
    /** Bütçeye yazılmış talep: onay bekleyen (PENDING) ya da onaylanmış, alınmayı bekleyen (APPROVED). */
    public record Asked(Long id, String no, String title, String requester, String status, BigDecimal amount) {}
    public record Detail(Budget budget, List<Spend> spends, List<Asked> requests) {}

    static final String SELECT = """
            select b.id, b.name, b.from_day, b.to_day, b.amount, b.department_id, d.name as department_name, b.project_id, pr.name as project_name, b.owner_id, o.name as owner_name, b.note, b.active,
                   coalesce(s.spent, 0) as spent, coalesce(r.reserved, 0) as reserved, coalesce(r.asked, 0) as asked, b.amount - coalesce(s.spent, 0) - coalesce(r.reserved, 0) as remaining
            from budget b left join department d on d.id = b.department_id left join project pr on pr.id = b.project_id left join person o on o.id = b.owner_id
            left join (select x.budget_id, sum(x.amount) as spent from (
                         select l.budget_id, l.net as amount from purchase_line l join purchase p on p.id = l.purchase_id where p.status = 'POSTED' and l.budget_id is not null
                         union all
                         select q.budget_id, q.amount from request q join definition qd on qd.id = q.type_id where q.status = 'DONE' and qd.behavior = 'EXPENSE' and q.budget_id is not null) x
                       group by x.budget_id) s on s.budget_id = b.id
            left join (select budget_id, sum(amount) filter (where status = 'APPROVED') as reserved, sum(amount) filter (where status = 'PENDING') as asked
                       from request where budget_id is not null and status in ('APPROVED','PENDING') group by budget_id) r on r.budget_id = b.id
            """;

    @GetMapping
    List<Budget> list() {
        return jdbc.sql(SELECT + " order by b.active desc, b.to_day desc, b.name limit 500").query(Budget.class).list();
    }

    @GetMapping("/{id}")
    Detail get(@PathVariable Long id) {
        Budget b = jdbc.sql(SELECT + " where b.id = :id").param("id", id).query(Budget.class).optional().orElseThrow(() -> ApiException.notFound("Bütçe"));
        return new Detail(b,
                jdbc.sql("""
                        select p.id as purchase_id, p.no as purchase_no, p.doc_date as date, s.title as supplier, l.description, l.use_kind, l.net
                        from purchase_line l join purchase p on p.id = l.purchase_id join supplier s on s.id = p.supplier_id
                        where l.budget_id = :id and p.status = 'POSTED' order by p.doc_date desc, l.id desc limit 1000
                        """).param("id", id).query(Spend.class).list(),
                jdbc.sql("""
                        select r.id, r.no, r.title, u.full_name as requester, r.status, coalesce(r.amount, 0) as amount from request r join app_user u on u.id = r.user_id
                        where r.budget_id = :id and r.status in ('PENDING','APPROVED') order by r.id desc
                        """).param("id", id).query(Asked.class).list());
    }

    @PostMapping
    Detail create(@Valid @RequestBody Input in) {
        check(in);
        Long id = bind(jdbc.sql("insert into budget (name, from_day, to_day, amount, department_id, project_id, owner_id, note, active) values (:n, :f, :t, :a, :d, :p, :o, :note, :active) returning id"), in).query(Long.class).single();
        activity.log("BUDGET", id, "Bütçe açıldı: " + in.amount().toPlainString() + " ₺");
        return get(id);
    }

    @PutMapping("/{id}")
    Detail update(@PathVariable Long id, @Valid @RequestBody Input in) {
        check(in);
        BigDecimal before = get(id).budget().amount();
        bind(jdbc.sql("update budget set name = :n, from_day = :f, to_day = :t, amount = :a, department_id = :d, project_id = :p, owner_id = :o, note = :note, active = :active where id = :id").param("id", id), in).update();
        if (before.compareTo(in.amount()) != 0) activity.log("BUDGET", id, "Ayrılan tutar değişti: " + before.toPlainString() + " ₺ → " + in.amount().toPlainString() + " ₺");
        return get(id);
    }

    /** Hiç kullanılmamış bütçe silinir; harcaması ya da talebi olan yalnızca kapatılır. */
    @DeleteMapping("/{id}")
    void delete(@PathVariable Long id) {
        get(id);
        if (jdbc.sql("select (select count(*) from purchase_line where budget_id = :i) + (select count(*) from request where budget_id = :i)").param("i", id).query(Long.class).single() > 0)
            throw ApiException.rule("Bu bütçeye yazılmış alış ya da talep var. Silmek yerine kapatın");
        jdbc.sql("delete from budget where id = :i").param("i", id).update();
    }

    private void check(Input in) {
        if (in.toDay().isBefore(in.fromDay())) throw ApiException.rule("Bitiş tarihi başlangıçtan önce olamaz");
        if (in.departmentId() != null && count("department", in.departmentId()) == 0) throw ApiException.notFound("Birim");
        if (in.projectId() != null && count("project", in.projectId()) == 0) throw ApiException.notFound("Proje");
        if (in.ownerId() != null && count("person", in.ownerId()) == 0) throw ApiException.notFound("Çalışan");
    }

    private long count(String table, Long id) {
        return jdbc.sql("select count(*) from " + table + " where id = :i").param("i", id).query(Long.class).single();
    }

    private JdbcClient.StatementSpec bind(JdbcClient.StatementSpec q, Input in) {
        return q.param("n", in.name().trim()).param("f", in.fromDay()).param("t", in.toDay()).param("a", in.amount()).param("d", in.departmentId(), Types.BIGINT).param("p", in.projectId(), Types.BIGINT)
                .param("o", in.ownerId(), Types.BIGINT).param("note", in.note() == null || in.note().isBlank() ? null : in.note().trim(), Types.VARCHAR).param("active", in.active());
    }
}
