package com.derli.sale;

import com.derli.billing.Invoice;
import com.derli.billing.InvoiceLine;
import com.derli.billing.InvoiceService;
import com.derli.billing.InvoiceTotals;
import com.derli.common.ApiException;
import com.derli.common.BranchScope;
import com.derli.common.DocumentNumbers;
import com.derli.customer.Customer;
import com.derli.customer.CustomerRepository;
import com.derli.security.CurrentUser;
import com.derli.stock.Product;
import com.derli.stock.ProductRepository;
import com.derli.stock.StockMove;
import com.derli.stock.StockService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Teklif ve satış. Fatura ayrı adımdır: onaylı satıştan istenince üretilir, istenmezse hiç üretilmez (eski kayıt girişi).
 * Stok satış onaylanırken düşer (istenirse); bu satıştan çıkan fatura stoğa bir daha dokunmaz.
 */
@Service
@Transactional
@RequiredArgsConstructor
public class SaleService {
    private final JdbcClient jdbc;
    private final DocumentNumbers numbers;
    private final StockService stock;
    private final InvoiceService invoices;
    private final CustomerRepository customers;
    private final ProductRepository products;
    private final CurrentUser currentUser;
    private final com.derli.customer.LedgerService ledger;
    private final com.derli.customer.Balances balances;
    private final com.derli.collab.Activity activity;
    private final com.derli.settings.Modules modules;

    public record LineInput(Long productId, String description, BigDecimal qty, BigDecimal unitPrice, Integer vatRate) {}
    public record Line(Long id, Long productId, String description, BigDecimal qty, String unit, BigDecimal unitPrice, int vatRate, BigDecimal net, BigDecimal unitCost) {}
    public record Sale(Long id, String no, Long customerId, String customerTitle, String status, LocalDate orderDate, LocalDate validUntil, String note, boolean movedStock,
                       BigDecimal net, BigDecimal vat, BigDecimal total, Long invoiceId, String invoiceNo, String invoiceStatus, String createdBy, Long branchId, Long contractId, Long siteId, String siteName) {}
    /** openAmount: faturasız tamamlanan satışın kalan borcu; diğer durumlarda sıfır (borç faturadadır ya da henüz yoktur). */
    public record Detail(Sale sale, List<Line> lines, BigDecimal openAmount) {}

    private static final String SELECT = """
            select o.id, o.no, o.customer_id, c.title as customer_title, o.status, o.order_date, o.valid_until, o.note, o.moved_stock, o.net, o.vat, o.total,
                   o.invoice_id, i.no as invoice_no, i.status as invoice_status, o.created_by, o.branch_id, o.contract_id, o.site_id, cs.name as site_name
            from sale_order o join customer c on c.id = o.customer_id left join invoice i on i.id = o.invoice_id left join customer_site cs on cs.id = o.site_id
            """;

    /**
     * Satışı müşterinin bir sözleşmesine bağlar. Modüller arası alan örneğidir: sözleşme Teknik servis modülünündür,
     * o modül kapalıysa satışta bu alan ne sorulur ne kabul edilir.
     */
    public void setContract(long id, Long contractId) {
        if (contractId == null) return;
        if (!modules.has(com.derli.settings.Modules.SERVIS)) throw ApiException.rule("Sözleşme, Teknik servis modülü açıkken seçilebilir");
        if (jdbc.sql("select count(*) from contract c join sale_order o on o.customer_id = c.customer_id where c.id = :c and o.id = :o").param("c", contractId).param("o", id).query(Long.class).single() == 0)
            throw ApiException.rule("Seçilen sözleşme bu müşteriye ait değil");
        jdbc.sql("update sale_order set contract_id = :c where id = :o").param("c", contractId).param("o", id).update();
        activity.log("SALE", id, "Sözleşmeye bağlandı");
        activity.log("CONTRACT", contractId, "Satış bağlandı: " + jdbc.sql("select no from sale_order where id = :o").param("o", id).query(String.class).single());
    }

    @Transactional(readOnly = true)
    public List<Sale> list(long customerId) {
        return jdbc.sql(SELECT + " where (:c = 0 or o.customer_id = :c) and (:allBranches or o.branch_id in (:branches)) order by o.order_date desc, o.id desc limit 2000").param("c", customerId)
                .param("allBranches", BranchScope.all()).param("branches", BranchScope.ids()).query(Sale.class).list();
    }

    @Transactional(readOnly = true)
    public Detail get(long id) {
        Sale s = jdbc.sql(SELECT + " where o.id = :id").param("id", id).query(Sale.class).optional().orElseThrow(() -> ApiException.notFound("Satış"));
        BranchScope.guard(s.branchId());
        return new Detail(s, jdbc.sql("select id, product_id, description, qty, unit, unit_price, vat_rate, net, unit_cost from sale_order_line where order_id = :id order by id").param("id", id).query(Line.class).list(),
                s.status().equals("DONE") ? balances.open(s.customerId()).sales().getOrDefault(s.id(), BigDecimal.ZERO) : BigDecimal.ZERO);
    }

    public Detail create(long customerId, LocalDate date, LocalDate validUntil, String note, boolean quote, boolean moveStock, boolean done, List<LineInput> lines) {
        if (!customers.existsById(customerId)) throw ApiException.notFound("Müşteri");
        if (lines.isEmpty()) throw ApiException.rule("En az bir kalem girin");
        record Ready(Long productId, String description, BigDecimal qty, String unit, BigDecimal price, int vat, BigDecimal net) {}
        List<Ready> ready = new ArrayList<>();
        for (LineInput l : lines) {
            Product p = l.productId() == null ? null : products.findById(l.productId()).orElseThrow(() -> ApiException.notFound("Ürün"));
            String text = l.description() != null && !l.description().isBlank() ? l.description().trim() : p == null ? null : p.getName();
            if (text == null) throw ApiException.rule("Ürünü olmayan kalemde açıklama gerekli");
            ready.add(new Ready(l.productId(), text, l.qty(), p == null ? "Adet" : p.getUnit(), l.unitPrice(), l.vatRate() != null ? l.vatRate() : p == null ? 20 : p.getVatRate(), InvoiceTotals.lineNet(l.qty(), l.unitPrice())));
        }
        BigDecimal net = ready.stream().map(Ready::net).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal vat = ready.stream().map(r -> r.net().multiply(BigDecimal.valueOf(r.vat())).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP)).reduce(BigDecimal.ZERO, BigDecimal::add);
        long id = jdbc.sql("""
                insert into sale_order (no, customer_id, status, order_date, valid_until, note, net, vat, total, created_by, branch_id)
                values (:no, :c, :s, :d, :v, :n, :net, :vat, :total, :by, :branch) returning id
                """).param("no", numbers.next(quote ? "TKL" : "STS")).param("c", customerId).param("s", quote ? "QUOTE" : done ? "DONE" : "CONFIRMED").param("d", date == null ? LocalDate.now() : date).param("v", validUntil, Types.DATE)
                .param("n", note == null || note.isBlank() ? null : note.trim(), Types.VARCHAR).param("net", net).param("vat", vat).param("total", net.add(vat)).param("by", currentUser.get().getFullName())
                .param("branch", BranchScope.active(), Types.BIGINT).query(Long.class).single();
        for (Ready r : ready)
            jdbc.sql("insert into sale_order_line (order_id, product_id, description, qty, unit, unit_price, vat_rate, net) values (:o, :p, :d, :q, :u, :pr, :v, :n)").param("o", id).param("p", r.productId(), Types.BIGINT)
                    .param("d", r.description().length() > 300 ? r.description().substring(0, 300) : r.description()).param("q", r.qty()).param("u", r.unit()).param("pr", r.price()).param("v", r.vat()).param("n", r.net()).update();
        activity.flow("SALE", id, quote ? "Teklif oluşturuldu" : "Satış kaydedildi" + (done ? ", fatura kesilmeyecek" : ""));
        if (!quote && moveStock) moveStock(id);
        if (!quote && done) debt(id, false);
        return get(id);
    }

    /** Fatura kesilmeyecek satışı kapatır; fatura bekleyenler listesinden çıkar. Stok ve cari değişmez. */
    public Detail done(long id) {
        Sale s = get(id).sale();
        if (!s.status().equals("CONFIRMED")) throw ApiException.rule("Yalnızca onaylı satış tamamlandı olarak kapatılabilir");
        if (s.invoiceId() != null && !"CANCELLED".equals(s.invoiceStatus())) throw ApiException.rule("Bu satışın faturası var, zaten faturalandı");
        jdbc.sql("update sale_order set status = 'DONE' where id = :id").param("id", id).update();
        activity.flow("SALE", id, "Faturasız tamamlandı, müşteriye borç yazıldı");
        debt(id, false);
        return get(id);
    }

    /** Tamamlandı diye kapatılan satışı yeniden açar; sonradan fatura kesilecekse kullanılır. */
    public Detail reopen(long id) {
        if (!get(id).sale().status().equals("DONE")) throw ApiException.rule("Yalnızca tamamlanmış satış yeniden açılabilir");
        debt(id, true);
        jdbc.sql("update sale_order set status = 'CONFIRMED' where id = :id").param("id", id).update();
        activity.flow("SALE", id, "Yeniden açıldı, borç geri alındı");
        return get(id);
    }

    /** Faturasız tamamlanan satış müşteriye KDV'siz tutarı borç yazar (kullanıcı kararı); yeniden açılır ya da iptal edilirse borç ters kayıtla geri alınır. */
    private void debt(long id, boolean reverse) {
        Sale s = jdbc.sql(SELECT + " where o.id = :id").param("id", id).query(Sale.class).single();
        Customer c = customers.findById(s.customerId()).orElseThrow(() -> ApiException.notFound("Müşteri"));
        // Faturasız işte KDV olmaz: borç KDV'siz tutardır
        if (reverse) ledger.credit(c, com.derli.customer.LedgerEntry.Type.SALE_CANCEL, LocalDate.now(), s.net(), s.no(), "Faturasız satış geri alındı");
        else ledger.debit(c, com.derli.customer.LedgerEntry.Type.SALE, s.orderDate(), s.net(), s.no(), "Faturasız satış", "SALE", s.id());
    }

    /** Teklif satışa döner. */
    public Detail confirm(long id, boolean moveStock) {
        Sale s = get(id).sale();
        if (!s.status().equals("QUOTE")) throw ApiException.rule("Yalnızca teklif onaylanabilir");
        jdbc.sql("update sale_order set status = 'CONFIRMED' where id = :id").param("id", id).update();
        activity.flow("SALE", id, "Teklif onaylandı, satışa döndü");
        if (moveStock) moveStock(id);
        return get(id);
    }

    private void moveStock(long id) {
        Detail d = get(id);
        for (Line l : d.lines())
            if (l.productId() != null)
                jdbc.sql("update sale_order_line set unit_cost = :c where id = :id").param("c", stock.issue(l.productId(), l.qty(), StockMove.Type.SALE, d.sale().no())).param("id", l.id()).update();
        jdbc.sql("update sale_order set moved_stock = true where id = :id").param("id", id).update();
        activity.log("SALE", id, "Ürünler stoktan düşüldü");
    }

    /** Satıştan taslak fatura üretir. Stok satışta düştüğü (ya da bilerek düşmediği) için fatura stoğa dokunmaz. */
    public long invoice(long id) {
        Detail d = get(id);
        if (!d.sale().status().equals("CONFIRMED")) throw ApiException.rule(d.sale().status().equals("QUOTE") ? "Önce teklifi onaylayın" : d.sale().status().equals("DONE") ? "Bu satış faturasız tamamlandı. Fatura kesmek için önce yeniden açın" : "İptal edilmiş satış faturalanamaz");
        if (d.sale().invoiceId() != null && !"CANCELLED".equals(d.sale().invoiceStatus())) throw ApiException.rule("Bu satışın faturası zaten var");
        Customer c = customers.findById(d.sale().customerId()).orElseThrow(() -> ApiException.notFound("Müşteri"));
        Invoice inv = invoices.createDraft(c, Invoice.Source.SALE, d.sale().no(), d.lines().stream().map(l -> new InvoiceService.NewLine(
                l.productId() == null ? null : products.findById(l.productId()).orElse(null), l.description(), l.qty(), l.unit(), l.unitPrice(), l.vatRate(), false)).toList());
        // Kazanç raporu maliyeti fatura satırından okur
        List<InvoiceLine> made = inv.getLines();
        for (int i = 0; i < made.size() && i < d.lines().size(); i++) if (d.lines().get(i).unitCost() != null) made.get(i).setUnitCost(d.lines().get(i).unitCost());
        inv.setSiteId(d.sale().siteId());
        jdbc.sql("update sale_order set invoice_id = :i where id = :id").param("i", inv.getId()).param("id", id).update();
        activity.flow("SALE", id, "Fatura taslağı oluşturuldu");
        return inv.getId();
    }

    /** Müşterinin hangi şubesine satıldığı; şubenin açık borcu buradan hesaplanır. */
    public void setSite(long id, Long siteId) {
        if (siteId == null) return;
        if (jdbc.sql("select count(*) from customer_site s join sale_order o on o.customer_id = s.customer_id where s.id = :s and o.id = :o").param("s", siteId).param("o", id).query(Long.class).single() == 0)
            throw ApiException.rule("Seçilen şube bu müşteriye ait değil");
        jdbc.sql("update sale_order set site_id = :s where id = :o").param("s", siteId).param("o", id).update();
    }

    /** Satışın faturası iptal edilince, faturaya bağlı girilmiş tahsilat satışa taşınır; yeniden faturalanınca yeni faturaya sayılır. */
    @org.springframework.context.event.EventListener
    public void on(com.derli.billing.InvoiceCancelled e) {
        jdbc.sql("select id from sale_order where invoice_id = :i").param("i", e.invoiceId()).query(Long.class).optional().ifPresent(sale -> {
            if (ledger.relink("INVOICE", e.invoiceId(), "SALE", sale) > 0) activity.log("SALE", sale, "Fatura iptal edildi; faturaya girilen tahsilat bu satışa bağlandı");
        });
    }

    public Detail cancel(long id) {
        Detail d = get(id);
        if (d.sale().status().equals("CANCELLED")) throw ApiException.rule("Kayıt zaten iptal edilmiş");
        if (d.sale().invoiceId() != null && !"CANCELLED".equals(d.sale().invoiceStatus())) throw ApiException.rule("Bu satışın faturası var. Önce faturayı iptal edin");
        if (d.sale().status().equals("DONE")) debt(id, true);
        if (d.sale().movedStock())
            for (Line l : d.lines())
                if (l.productId() != null) stock.giveBack(l.productId(), l.qty(), l.unitCost() == null ? BigDecimal.ZERO : l.unitCost(), d.sale().no());
        jdbc.sql("update sale_order set status = 'CANCELLED', moved_stock = false where id = :id").param("id", id).update();
        activity.flow("SALE", id, "İptal edildi" + (d.sale().movedStock() ? ", ürünler stoğa geri eklendi" : ""));
        return get(id);
    }
}
