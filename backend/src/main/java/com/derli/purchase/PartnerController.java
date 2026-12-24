package com.derli.purchase;

import com.derli.common.ApiException;
import com.derli.customer.Balances;
import com.derli.customer.Customer;
import com.derli.customer.CustomerRepository;
import com.derli.customer.LedgerService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * Aynı firma hem müşteri hem tedarikçi olabilir (Odoo'daki tek kontak kartının karşılığı). İki kart birleştirilmez, birbirine bağlanır:
 * her kartta diğerinin bakiyesi görünür ve karşılıklı borç mahsup edilebilir. Cariler ayrı kalır; mahsup iki tarafa da "Mahsup" yöntemiyle
 * ödeme yazar, kasaya ve bankaya dokunmaz.
 */
@RestController
@RequestMapping("/api/partners")
@RequiredArgsConstructor
@Transactional
public class PartnerController {
    private final JdbcClient jdbc;
    private final CustomerRepository customers;
    private final Balances balances;
    private final LedgerService ledger;
    private final SupplierController suppliers;
    private final com.derli.collab.Activity activity;

    /** customerBalance: müşterinin bize borcu. supplierBalance: bizim tedarikçiye borcumuz. offsetable: mahsup edilebilecek en büyük tutar. */
    public record Link(Long customerId, String customerTitle, BigDecimal customerBalance, Long supplierId, String supplierTitle, BigDecimal supplierBalance, BigDecimal offsetable) {}
    public record Offset(@NotNull @Positive @Digits(integer = 13, fraction = 2) BigDecimal amount, @NotNull @PastOrPresent LocalDate date, @Size(max = 300) String note) {}

    @GetMapping("/customer/{customerId}")
    @Transactional(readOnly = true)
    Link ofCustomer(@PathVariable Long customerId) {
        Customer c = customers.findById(customerId).orElseThrow(() -> ApiException.notFound("Müşteri"));
        var s = jdbc.sql("select s.id, s.title, coalesce((select sum(e.credit - e.debit) from supplier_entry e where e.supplier_id = s.id), 0) from supplier s where s.customer_id = :c").param("c", customerId)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getBigDecimal(3)}).optional();
        BigDecimal owed = balances.of(customerId).balance();
        if (s.isEmpty()) return new Link(customerId, c.getTitle(), owed, null, null, null, BigDecimal.ZERO);
        BigDecimal ours = (BigDecimal) s.get()[2];
        return new Link(customerId, c.getTitle(), owed, (Long) s.get()[0], (String) s.get()[1], ours, owed.min(ours).max(BigDecimal.ZERO));
    }

    @GetMapping("/supplier/{supplierId}")
    @Transactional(readOnly = true)
    Link ofSupplier(@PathVariable Long supplierId) {
        Long customer = jdbc.sql("select customer_id from supplier where id = :s").param("s", supplierId).query(Long.class).optional().orElse(null);
        if (customer != null) return ofCustomer(customer);
        SupplierController.Supplier s = suppliers.get(supplierId);
        return new Link(null, null, null, supplierId, s.title(), s.balance(), BigDecimal.ZERO);
    }

    /**
     * Müşteriyi tedarikçi olarak da açar: aynı vergi numaralı tedarikçi varsa ona bağlar, yoksa müşteri kartındaki bilgilerle yeni tedarikçi kartı açar.
     */
    @PostMapping("/customer/{customerId}/supplier")
    Link makeSupplier(@PathVariable Long customerId) {
        Customer c = customers.findById(customerId).orElseThrow(() -> ApiException.notFound("Müşteri"));
        if (ofCustomer(customerId).supplierId() != null) throw ApiException.rule("Bu müşteri zaten bir tedarikçiye bağlı");
        Long existing = c.getTaxNo() == null ? null : jdbc.sql("select id from supplier where tax_no = :t and customer_id is null order by id limit 1").param("t", c.getTaxNo()).query(Long.class).optional().orElse(null);
        if (existing != null) jdbc.sql("update supplier set customer_id = :c where id = :s").param("c", customerId).param("s", existing).update();
        else jdbc.sql("""
                insert into supplier (title, tax_no, tax_office, phone, email, city, address, payment_days, active, customer_id) values (:t, :tn, :to, :p, :e, :ci, :a, :pd, true, :c)
                """).param("t", c.getTitle()).param("tn", c.getTaxNo(), java.sql.Types.VARCHAR).param("to", c.getTaxOffice(), java.sql.Types.VARCHAR).param("p", c.getPhone(), java.sql.Types.VARCHAR)
                .param("e", c.getEmail(), java.sql.Types.VARCHAR).param("ci", c.getCity(), java.sql.Types.VARCHAR).param("a", c.getAddress(), java.sql.Types.VARCHAR).param("pd", c.getPaymentDays()).param("c", customerId).update();
        activity.log("CUSTOMER", customerId, existing != null ? "Tedarikçi kartına bağlandı" : "Tedarikçi kartı açıldı");
        return ofCustomer(customerId);
    }

    /** Var olan bir tedarikçiyi var olan bir müşteriye bağlar ya da bağı kaldırır (customerId boşsa). */
    @PutMapping("/supplier/{supplierId}/customer")
    Link link(@PathVariable Long supplierId, @RequestParam(required = false) Long customerId) {
        suppliers.get(supplierId);
        if (customerId != null) {
            customers.findById(customerId).orElseThrow(() -> ApiException.notFound("Müşteri"));
            if (jdbc.sql("select count(*) from supplier where customer_id = :c and id <> :s").param("c", customerId).param("s", supplierId).query(Long.class).single() > 0)
                throw ApiException.rule("Bu müşteri başka bir tedarikçiye bağlı");
        }
        jdbc.sql("update supplier set customer_id = :c where id = :s").param("c", customerId, java.sql.Types.BIGINT).param("s", supplierId).update();
        return ofSupplier(supplierId);
    }

    /** Mahsup: müşterinin bize borcu ile bizim ona (tedarikçi olarak) borcumuz karşılıklı düşülür. Para hareketi olmaz. */
    @PostMapping("/customer/{customerId}/offset")
    Link offset(@PathVariable Long customerId, @Valid @RequestBody Offset in) {
        Link l = ofCustomer(customerId);
        if (l.supplierId() == null) throw ApiException.rule("Bu müşteri bir tedarikçiye bağlı değil");
        if (in.amount().compareTo(l.offsetable()) > 0) throw ApiException.rule("En çok " + l.offsetable().toPlainString() + " ₺ mahsup edilebilir");
        String note = in.note() == null || in.note().isBlank() ? "Karşılıklı borç mahsubu" : in.note().trim();
        ledger.payment(customers.findById(customerId).orElseThrow(), "Mahsup", in.date(), in.amount(), note);
        suppliers.post(l.supplierId(), in.date(), "PAYMENT", "Mahsup", in.amount(), BigDecimal.ZERO, null, note);
        activity.log("CUSTOMER", customerId, "Mahsup: " + in.amount().toPlainString() + " ₺, tedarikçi borcuyla karşılıklı düşüldü");
        return ofCustomer(customerId);
    }
}
