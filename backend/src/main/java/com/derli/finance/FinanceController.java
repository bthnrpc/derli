package com.derli.finance;

import com.derli.common.ApiException;
import com.derli.customer.Balances;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Kasa, banka ve nakit akışı. */
@RestController
@RequestMapping("/api/finance")
@RequiredArgsConstructor
@Transactional
public class FinanceController {
    private final JdbcClient jdbc;
    private final MoneyService money;
    private final Balances balances;

    public record Account(Long id, String name, String kind, String iban, boolean active, BigDecimal balance, List<Long> methodIds) {}
    public record AccountInput(@NotBlank @Size(max = 120) String name, @NotNull @Pattern(regexp = "CASH|BANK") String kind, @Size(max = 40) String iban, boolean active, @NotNull List<@NotNull Long> methodIds,
                               @Digits(integer = 13, fraction = 2) BigDecimal opening) {}
    public record Entry(Long id, Long accountId, String accountName, LocalDate date, BigDecimal amount, String kind, String title, String createdBy, boolean reversible) {}
    public record EntryInput(@NotNull Long accountId, @NotNull @PastOrPresent LocalDate date, @NotNull @Positive @Digits(integer = 13, fraction = 2) BigDecimal amount, boolean out,
                             @NotBlank @Size(max = 300) String title) {}
    public record TransferInput(@NotNull Long fromId, @NotNull Long toId, @NotNull @PastOrPresent LocalDate date, @NotNull @Positive @Digits(integer = 13, fraction = 2) BigDecimal amount, @Size(max = 200) String note) {}
    /** Haftalık beklenti. İlk dilim vadesi geçmiş olanları da içerir. */
    public record Week(LocalDate from, BigDecimal invoices, BigDecimal cheques, BigDecimal purchases, BigDecimal balance) {}
    public record Flow(BigDecimal now, BigDecimal overdueIn, BigDecimal overdueOut, List<Week> weeks) {}

    @GetMapping("/accounts")
    List<Account> accounts() {
        Map<Long, List<Long>> methods = new HashMap<>();
        jdbc.sql("select account_id, id from definition where kind = 'PAYMENT_METHOD' and account_id is not null").query((rs, i) -> methods.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(rs.getLong(2))).list();
        return jdbc.sql("""
                select a.id, a.name, a.kind, a.iban, a.active, coalesce((select sum(e.amount) from money_entry e where e.account_id = a.id), 0) from money_account a where (:allBranches or a.branch_id in (:branches)) order by a.active desc, a.kind desc, a.id
                """).param("allBranches", com.derli.common.BranchScope.all()).param("branches", com.derli.common.BranchScope.ids()).query((rs, i) -> new Account(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getBoolean(5), rs.getBigDecimal(6), methods.getOrDefault(rs.getLong(1), List.of()))).list();
    }

    @PostMapping("/accounts")
    void create(@Valid @RequestBody AccountInput in) {
        Long id = jdbc.sql("insert into money_account (name, kind, iban, active, branch_id) values (:n, :k, :i, :a, :branch) returning id").param("branch", com.derli.common.BranchScope.active(), Types.BIGINT).param("n", in.name().trim()).param("k", in.kind()).param("i", in.iban(), Types.VARCHAR)
                .param("a", in.active()).query(Long.class).single();
        if (in.opening() != null && in.opening().signum() != 0) money.post(id, LocalDate.now(), in.opening(), "OPENING", "Açılış bakiyesi", null);
        methods(id, in.methodIds());
    }

    @PutMapping("/accounts/{id}")
    void update(@PathVariable Long id, @Valid @RequestBody AccountInput in) {
        Account old = account(id);
        if (!in.active() && old.balance().signum() != 0) throw ApiException.rule("Hesapta para görünüyor, önce başka hesaba aktarın");
        jdbc.sql("update money_account set name = :n, kind = :k, iban = :i, active = :a where id = :id").param("n", in.name().trim()).param("k", in.kind()).param("i", in.iban(), Types.VARCHAR)
                .param("a", in.active()).param("id", id).update();
        methods(id, in.methodIds());
    }

    /** Bir ödeme yöntemi tek hesaba bağlıdır; burada seçilen, önceki hesabından ayrılır. */
    private void methods(Long account, List<Long> ids) {
        jdbc.sql("update definition set account_id = null where account_id = :a").param("a", account).update();
        ids.forEach(m -> jdbc.sql("update definition set account_id = :a where id = :m and kind = 'PAYMENT_METHOD'").param("a", account).param("m", m).update());
    }

    private Account account(Long id) {
        return accounts().stream().filter(a -> a.id().equals(id)).findFirst().orElseThrow(() -> ApiException.notFound("Hesap"));
    }

    private Account open(Long id) {
        Account a = account(id);
        if (!a.active()) throw ApiException.rule("Bu hesap kapalı");
        return a;
    }

    private static final String ENTRIES = """
            select e.id, e.account_id, a.name as account_name, e.entry_date as date, e.amount, e.kind, e.title, e.created_by,
                   e.kind in ('MANUAL','TRANSFER','OPENING') and e.reversal_of is null and not exists (select 1 from money_entry r where r.reversal_of = e.id) as reversible
            from money_entry e join money_account a on a.id = e.account_id
            """;

    @GetMapping("/entries")
    List<Entry> entries(@RequestParam(defaultValue = "0") long accountId, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return jdbc.sql(ENTRIES + " where (:a = 0 or e.account_id = :a) and e.entry_date between :f and :t order by e.entry_date desc, e.id desc limit 5000").param("a", accountId).param("f", from).param("t", to)
                .query(Entry.class).list();
    }

    @PostMapping("/entries")
    void add(@Valid @RequestBody EntryInput in) {
        money.post(open(in.accountId()).id(), in.date(), in.out() ? in.amount().negate() : in.amount(), "MANUAL", in.title().trim(), null);
    }

    @PostMapping("/transfer")
    void transfer(@Valid @RequestBody TransferInput in) {
        if (in.fromId().equals(in.toId())) throw ApiException.rule("İki farklı hesap seçin");
        Account from = open(in.fromId()), to = open(in.toId());
        String note = in.note() == null || in.note().isBlank() ? "" : ", " + in.note().trim();
        money.post(from.id(), in.date(), in.amount().negate(), "TRANSFER", to.name() + " hesabına aktarım" + note, null);
        money.post(to.id(), in.date(), in.amount(), "TRANSFER", from.name() + " hesabından aktarım" + note, null);
    }

    /** Elle girilen hareketi ters kayıtla geri alır. Aktarımda iki taraf ayrı ayrı geri alınır. */
    @PostMapping("/entries/{id}/reverse")
    void reverse(@PathVariable Long id) {
        Entry e = jdbc.sql(ENTRIES + " where e.id = :id").param("id", id).query(Entry.class).optional().orElseThrow(() -> ApiException.notFound("Hareket"));
        if (!e.reversible()) throw ApiException.rule("Bu hareket buradan geri alınamaz");
        money.post(e.accountId(), LocalDate.now(), e.amount().negate(), e.kind(), "Geri alındı: " + e.title(), id);
    }

    @GetMapping("/cashflow")
    Flow cashflow(@RequestParam(defaultValue = "13") @Min(1) @Max(52) int weeks) {
        record Due(LocalDate on, BigDecimal amount) {}
        LocalDate today = LocalDate.now();
        Map<Long, BigDecimal> open = balances.openByInvoice();
        List<Due> in = jdbc.sql("select id, due_date from invoice where status = 'ISSUED'").query((rs, i) -> new Due(rs.getObject(2, LocalDate.class), open.getOrDefault(rs.getLong(1), BigDecimal.ZERO))).list();
        List<Due> cheques = jdbc.sql("select due_on, amount from cheque where status in ('PORTFOLIO','DEPOSITED')").query((rs, i) -> new Due(rs.getObject(1, LocalDate.class), rs.getBigDecimal(2))).list();
        List<Due> out = jdbc.sql("""
                with b as (select supplier_id, sum(credit - debit) as balance from supplier_entry group by supplier_id),
                     p as (select supplier_id, due_date, total, sum(total) over (partition by supplier_id order by doc_date desc, id desc) - total as newer from purchase where status = 'POSTED')
                select p.due_date, greatest(0, least(p.total, b.balance - p.newer)) from p join b on b.supplier_id = p.supplier_id
                """).query((rs, i) -> new Due(rs.getObject(1, LocalDate.class), rs.getBigDecimal(2))).list();
        BigDecimal now = jdbc.sql("select coalesce(sum(amount), 0) from money_entry").query(BigDecimal.class).single(), running = now;
        List<Week> list = new ArrayList<>();
        LocalDate from = today;
        for (int i = 0; i < weeks; i++) {
            LocalDate next = from.with(TemporalAdjusters.next(DayOfWeek.MONDAY)), a = from;
            java.util.function.Function<List<Due>, BigDecimal> sum = l -> l.stream().filter(d -> !d.on().isBefore(a) && d.on().isBefore(next)).map(Due::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal x = sum.apply(in), y = sum.apply(cheques), z = sum.apply(out);
            running = running.add(x).add(y).subtract(z);
            list.add(new Week(from, x, y, z, running));
            from = next;
        }
        java.util.function.Function<List<Due>, BigDecimal> late = l -> l.stream().filter(d -> d.on().isBefore(today)).map(Due::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        // Gecikmiş alacak müşterilerdeki "vadesi geçen" ile aynı hesaptır: yalnızca vadesi geçmiş faturalar değil, faturasız satış ve servis ile
        // devreden borç da dahildir (bakiye eksi vadesi gelmemiş belgeler). Vadesi geçmiş çek ve senet ayrıca eklenir.
        BigDecimal overdue = balances.all().values().stream().map(com.derli.customer.Balances.Balance::overdue).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Flow(now, overdue.add(late.apply(cheques)), late.apply(out), list);
    }
}
