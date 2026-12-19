package com.derli.customer;

import com.derli.common.ApiException;
import com.derli.common.TaxNumber;
import com.derli.settings.Definitions;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/customers")
@RequiredArgsConstructor
@Transactional
public class CustomerController {
    private final CustomerRepository customers;
    private final LedgerRepository entries;
    private final LedgerService ledger;
    private final com.derli.finance.MoneyService money;
    private final Balances balances;
    private final JdbcClient jdbc;
    private final com.derli.collab.Activity activity;
    private final Definitions definitions;

    public record CustomerInput(
            @NotBlank @Size(max = 200) String title, @Size(max = 11) String taxNo,
            @Size(max = 80) String taxOffice, @Size(max = 40) String phone, @Email @Size(max = 120) String email,
            @Size(max = 60) String city, @Size(max = 500) String address, @Size(max = 1000) String note,
            @Size(max = 3) String withholdingCode, @Min(0) @Max(365) int paymentDays,
            @PositiveOrZero @Digits(integer = 13, fraction = 2) BigDecimal creditLimit, Long groupId, @Size(max = 60) String district,
            @Size(max = 40) String accountingCode, boolean active) {}

    public record CustomerDto(Long id, String title, String taxNo, String taxOffice, String phone, String email,
                              String city, String address, String note, String withholdingCode, int paymentDays,
                              BigDecimal creditLimit, Long groupId, String district, String accountingCode, boolean active, BigDecimal balance, BigDecimal overdue) {
        static CustomerDto of(Customer c, Balances.Balance b) {
            return new CustomerDto(c.getId(), c.getTitle(), c.getTaxNo(), c.getTaxOffice(), c.getPhone(), c.getEmail(),
                    c.getCity(), c.getAddress(), c.getNote(), c.getWithholdingCode(), c.getPaymentDays(), c.getCreditLimit(),
                    c.getGroupId(), c.getDistrict(), c.getAccountingCode(), c.isActive(), b.balance(), b.overdue());
        }
    }

    public record LedgerDto(Long id, LocalDate date, LedgerEntry.Type type, String method, BigDecimal debit, BigDecimal credit,
                            BigDecimal balance, String reference, String note) {}

    public record PaymentInput(@NotNull @Positive @Digits(integer = 13, fraction = 2) BigDecimal amount,
                               @NotNull Long methodId, @NotNull @PastOrPresent LocalDate date,
                               @Size(max = 500) String note, @jakarta.validation.constraints.Pattern(regexp = "INVOICE|SALE|TICKET") String linkKind, Long linkId) {}

    @GetMapping
    List<CustomerDto> list(@RequestParam(defaultValue = "") String q) {
        var all = balances.all();
        return customers.search(q.trim()).stream()
                .map(c -> CustomerDto.of(c, all.getOrDefault(c.getId(), Balances.ZERO))).toList();
    }

    @GetMapping("/{id}")
    CustomerDto get(@PathVariable Long id) {
        return CustomerDto.of(find(id), balances.of(id));
    }

    @PostMapping
    CustomerDto create(@Valid @RequestBody CustomerInput in) {
        return save(new Customer(), in);
    }

    @PutMapping("/{id}")
    CustomerDto update(@PathVariable Long id, @Valid @RequestBody CustomerInput in) {
        return save(find(id), in);
    }

    /** Cari ekstre; bakiye hareket hareket yürütülür, en yeni üstte döner. */
    @GetMapping("/{id}/ledger")
    List<LedgerDto> ledger(@PathVariable Long id) {
        find(id);
        List<LedgerDto> out = new ArrayList<>();
        BigDecimal running = BigDecimal.ZERO;
        for (LedgerEntry e : entries.findByCustomerIdOrderById(id)) {
            running = running.add(e.getDebit()).subtract(e.getCredit());
            out.add(new LedgerDto(e.getId(), e.getEntryDate(), e.getType(), e.getMethod(), e.getDebit(), e.getCredit(), running,
                    e.getReference(), e.getNote()));
        }
        return out.reversed();
    }

    /** source: SALE, SERVICE, CONTRACT veya FREE (garanti/sözleşme kapsamında ücretsiz verilen parça). */
    public record GivenDto(LocalDate date, String source, String document, Long invoiceId, Long ticketId, String name, BigDecimal qty, String unit,
                           BigDecimal amount) {}

    /** Müşteriye verilen her kalem: kesilmiş fatura satırları ve ücretsiz takılan parçalar. Tutarlar KDV hariçtir. */
    @GetMapping("/{id}/given")
    List<GivenDto> given(@PathVariable Long id) {
        find(id);
        return jdbc.sql("""
                select i.issue_date as date, i.source, i.no as document, i.id as invoice_id, cast(null as bigint) as ticket_id, l.description as name, l.qty, l.unit, l.net as amount
                from invoice_line l join invoice i on i.id = l.invoice_id where i.customer_id = :id and i.status = 'ISSUED'
                union all
                select cast(t.completed_at as date), 'FREE', t.no, null, t.id, p.name, tp.qty, p.unit, 0
                from ticket_part tp join ticket t on t.id = tp.ticket_id join product p on p.id = tp.product_id
                where t.customer_id = :id and t.status = 'COMPLETED' and t.parts_covered
                order by 1 desc limit 3000
                """).param("id", id).query(GivenDto.class).list();
    }

    @PostMapping("/{id}/payments")
    CustomerDto pay(@PathVariable Long id, @Valid @RequestBody PaymentInput in) {
        Customer c = find(id);
        String method = definitions.require(Definitions.Kind.PAYMENT_METHOD, in.methodId(), "Ödeme yöntemi").name();
        if (in.linkKind() == null || in.linkId() == null) ledger.payment(c, method, in.date(), in.amount(), in.note());
        else {
            // Belge bu müşterinin olmalı; numarası hareketlerde görünsün diye referansa yazılır
            String sql = switch (in.linkKind()) {
                case "INVOICE" -> "select coalesce(no, 'Taslak') from invoice where id = :i and customer_id = :c";
                case "SALE" -> "select no from sale_order where id = :i and customer_id = :c";
                default -> "select no from ticket where id = :i and customer_id = :c";
            };
            String no = jdbc.sql(sql).param("i", in.linkId()).param("c", id).query(String.class).optional().orElseThrow(() -> ApiException.rule("Seçilen belge bu müşteriye ait değil"));
            ledger.payment(c, method, in.date(), in.amount(), no, in.note(), in.linkKind(), in.linkId());
        }
        money.post(money.accountOf(in.methodId()), in.date(), in.amount(), "CUSTOMER", c.getTitle(), null);
        String paid = "Tahsilat: " + in.amount().toPlainString() + " ₺, " + method;
        activity.log("CUSTOMER", id, paid);
        if (in.linkKind() != null && in.linkId() != null && !in.linkKind().equals("TICKET")) activity.log(in.linkKind(), in.linkId(), paid);
        return CustomerDto.of(c, balances.of(id));
    }

    private Customer find(Long id) {
        return customers.findById(id).orElseThrow(() -> ApiException.notFound("Müşteri"));
    }

    private CustomerDto save(Customer c, CustomerInput in) {
        String taxNo = blankToNull(in.taxNo());
        if (taxNo != null && !TaxNumber.isValid(taxNo)) throw ApiException.rule("Vergi/TC kimlik numarası hatalı");
        c.setTitle(in.title().trim());
        c.setTaxNo(taxNo);
        c.setTaxOffice(in.taxOffice());
        c.setPhone(in.phone());
        c.setEmail(in.email());
        c.setCity(in.city());
        c.setAddress(in.address());
        c.setNote(in.note());
        c.setWithholdingCode(blankToNull(in.withholdingCode()));
        c.setPaymentDays(in.paymentDays());
        c.setCreditLimit(in.creditLimit());
        if (in.groupId() != null) definitions.require(Definitions.Kind.CUSTOMER_GROUP, in.groupId(), "Müşteri grubu");
        c.setGroupId(in.groupId());
        c.setDistrict(blankToNull(in.district()));
        c.setAccountingCode(blankToNull(in.accountingCode()));
        c.setActive(in.active());
        customers.saveAndFlush(c);
        return CustomerDto.of(c, balances.of(c.getId()));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
