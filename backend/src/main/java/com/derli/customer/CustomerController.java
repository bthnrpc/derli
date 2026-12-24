package com.derli.customer;

import com.derli.common.ApiException;
import com.derli.common.TaxNumber;
import com.derli.settings.Definitions;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
    private final com.derli.security.Access access;
    private final JdbcClient jdbc;
    private final com.derli.collab.Activity activity;
    private final Definitions definitions;
    private final Statements statements;

    public record CustomerInput(
            @NotBlank @Size(max = 200) String title, @Size(max = 11) String taxNo,
            @Size(max = 80) String taxOffice, @Size(max = 40) String phone, @Email @Size(max = 120) String email,
            @Size(max = 60) String city, @Size(max = 500) String address, @Size(max = 1000) String note,
            @Size(max = 3) String withholdingCode, @Min(0) @Max(365) int paymentDays,
            @PositiveOrZero @Digits(integer = 13, fraction = 2) BigDecimal creditLimit, Long groupId, @Size(max = 60) String district,
            @Size(max = 40) String accountingCode, boolean active,
            Long firmGroupId, @Size(max = 120) String firmGroupName, Long sourceId, Long referrerId, @Size(max = 120) String referrerName, Long wonById,
            @Size(max = 120) String alias) {}

    public record CustomerDto(Long id, String title, String taxNo, String taxOffice, String phone, String email,
                              String city, String address, String note, String withholdingCode, int paymentDays,
                              BigDecimal creditLimit, Long groupId, String district, String accountingCode, boolean active, BigDecimal balance, BigDecimal overdue,
                              Long firmGroupId, String firmGroupName, Long sourceId, Long referrerId, String referrerName, Long wonById, String wonByName, String alias, LocalDate lastMove) {
        static CustomerDto of(Customer c, Balances.Balance b, Names n) {
            return new CustomerDto(c.getId(), c.getTitle(), c.getTaxNo(), c.getTaxOffice(), c.getPhone(), c.getEmail(),
                    c.getCity(), c.getAddress(), c.getNote(), c.getWithholdingCode(), c.getPaymentDays(), c.getCreditLimit(),
                    c.getGroupId(), c.getDistrict(), c.getAccountingCode(), c.isActive(), b.balance(), b.overdue(),
                    c.getFirmGroupId(), n.groups().get(c.getFirmGroupId()), c.getSourceId(), c.getReferrerId(),
                    c.getReferrerId() != null ? n.referrers().get(c.getReferrerId()) : c.getReferrerName(), c.getWonById(), n.people().get(c.getWonById()), c.getAlias(), null);
        }
    }

    /** Listede her satır için ayrı sorgu atmamak için adlar bir kez okunur. */
    record Names(Map<Long, String> groups, Map<Long, String> referrers, Map<Long, String> people) {}

    private Names names() {
        return new Names(pairs("select id, name from firm_group"), pairs("select id, title from customer where id in (select referrer_id from customer where referrer_id is not null)"),
                pairs("select id, name from person where id in (select won_by_id from customer where won_by_id is not null)"));
    }

    private Map<Long, String> pairs(String sql) {
        Map<Long, String> out = new HashMap<>();
        jdbc.sql(sql).query((rs, i) -> out.put(rs.getLong(1), rs.getString(2))).list();
        return out;
    }

    /** cancelled: iptal edilmiş tahsilat (ters kaydı var). */
    public record LedgerDto(Long id, LocalDate date, LedgerEntry.Type type, String method, BigDecimal debit, BigDecimal credit,
                            BigDecimal balance, String reference, String note, String senderAccount, boolean cancelled) {}

    public record PaymentInput(@NotNull @Positive @Digits(integer = 13, fraction = 2) BigDecimal amount,
                               @NotNull Long methodId, @NotNull @PastOrPresent LocalDate date,
                               @Size(max = 500) String note, @jakarta.validation.constraints.Pattern(regexp = "INVOICE|SALE|TICKET") String linkKind, Long linkId,
                               @Size(max = 160) String senderAccount) {}
    public record PaymentDto(Long id, Long customerId, String customerTitle, LocalDate date, BigDecimal amount, String method, String reference, String linkKind, Long linkId,
                             String note, String senderAccount, boolean cancelled, String createdBy) {}
    public record PaymentEdit(@Size(max = 500) String note, @Size(max = 160) String senderAccount) {}
    public record RefundInput(@NotNull @Positive @Digits(integer = 13, fraction = 2) BigDecimal amount, @NotNull Long methodId, @NotNull @PastOrPresent LocalDate date, @Size(max = 500) String note) {}

    /** "Hesap hareketlerini görür" izni olmayana bakiye ve gecikmiş borç gönderilmez (sıfır gider). */
    private Balances.Balance seen(Balances.Balance b) {
        return access.has("musteri.cari") ? b : Balances.ZERO;
    }

    @GetMapping
    List<CustomerDto> list(@RequestParam(defaultValue = "") String q) {
        var all = balances.all();
        Names n = names();
        return customers.search(q.trim()).stream()
                .map(c -> CustomerDto.of(c, seen(all.getOrDefault(c.getId(), Balances.ZERO)), n)).toList();
    }

    @GetMapping("/{id}")
    CustomerDto get(@PathVariable Long id) {
        return CustomerDto.of(find(id), seen(balances.of(id)), names());
    }

    @PostMapping
    CustomerDto create(@Valid @RequestBody CustomerInput in) {
        return save(new Customer(), in);
    }

    @PutMapping("/{id}")
    CustomerDto update(@PathVariable Long id, @Valid @RequestBody CustomerInput in) {
        return save(find(id), in);
    }

    /** Hesap hareketleri: tarih sırasıyla (aynı gün içinde yazılış sırasıyla) yürütülen bakiye; en yeni üstte döner. */
    @GetMapping("/{id}/ledger")
    List<LedgerDto> ledger(@PathVariable Long id) {
        find(id);
        List<LedgerDto> out = new ArrayList<>();
        BigDecimal running = BigDecimal.ZERO;
        List<LedgerEntry> all = entries.findByCustomerIdOrderByEntryDateAscIdAsc(id);
        java.util.Set<Long> cancelled = all.stream().map(LedgerEntry::getReversalOf).filter(java.util.Objects::nonNull).collect(java.util.stream.Collectors.toSet());
        for (LedgerEntry e : all) {
            running = running.add(e.getDebit()).subtract(e.getCredit());
            out.add(new LedgerDto(e.getId(), e.getEntryDate(), e.getType(), e.getMethod(), e.getDebit(), e.getCredit(), running,
                    e.getReference(), e.getNote(), e.getSenderAccount(), cancelled.contains(e.getId())));
        }
        return out.reversed();
    }

    public record CarryInput(@NotNull @PastOrPresent LocalDate date, @PositiveOrZero @Digits(integer = 13, fraction = 2) BigDecimal debit,
                             @PositiveOrZero @Digits(integer = 13, fraction = 2) BigDecimal credit, @Size(max = 500) String note, @Size(max = 60) String method) {}

    /**
     * Devir hareketleri: eski programdan ya da defterden gelen borç ve tahsilatlar, verildiği sırayla yazılır (en eski en önce verilmelidir,
     * hesap hareketlerindeki yürüyen bakiye kayıt sırasına göre hesaplanır). Kasa ve bankayı etkilemez.
     */
    @PostMapping("/{id}/carry")
    CustomerDto carry(@PathVariable Long id, @Valid @RequestBody @Size(min = 1, max = 2000) List<@Valid CarryInput> in) {
        Customer c = find(id);
        for (CarryInput e : in) {
            BigDecimal[] a = amounts(e);
            ledger.carry(c, e.date(), a[0], a[1], blankToNull(e.note()), blankToNull(e.method()));
        }
        activity.log("CUSTOMER", id, in.size() == 1 ? "Devir hareketi girildi: " + carryText(in.get(0).date(), amounts(in.get(0))[0], amounts(in.get(0))[1]) : in.size() + " devir hareketi girildi");
        return CustomerDto.of(c, seen(balances.of(id)), names());
    }

    /** Devir hareketi düzeltilir: tarih, borç, tahsilat ve açıklama. Eski ve yeni değer müşterinin geçmişine yazılır. */
    @PutMapping("/carry/{entryId}")
    void editCarry(@PathVariable Long entryId, @Valid @RequestBody CarryInput in) {
        LedgerEntry e = carryEntry(entryId);
        BigDecimal[] a = amounts(in);
        String before = carryText(e.getEntryDate(), e.getDebit(), e.getCredit());
        ledger.editCarry(e, in.date(), a[0], a[1], blankToNull(in.note()));
        activity.log("CUSTOMER", e.getCustomer().getId(), "Devir hareketi düzeltildi: " + before + " → " + carryText(in.date(), a[0], a[1]));
    }

    /** Yanlış girilmiş devir hareketi silinir; ne silindiği müşterinin geçmişinde kalır. */
    @DeleteMapping("/carry/{entryId}")
    void removeCarry(@PathVariable Long entryId) {
        LedgerEntry e = carryEntry(entryId);
        Long customer = e.getCustomer().getId();
        String what = carryText(e.getEntryDate(), e.getDebit(), e.getCredit()) + (e.getNote() == null ? "" : ", " + e.getNote());
        ledger.removeCarry(e);
        activity.log("CUSTOMER", customer, "Devir hareketi silindi: " + what);
    }

    private LedgerEntry carryEntry(Long entryId) {
        return entries.findById(entryId).filter(e -> e.getType() == LedgerEntry.Type.CARRY).orElseThrow(() -> ApiException.notFound("Devir hareketi"));
    }

    private static BigDecimal[] amounts(CarryInput e) {
        BigDecimal debit = e.debit() == null ? BigDecimal.ZERO : e.debit(), credit = e.credit() == null ? BigDecimal.ZERO : e.credit();
        if (debit.signum() == 0 && credit.signum() == 0) throw ApiException.rule("Devir hareketinde borç ya da tahsilat tutarı olmalı");
        return new BigDecimal[] {debit, credit};
    }

    private static String carryText(LocalDate date, BigDecimal debit, BigDecimal credit) {
        List<String> parts = new ArrayList<>(List.of(date.format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy"))));
        if (debit.signum() != 0) parts.add("borç " + debit.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString() + " ₺");
        if (credit.signum() != 0) parts.add("tahsilat " + credit.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString() + " ₺");
        return String.join(", ", parts);
    }

    public record Referred(Long id, String title, String city) {}

    /** Bu müşterinin referans olduğu müşteriler; müşteri sayfası bunun için bütün müşteri listesini indirmez. */
    @GetMapping("/{id}/referred")
    List<Referred> referred(@PathVariable Long id) {
        return jdbc.sql("select id, title, city from customer where referrer_id = :i order by tr_norm(title)").param("i", id).query(Referred.class).list();
    }

    /** Cari hesap ekstresi: tarih aralığı boşsa bütün hareketler. open: ödenmemiş belgeler de eklensin. site: yalnızca o şubenin hareketleri. */
    @GetMapping("/{id}/statement")
    Statements.Statement statement(@PathVariable Long id, @RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to, @RequestParam(defaultValue = "false") boolean open,
                                   @RequestParam(required = false) Long site) {
        find(id);
        return statements.of(id, from, to, open, site);
    }

    /** source: SALE, SERVICE, CONTRACT veya FREE (garanti/sözleşme kapsamında ücretsiz verilen parça). */
    public record GivenDto(LocalDate date, String source, String document, Long invoiceId, Long ticketId, Long saleId, String name, BigDecimal qty, String unit,
                           BigDecimal amount) {}

    /** Müşteriye verilen her kalem: kesilmiş fatura satırları, faturasız tamamlanan satışların kalemleri ve ücretsiz takılan parçalar. Tutarlar KDV hariçtir. */
    @GetMapping("/{id}/given")
    List<GivenDto> given(@PathVariable Long id) {
        find(id);
        return jdbc.sql("""
                select i.issue_date as date, i.source, i.no as document, i.id as invoice_id, cast(null as bigint) as ticket_id, cast(null as bigint) as sale_id, l.description as name, l.qty, l.unit, l.net as amount
                from invoice_line l join invoice i on i.id = l.invoice_id where i.customer_id = :id and i.status = 'ISSUED'
                union all
                select o.order_date, 'SALE', o.no, null, null, o.id, l.description, l.qty, l.unit, l.net
                from sale_order_line l join sale_order o on o.id = l.order_id where o.customer_id = :id and o.status = 'DONE' and o.source_kind is null
                union all
                select cast(t.completed_at as date), 'FREE', t.no, null, t.id, null, p.name, tp.qty, p.unit, 0
                from ticket_part tp join ticket t on t.id = tp.ticket_id join product p on p.id = tp.product_id
                where t.customer_id = :id and t.status = 'COMPLETED' and t.parts_covered
                order by 1 desc limit 3000
                """).param("id", id).query(GivenDto.class).list();
    }

    @PostMapping("/{id}/payments")
    CustomerDto pay(@PathVariable Long id, @Valid @RequestBody PaymentInput in) {
        Customer c = find(id);
        String method = definitions.require(Definitions.Kind.PAYMENT_METHOD, in.methodId(), "Ödeme yöntemi").name();
        boolean linked = in.linkKind() != null && in.linkId() != null;
        // Belge bu müşterinin olmalı; numarası hareketlerde görünsün diye referansa yazılır
        String no = linked ? balances.documentNo(id, in.linkKind(), in.linkId()) : null;
        Long moneyId = money.post(money.accountOf(in.methodId()), in.date(), in.amount(), "CUSTOMER", c.getTitle(), null);
        LedgerEntry e = ledger.payment(c, method, in.date(), in.amount(), no, blankToNull(in.note()), linked ? in.linkKind() : null, linked ? in.linkId() : null, blankToNull(in.senderAccount()), moneyId);
        String paid = "Tahsilat: " + in.amount().toPlainString() + " ₺, " + method;
        activity.flow("PAYMENT", e.getId(), "Tahsilat girildi" + (no == null ? "" : " (" + no + ")"));
        activity.log("CUSTOMER", id, paid);
        if (linked && !in.linkKind().equals("TICKET")) activity.log(in.linkKind(), in.linkId(), paid);
        return CustomerDto.of(c, seen(balances.of(id)), names());
    }

    @GetMapping("/payments/{entryId}")
    PaymentDto payment(@PathVariable Long entryId) {
        LedgerEntry e = paymentEntry(entryId);
        return new PaymentDto(e.getId(), e.getCustomer().getId(), e.getCustomer().getTitle(), e.getEntryDate(), e.getCredit(), e.getMethod(), e.getReference(), e.getLinkKind(), e.getLinkId(),
                e.getNote(), e.getSenderAccount(), isCancelled(entryId), e.getCreatedBy());
    }

    /** Tutar ve tarih değişmez (cari ve kasa kuralı); açıklama ve gönderen hesap sonradan düzeltilebilir. */
    @PutMapping("/payments/{entryId}")
    void editPayment(@PathVariable Long entryId, @Valid @RequestBody PaymentEdit in) {
        LedgerEntry e = paymentEntry(entryId);
        e.setNote(blankToNull(in.note()));
        e.setSenderAccount(blankToNull(in.senderAccount()));
        activity.log("PAYMENT", entryId, "Açıklama ya da gönderen hesap güncellendi");
    }

    /** Yanlış girilen tahsilat: cariye ve kasaya ters kayıt atılır, bağlı olduğu belge yeniden açık görünür. */
    @PostMapping("/payments/{entryId}/cancel")
    void cancelPayment(@PathVariable Long entryId) {
        LedgerEntry e = paymentEntry(entryId);
        if (isCancelled(entryId)) throw ApiException.rule("Bu tahsilat zaten iptal edilmiş");
        ledger.cancelPayment(e);
        // Eski tahsilatlarda kasa hareketi saklı değildir; ödeme yönteminin bugünkü hesabından çıkılır
        Long account = e.getMoneyEntryId() != null ? jdbc.sql("select account_id from money_entry where id = :i").param("i", e.getMoneyEntryId()).query(Long.class).single()
                : jdbc.sql("select id from definition where kind = 'PAYMENT_METHOD' and name = :n").param("n", e.getMethod()).query(Long.class).optional().map(money::accountOf).orElseGet(money::bank);
        money.post(account, LocalDate.now(), e.getCredit().negate(), "CUSTOMER", e.getCustomer().getTitle() + " (tahsilat iptali)", e.getMoneyEntryId());
        activity.flow("PAYMENT", entryId, "İptal edildi");
        activity.log("CUSTOMER", e.getCustomer().getId(), "Tahsilat iptal edildi: " + e.getCredit().toPlainString() + " ₺");
    }

    /** Müşteriye geri ödeme: fatura iptalinden ya da fazla ödemeden kalan alacağı kapatır; kasadan ya da bankadan çıkış yapar. */
    @PostMapping("/{id}/refunds")
    CustomerDto refund(@PathVariable Long id, @Valid @RequestBody RefundInput in) {
        Customer c = find(id);
        String method = definitions.require(Definitions.Kind.PAYMENT_METHOD, in.methodId(), "Ödeme yöntemi").name();
        ledger.refund(c, method, in.date(), in.amount(), blankToNull(in.note()));
        money.post(money.accountOf(in.methodId()), in.date(), in.amount().negate(), "CUSTOMER", c.getTitle() + " (para iadesi)", null);
        activity.log("CUSTOMER", id, "Para iadesi: " + in.amount().toPlainString() + " ₺, " + method);
        return CustomerDto.of(c, seen(balances.of(id)), names());
    }

    /** Bu müşteriden daha önce para gelen hesaplar ve şubelerin ödeme hesapları; tahsilat formunda öneri olarak çıkar. */
    @GetMapping("/{id}/sender-accounts")
    List<String> senderAccounts(@PathVariable Long id) {
        return jdbc.sql("select distinct x from (select sender_account as x from ledger_entry where customer_id = :c and sender_account is not null "
                + "union select pay_account from customer_site where customer_id = :c and pay_account is not null) s order by 1").param("c", id).query(String.class).list();
    }

    private LedgerEntry paymentEntry(Long entryId) {
        return entries.findById(entryId).filter(e -> e.getType() == LedgerEntry.Type.PAYMENT).orElseThrow(() -> ApiException.notFound("Tahsilat"));
    }

    private boolean isCancelled(Long entryId) {
        return jdbc.sql("select count(*) from ledger_entry where reversal_of = :i").param("i", entryId).query(Long.class).single() > 0;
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
        c.setAlias(blankToNull(in.alias()));
        c.setFirmGroupId(firmGroup(in));
        var source = in.sourceId() == null ? null : definitions.require(Definitions.Kind.CUSTOMER_SOURCE, in.sourceId(), "Edinme şekli");
        c.setSourceId(in.sourceId());
        // Edinme şeklinin davranışı neyi soracağını belirler; sorulmayan bilgi saklanmaz
        boolean referral = source != null && "REFERRAL".equals(source.behavior()), staff = source != null && "STAFF".equals(source.behavior());
        if (referral && in.referrerId() != null) {
            if (in.referrerId().equals(c.getId())) throw ApiException.rule("Müşteri kendisine referans olamaz");
            if (!customers.existsById(in.referrerId())) throw ApiException.notFound("Referans eden müşteri");
        }
        c.setReferrerId(referral ? in.referrerId() : null);
        c.setReferrerName(referral && in.referrerId() == null ? blankToNull(in.referrerName()) : null);
        if (staff && in.wonById() != null && jdbc.sql("select count(*) from person where id = :i").param("i", in.wonById()).query(Long.class).single() == 0) throw ApiException.notFound("Çalışan");
        c.setWonById(staff ? in.wonById() : null);
        customers.saveAndFlush(c);
        return CustomerDto.of(c, seen(balances.of(c.getId())), names());
    }

    /** Firma grubu seçilir ya da adı yazılarak o anda oluşturulur; aynı ad ikinci kez açılmaz. */
    private Long firmGroup(CustomerInput in) {
        String name = blankToNull(in.firmGroupName());
        if (name != null)
            return jdbc.sql("select id from firm_group where tr_norm(name) = tr_norm(:n)").param("n", name).query(Long.class).optional()
                    .orElseGet(() -> jdbc.sql("insert into firm_group (name) values (:n) returning id").param("n", name).query(Long.class).single());
        if (in.firmGroupId() != null && jdbc.sql("select count(*) from firm_group where id = :i").param("i", in.firmGroupId()).query(Long.class).single() == 0) throw ApiException.notFound("Firma grubu");
        return in.firmGroupId();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
