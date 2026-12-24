package com.derli.pos;

import com.derli.billing.Invoice;
import com.derli.billing.InvoiceService;
import com.derli.common.ApiException;
import com.derli.common.BranchScope;
import com.derli.customer.Customer;
import com.derli.customer.CustomerRepository;
import com.derli.customer.LedgerService;
import com.derli.finance.MoneyService;
import com.derli.sale.SaleService;
import com.derli.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * Satış noktası (Odoo'daki satış noktasının sade hali): tezgâhta hızlı satış ve anında tahsilat, tek adımda.
 * Kendi parası ve stoğu yoktur: satışı SaleService yazar (stok oradan düşer), tahsilat LedgerService ve MoneyService ile girer ve satışın belgesine
 * bağlanır; yani satış noktasından geçen her şey Satışlar, cari ve kasa ekranlarında normal kayıt olarak görünür.
 * Fatura istenirse fatura kesilir ve tahsilat KDV'li tutardır; istenmezse cari satış olur ve KDV yazılmaz (cari satışta KDV olmaz kuralı).
 * Müşteri seçilmezse satış "Perakende müşteri" kartına yazılır (ilk satışta kendiliğinden açılır). Burada yalnızca kimin, hangi yöntemle,
 * ne zaman sattığı saklanır; gün sonu özeti buradan çıkar.
 */
@RestController
@RequestMapping("/api/pos")
@RequiredArgsConstructor
@Transactional
public class PosController {
    private final JdbcClient jdbc;
    private final com.derli.security.Access access;
    private final SaleService sales;
    private final InvoiceService invoices;
    private final LedgerService ledger;
    private final MoneyService money;
    private final CustomerRepository customers;
    private final CurrentUser currentUser;

    public record LineInput(@NotNull Long productId, @NotNull @Positive @Digits(integer = 9, fraction = 3) BigDecimal qty, @NotNull @PositiveOrZero @Digits(integer = 11, fraction = 4) BigDecimal unitPrice, @Min(0) @Max(100) Integer vatRate) {}
    public record Input(Long customerId, @NotNull Long methodId, boolean invoice, @NotEmpty @Size(max = 200) List<@Valid LineInput> lines) {}
    public record Done(Long saleId, String saleNo, Long invoiceId, String invoiceNo, BigDecimal amount, String customerTitle, String method) {}
    public record Row(Long id, Instant soldAt, Long saleId, String saleNo, String saleStatus, Long invoiceId, String invoiceNo, String customerTitle, String method, BigDecimal amount, String soldBy) {}
    public record Total(String method, long count, BigDecimal amount) {}
    public record Day(LocalDate date, List<Row> rows, List<Total> totals, BigDecimal total, long count) {}
    public record Walkin(Long id, String title) {}

    /** Müşteri seçilmeyen satışların yazıldığı kart; henüz açılmadıysa boş döner. */
    @GetMapping("/walkin")
    @Transactional(readOnly = true)
    Walkin walkin() {
        return jdbc.sql("select c.id, c.title from customer c join app_settings s on s.pos_customer_id = c.id").query(Walkin.class).optional().orElse(new Walkin(null, "Perakende müşteri"));
    }

    private Customer retail() {
        Long id = jdbc.sql("select pos_customer_id from app_settings").query(Long.class).optional().orElse(null);
        if (id != null) return customers.findById(id).orElseThrow();
        Customer c = new Customer();
        c.setTitle("Perakende müşteri");
        c.setPaymentDays(0);
        c = customers.save(c);
        jdbc.sql("update app_settings set pos_customer_id = :c").param("c", c.getId()).update();
        return c;
    }

    @PostMapping("/sales")
    Done sell(@Valid @RequestBody Input in) {
        Customer c = in.customerId() == null ? retail() : customers.findById(in.customerId()).orElseThrow(() -> ApiException.notFound("Müşteri"));
        String method = jdbc.sql("select name from definition where id = :i and kind = 'PAYMENT_METHOD' and active").param("i", in.methodId()).query(String.class).optional().orElseThrow(() -> ApiException.notFound("Ödeme yöntemi"));
        LocalDate today = LocalDate.now();
        List<SaleService.LineInput> lines = in.lines().stream().map(l -> new SaleService.LineInput(l.productId(), null, l.qty(), l.unitPrice(), l.vatRate())).toList();
        // Faturalı: satış onaylanır, fatura kesilir. Faturasız: cari satış olarak tamamlanır, borç KDV'siz yazılır. İkisinde de stok satışta düşer.
        // Fatura kesmek Satış'ın özel iznidir; izni olmayan kasiyer cari satış olarak tamamlar
        if (in.invoice()) access.require("satis.fatura");
        SaleService.Sale sale = sales.create(c.getId(), today, null, "Satış noktası", false, true, !in.invoice(), lines).sale();
        Invoice inv = in.invoice() ? invoices.issue(sales.invoice(sale.id())) : null;
        BigDecimal amount = inv != null ? inv.getPayable() : sale.net();
        if (amount.signum() > 0) {
            Long moneyId = money.post(money.accountOf(in.methodId()), today, amount, "CUSTOMER", c.getTitle(), null);
            ledger.payment(c, method, today, amount, inv != null ? inv.getNo() : sale.no(), "Satış noktası", inv != null ? "INVOICE" : "SALE", inv != null ? inv.getId() : sale.id(), null, moneyId);
        }
        jdbc.sql("insert into pos_sale (sale_id, invoice_id, method_id, amount, user_id, branch_id) values (:s, :i, :m, :a, :u, :b)").param("s", sale.id()).param("i", inv == null ? null : inv.getId(), Types.BIGINT)
                .param("m", in.methodId()).param("a", amount).param("u", currentUser.get().getId()).param("b", BranchScope.active(), Types.BIGINT).update();
        return new Done(sale.id(), sale.no(), inv == null ? null : inv.getId(), inv == null ? null : inv.getNo(), amount, c.getTitle(), method);
    }

    /** Gün sonu: o günün satış noktası satışları ve ödeme yöntemine göre toplamları. İptal edilen satış listede görünür, toplama girmez. */
    @GetMapping("/day")
    @Transactional(readOnly = true)
    Day day(@RequestParam(required = false) LocalDate date) {
        LocalDate d = date == null ? LocalDate.now() : date;
        boolean all = BranchScope.all();
        List<Row> rows = jdbc.sql("""
                select ps.id, ps.sold_at, o.id as sale_id, o.no as sale_no, o.status as sale_status, i.id as invoice_id, i.no as invoice_no, c.title as customer_title, m.name as method, ps.amount, u.full_name as sold_by
                from pos_sale ps join sale_order o on o.id = ps.sale_id join customer c on c.id = o.customer_id join definition m on m.id = ps.method_id join app_user u on u.id = ps.user_id
                     left join invoice i on i.id = ps.invoice_id
                where cast(ps.sold_at at time zone 'Europe/Istanbul' as date) = :d and (:all or ps.branch_id in (:branches)) order by ps.id desc limit 1000
                """).param("d", d).param("all", all).param("branches", all ? List.of(-1L) : BranchScope.ids()).query(Row.class).list();
        List<Row> live = rows.stream().filter(r -> !r.saleStatus().equals("CANCELLED")).toList();
        List<Total> totals = live.stream().collect(java.util.stream.Collectors.groupingBy(Row::method, java.util.LinkedHashMap::new, java.util.stream.Collectors.toList())).entrySet().stream()
                .map(e -> new Total(e.getKey(), e.getValue().size(), e.getValue().stream().map(Row::amount).reduce(BigDecimal.ZERO, BigDecimal::add))).toList();
        return new Day(d, rows, totals, live.stream().map(Row::amount).reduce(BigDecimal.ZERO, BigDecimal::add), live.size());
    }
}
