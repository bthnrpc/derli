package com.derli.purchase;

import com.derli.common.ApiException;
import com.derli.common.TaxNumber;
import com.derli.security.CurrentUser;
import com.derli.settings.Definitions;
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

@RestController
@RequestMapping("/api/suppliers")
@RequiredArgsConstructor
@Transactional
public class SupplierController {
    private final JdbcClient jdbc;
    private final Definitions definitions;
    private final CurrentUser currentUser;
    private final com.derli.finance.MoneyService money;

    /** balance: tedarikçiye borcumuz. overdue: vadesi geçen kısmı; ödemeler en eski faturadan düşülür. */
    public record Supplier(Long id, String title, String taxNo, String taxOffice, String phone, String email, String city, String address, String note, int paymentDays,
                           String accountingCode, boolean active, BigDecimal balance, BigDecimal overdue) {}
    public record Input(@NotBlank @Size(max = 200) String title, @Size(max = 11) String taxNo, @Size(max = 80) String taxOffice, @Size(max = 40) String phone,
                        @Email @Size(max = 120) String email, @Size(max = 60) String city, @Size(max = 500) String address, @Size(max = 1000) String note,
                        @Min(0) @Max(365) int paymentDays, @Size(max = 40) String accountingCode, boolean active) {}
    public record PaymentInput(@NotNull @Positive @Digits(integer = 13, fraction = 2) BigDecimal amount, @NotNull Long methodId, @NotNull @PastOrPresent LocalDate date, @Size(max = 500) String note) {}
    public record Entry(Long id, LocalDate date, String type, String method, BigDecimal debit, BigDecimal credit, BigDecimal balance, String reference, String note) {}

    private static final String SELECT = """
            select s.id, s.title, s.tax_no, s.tax_office, s.phone, s.email, s.city, s.address, s.note, s.payment_days, s.accounting_code, s.active, coalesce(e.balance, 0) as balance,
                   greatest(0, coalesce(e.balance, 0) - coalesce((select sum(p.total) from purchase p where p.supplier_id = s.id and p.status = 'POSTED' and p.due_date >= :today), 0)) as overdue
            from supplier s left join (select supplier_id, sum(credit - debit) as balance from supplier_entry group by supplier_id) e on e.supplier_id = s.id
            """;

    @GetMapping
    List<Supplier> list() {
        return jdbc.sql(SELECT + " order by s.active desc, tr_norm(s.title)").param("today", LocalDate.now()).query(Supplier.class).list();
    }

    @GetMapping("/{id}")
    public Supplier get(@PathVariable Long id) {
        return jdbc.sql(SELECT + " where s.id = :id").param("today", LocalDate.now()).param("id", id).query(Supplier.class).optional().orElseThrow(() -> ApiException.notFound("Tedarikçi"));
    }

    @PostMapping
    Supplier create(@Valid @RequestBody Input in) {
        return get(save("""
                insert into supplier (title, tax_no, tax_office, phone, email, city, address, note, payment_days, accounting_code, active)
                values (:title, :taxNo, :taxOffice, :phone, :email, :city, :address, :note, :days, :code, :active) returning id
                """, in, null));
    }

    @PutMapping("/{id}")
    Supplier update(@PathVariable Long id, @Valid @RequestBody Input in) {
        return get(save("""
                update supplier set title = :title, tax_no = :taxNo, tax_office = :taxOffice, phone = :phone, email = :email, city = :city, address = :address, note = :note,
                  payment_days = :days, accounting_code = :code, active = :active where id = :id returning id
                """, in, id));
    }

    private Long save(String sql, Input in, Long id) {
        String tax = in.taxNo() == null || in.taxNo().isBlank() ? null : in.taxNo().trim();
        if (tax != null && !TaxNumber.isValid(tax)) throw ApiException.rule("Vergi/TC kimlik numarası hatalı");
        var q = jdbc.sql(sql).param("title", in.title().trim()).param("taxNo", tax, Types.VARCHAR).param("taxOffice", in.taxOffice(), Types.VARCHAR).param("phone", in.phone(), Types.VARCHAR)
                .param("email", in.email(), Types.VARCHAR).param("city", in.city(), Types.VARCHAR).param("address", in.address(), Types.VARCHAR).param("note", in.note(), Types.VARCHAR)
                .param("days", in.paymentDays()).param("code", in.accountingCode(), Types.VARCHAR).param("active", in.active());
        if (id != null) q = q.param("id", id);
        return q.query(Long.class).optional().orElseThrow(() -> ApiException.notFound("Tedarikçi"));
    }

    @GetMapping("/{id}/ledger")
    List<Entry> ledger(@PathVariable Long id) {
        get(id);
        return jdbc.sql("""
                select id, entry_date as date, type, method, debit, credit, sum(credit - debit) over (order by id) as balance, reference, note
                from supplier_entry where supplier_id = :id order by id desc
                """).param("id", id).query(Entry.class).list();
    }

    @PostMapping("/{id}/payments")
    Supplier pay(@PathVariable Long id, @Valid @RequestBody PaymentInput in) {
        Supplier s = get(id);
        money.post(money.accountOf(in.methodId()), in.date(), in.amount().negate(), "SUPPLIER", s.title(), null);
        post(id, in.date(), "PAYMENT", definitions.require(Definitions.Kind.PAYMENT_METHOD, in.methodId(), "Ödeme yöntemi").name(), in.amount(), BigDecimal.ZERO, null, in.note());
        return get(id);
    }

    public void post(Long supplier, LocalDate date, String type, String method, BigDecimal debit, BigDecimal credit, String reference, String note) {
        jdbc.sql("""
                insert into supplier_entry (supplier_id, entry_date, type, method, debit, credit, reference, note, created_by) values (:s, :d, :t, :m, :de, :cr, :r, :n, :u)
                """).param("s", supplier).param("d", date).param("t", type).param("m", method, Types.VARCHAR).param("de", debit).param("cr", credit).param("r", reference, Types.VARCHAR)
                .param("n", note, Types.VARCHAR).param("u", currentUser.get().getFullName()).update();
    }
}
