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
    private final org.springframework.context.ApplicationEventPublisher happenings;

    public record LineInput(Long productId, String description, BigDecimal qty, BigDecimal unitPrice, Integer vatRate) {}
    public record Line(Long id, Long productId, String description, BigDecimal qty, String unit, BigDecimal unitPrice, int vatRate, BigDecimal net, BigDecimal unitCost) {}
    public record Sale(Long id, String no, Long customerId, String customerTitle, String status, LocalDate orderDate, LocalDate validUntil, String note, boolean movedStock,
                       BigDecimal net, BigDecimal vat, BigDecimal total, Long invoiceId, String invoiceNo, String invoiceStatus, String createdBy, Long branchId, Long contractId, Long siteId, String siteName, String sourceKind, Long sourceId, String sourceNo) {}
    /** openAmount: faturasız tamamlanan satışın kalan borcu; diğer durumlarda sıfır (borç faturadadır ya da henüz yoktur). */
    public record Detail(Sale sale, List<Line> lines, BigDecimal openAmount) {}

    private static final String SELECT = """
            select o.id, o.no, o.customer_id, c.title as customer_title, o.status, o.order_date, o.valid_until, o.note, o.moved_stock, o.net, o.vat, o.total,
                   o.invoice_id, i.no as invoice_no, i.status as invoice_status, o.created_by, o.branch_id, o.contract_id, o.site_id, cs.name as site_name, o.source_kind, o.source_id, o.source_no
            from sale_order o join customer c on c.id = o.customer_id left join invoice i on i.id = o.invoice_id left join customer_site cs on cs.id = o.site_id
            """;

    /**
     * Satışı müşterinin bir sözleşmesine bağlar. Modüller arası alan örneğidir: sözleşme Teknik servis modülünündür,
     * o modül kapalıysa satışta bu alan ne sorulur ne kabul edilir.
     */
    public void setContract(long id, Long contractId) {
        if (contractId == null) return;
        if (!modules.has(com.derli.settings.Modules.SERVIS)) throw ApiException.rule("Sözleşme, Teknik servis uygulaması açıkken seçilebilir");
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
                !s.status().equals("DONE") ? BigDecimal.ZERO
                        : balances.open(s.customerId()).sales().getOrDefault(s.id(), BigDecimal.ZERO));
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
        Sale s = own(get(id).sale());
        if (!s.status().equals("CONFIRMED")) throw ApiException.rule("Yalnızca onaylı satış tamamlandı olarak kapatılabilir");
        if (s.invoiceId() != null && !"CANCELLED".equals(s.invoiceStatus())) throw ApiException.rule("Bu satışın faturası var, zaten faturalandı");
        jdbc.sql("update sale_order set status = 'DONE' where id = :id").param("id", id).update();
        activity.flow("SALE", id, "Cari satış olarak tamamlandı, müşteriye borç yazıldı");
        debt(id, false);
        return get(id);
    }

    /** Tamamlandı diye kapatılan satışı yeniden açar; sonradan fatura kesilecekse kullanılır. */
    public Detail reopen(long id) {
        if (!own(get(id).sale()).status().equals("DONE")) throw ApiException.rule("Yalnızca tamamlanmış satış yeniden açılabilir");
        debt(id, true);
        jdbc.sql("update sale_order set status = 'CONFIRMED' where id = :id").param("id", id).update();
        activity.flow("SALE", id, "Yeniden açıldı, borç geri alındı");
        return get(id);
    }

    /** Cari satış olarak tamamlanan satış müşteriye KDV'siz tutarı borç yazar (kullanıcı kararı); yeniden açılır ya da iptal edilirse borç ters kayıtla geri alınır. */
    private void debt(long id, boolean reverse) {
        Sale s = jdbc.sql(SELECT + " where o.id = :id").param("id", id).query(Sale.class).single();
        Customer c = customers.findById(s.customerId()).orElseThrow(() -> ApiException.notFound("Müşteri"));
        // Faturasız işte KDV olmaz: borç KDV'siz tutardır
        if (reverse) ledger.credit(c, com.derli.customer.LedgerEntry.Type.SALE_CANCEL, LocalDate.now(), s.net(), s.no(), "Cari satış geri alındı");
        else ledger.debit(c, com.derli.customer.LedgerEntry.Type.SALE, s.orderDate(), s.net(), s.no(), "Cari satış", "SALE", s.id());
    }

    /** Teklif satışa döner. */
    public Detail confirm(long id, boolean moveStock) {
        Sale s = get(id).sale();
        if (!s.status().equals("QUOTE")) throw ApiException.rule("Yalnızca teklif onaylanabilir");
        jdbc.sql("update sale_order set status = 'CONFIRMED' where id = :id").param("id", id).update();
        activity.flow("SALE", id, "Teklif onaylandı, satışa döndü");
        if (moveStock) moveStock(id);
        happenings.publishEvent(new com.derli.common.Happened("satis.onaylandi", id));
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
        own(get(id).sale());
        return draft(id).getId();
    }

    /** Kaynağı olan satış (servis kaydından gelen gibi) satış ekranından yönetilmez: kalemlerini ve durumunu kaynağı belirler. */
    private static Sale own(Sale s) {
        if (s.sourceKind() != null) throw ApiException.rule("Bu satış " + s.sourceNo() + " kaydından geldi. İşlemi o kayıttan yapın");
        return s;
    }

    /** Kaynağın satışa bıraktığı kalem; unitCost boşsa maliyet kaynağın kendi kaydından izlenir. */
    public record SourceLine(Long productId, String description, BigDecimal qty, String unit, BigDecimal unitPrice, int vatRate, BigDecimal unitCost) {}

    /**
     * Bir sektör modülünün işini satışa bırakır (kullanıcı kararı, 21 Aralık 2026: servisin parası satıştan yürür; Odoo'daki satış siparişi mantığı).
     * Kaynağın tek satışı olur: yoksa açılır, varsa kalemleri yenilenip canlandırılır. Stok kaynakta zaten düştüğü için satış stoğa dokunmaz.
     * unbilledNote: boş değilse iş cari servis olarak kapatılmıştır; satış "tamamlandı" olur ve KDV'siz borcu satış yazar (faturasız işte KDV olmaz).
     * Borç hareketi kaynağın adını ve numarasını taşır (tür kaynağın adıdır: SERVICE; belge kaynağın numarası; açıklama unbilledNote), böylece
     * müşteri hesap hareketlerinde ve ekstrede "Cari servis, SRV-..." görür; hareket satışa bağlıdır.
     */
    public long fromSource(String kind, long sourceId, String sourceNo, long customerId, Long siteId, List<SourceLine> lines, String unbilledNote) {
        boolean done = unbilledNote != null;
        BigDecimal net = BigDecimal.ZERO, vat = BigDecimal.ZERO;
        for (SourceLine l : lines) {
            BigDecimal n = InvoiceTotals.lineNet(l.qty(), l.unitPrice());
            net = net.add(n);
            vat = vat.add(n.multiply(BigDecimal.valueOf(l.vatRate())).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP));
        }
        String status = done ? "DONE" : "CONFIRMED";
        Long id = jdbc.sql("select id from sale_order where source_kind = :k and source_id = :i").param("k", kind).param("i", sourceId).query(Long.class).optional().orElse(null);
        if (id == null)
            id = jdbc.sql("""
                    insert into sale_order (no, customer_id, status, order_date, net, vat, total, created_by, branch_id, site_id, source_kind, source_id, source_no)
                    values (:no, :c, :s, current_date, :net, :vat, :total, :by, :branch, :site, :k, :i, :sn) returning id
                    """).param("no", numbers.next("STS")).param("c", customerId).param("s", status).param("net", net).param("vat", vat).param("total", net.add(vat)).param("by", currentUser.get().getFullName())
                    .param("branch", BranchScope.active(), Types.BIGINT).param("site", siteId, Types.BIGINT).param("k", kind).param("i", sourceId).param("sn", sourceNo).query(Long.class).single();
        else {
            jdbc.sql("update sale_order set status = :s, order_date = current_date, net = :net, vat = :vat, total = :total, site_id = :site, invoice_id = null where id = :id")
                    .param("s", status).param("net", net).param("vat", vat).param("total", net.add(vat)).param("site", siteId, Types.BIGINT).param("id", id).update();
            jdbc.sql("delete from sale_order_line where order_id = :id").param("id", id).update();
        }
        for (SourceLine l : lines)
            jdbc.sql("insert into sale_order_line (order_id, product_id, description, qty, unit, unit_price, vat_rate, net, unit_cost) values (:o, :p, :d, :q, :u, :pr, :v, :n, :c)").param("o", id).param("p", l.productId(), Types.BIGINT)
                    .param("d", l.description().length() > 300 ? l.description().substring(0, 300) : l.description()).param("q", l.qty()).param("u", l.unit()).param("pr", l.unitPrice()).param("v", l.vatRate())
                    .param("n", InvoiceTotals.lineNet(l.qty(), l.unitPrice())).param("c", l.unitCost(), Types.NUMERIC).update();
        activity.flow("SALE", id, sourceNo + (done ? " cari servis olarak kapatıldı, müşteriye borç yazıldı" : " faturalanmak üzere satışa geldi"));
        if (done && net.signum() > 0)
            ledger.debit(customers.findById(customerId).orElseThrow(() -> ApiException.notFound("Müşteri")), com.derli.customer.LedgerEntry.Type.valueOf(kind), LocalDate.now(), net, sourceNo, unbilledNote, "SALE", id);
        return id;
    }

    /** Kaynağın satışından fatura taslağı üretir; kaynak faturayı kendi kaydına da bağlar. */
    public Invoice invoiceSource(long saleId) {
        return draft(saleId);
    }

    /**
     * Kaynak işi geri aldı (fatura iptal edildi, iş yeniden açıldı, cari servis olarak kapatma geri alındı): satış iptal olur, yeniden gelirse canlanır.
     * Satış faturasız borç yazmışsa borç ters kayıtla geri alınır. Döner: borcu bu satış mı geri aldı (eski kayıtlarda borcu kaynak kendisi yazmıştı).
     */
    public boolean dropSource(String kind, long sourceId, String undoNote) {
        Long id = jdbc.sql("select id from sale_order where source_kind = :k and source_id = :i and status <> 'CANCELLED'").param("k", kind).param("i", sourceId).query(Long.class).optional().orElse(null);
        if (id == null) return false;
        Sale s = jdbc.sql(SELECT + " where o.id = :id").param("id", id).query(Sale.class).single();
        // Yazılmış borç ile geri alınanın farkı: sıfırdan büyükse bu satışın açık bir faturasız borcu vardır
        BigDecimal owed = jdbc.sql("select coalesce(sum(debit - credit), 0) from ledger_entry where link_kind = 'SALE' and link_id = :id and type in (:t, :c)").param("id", id).param("t", kind).param("c", kind + "_CANCEL").query(BigDecimal.class).single();
        boolean reversed = s.status().equals("DONE") && owed.signum() > 0;
        if (reversed) ledger.credit(customers.findById(s.customerId()).orElseThrow(() -> ApiException.notFound("Müşteri")), com.derli.customer.LedgerEntry.Type.valueOf(kind + "_CANCEL"), LocalDate.now(), owed, s.sourceNo(), undoNote, "SALE", id);
        jdbc.sql("update sale_order set status = 'CANCELLED' where id = :id").param("id", id).update();
        activity.flow("SALE", id, "Kaynak kayıt geri alındı, satış iptal edildi" + (reversed ? ", borç geri alındı" : ""));
        return reversed;
    }

    private Invoice draft(long id) {
        Detail d = get(id);
        if (!d.sale().status().equals("CONFIRMED")) throw ApiException.rule(d.sale().status().equals("QUOTE") ? "Önce teklifi onaylayın" : d.sale().status().equals("DONE") ? "Bu satış cari satış olarak tamamlandı. Fatura kesmek için önce yeniden açın" : "İptal edilmiş satış faturalanamaz");
        if (d.sale().invoiceId() != null && !"CANCELLED".equals(d.sale().invoiceStatus())) throw ApiException.rule("Bu satışın faturası zaten var");
        Customer c = customers.findById(d.sale().customerId()).orElseThrow(() -> ApiException.notFound("Müşteri"));
        // Kaynaklı satışın faturası kaynağın adını ve numarasını taşır (servis faturası yine "servis" kaynaklıdır)
        Invoice.Source source = d.sale().sourceKind() == null ? Invoice.Source.SALE : Invoice.Source.valueOf(d.sale().sourceKind());
        Invoice inv = invoices.createDraft(c, source, d.sale().sourceNo() != null ? d.sale().sourceNo() : d.sale().no(), d.lines().stream().map(l -> new InvoiceService.NewLine(
                l.productId() == null ? null : products.findById(l.productId()).orElse(null), l.description(), l.qty(), l.unit(), l.unitPrice(), l.vatRate(), false)).toList());
        // Kazanç raporu maliyeti fatura satırından okur
        List<InvoiceLine> made = inv.getLines();
        for (int i = 0; i < made.size() && i < d.lines().size(); i++) if (d.lines().get(i).unitCost() != null) made.get(i).setUnitCost(d.lines().get(i).unitCost());
        inv.setSiteId(d.sale().siteId());
        jdbc.sql("update sale_order set invoice_id = :i where id = :id").param("i", inv.getId()).param("id", id).update();
        activity.flow("SALE", id, "Fatura taslağı oluşturuldu");
        return inv;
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
        // Kaynaklı satışta tahsilatı kaynak kendi kaydına taşır
        jdbc.sql("select id from sale_order where invoice_id = :i and source_kind is null").param("i", e.invoiceId()).query(Long.class).optional().ifPresent(sale -> {
            if (ledger.relink("INVOICE", e.invoiceId(), "SALE", sale) > 0) activity.log("SALE", sale, "Fatura iptal edildi; faturaya girilen tahsilat bu satışa bağlandı");
        });
    }

    /** Devir hareketinden çevrilecek geçmiş iş: kalemler ve KDV oranı (boşsa faturasızdır). */
    public record History(long entryId, Integer vatRate, List<LineInput> lines) {}

    /**
     * Eski kayıtların aktarımı (kullanıcı, 22 Aralık 2026): müşterinin devir borcu, eski defterdeki kalemleriyle gerçek satışa çevrilir.
     * vatRate doluysa iş faturalıdır: satış ve o tarihli kesilmiş fatura açılır; boşsa faturasız tamamlanmış satıştır (KDV'siz).
     * Kural: kalemlerin toplamı devir borcuyla kuruşu kuruşuna tutmalıdır (faturalıda KDV dahil); tutmazsa hiçbir şey yazılmaz.
     * Borç yeniden yazılmaz: aynı cari satırı belgenin hareketine dönüşür, bu yüzden müşterinin bakiyesi değişmez. Stok ve kasa etkilenmez.
     */
    public int fromHistory(long customerId, List<History> items) {
        Customer c = customers.findById(customerId).orElseThrow(() -> ApiException.notFound("Müşteri"));
        for (History h : items) {
            com.derli.customer.LedgerEntry e = ledger.entry(h.entryId());
            if (!e.getCustomer().getId().equals(customerId) || e.getType() != com.derli.customer.LedgerEntry.Type.CARRY || e.getDebit().signum() <= 0)
                throw ApiException.rule("Devir hareketi bulunamadı ya da borcu yok: " + h.entryId());
            if (h.lines() == null || h.lines().isEmpty()) throw ApiException.rule("Kalem yok: " + h.entryId());
            boolean invoiced = h.vatRate() != null && h.vatRate() > 0;
            int rate = invoiced ? h.vatRate() : 0;
            BigDecimal net = BigDecimal.ZERO;
            for (LineInput l : h.lines()) {
                if (l.description() == null || l.description().isBlank()) throw ApiException.rule("Kalemde açıklama gerekli");
                net = net.add(InvoiceTotals.lineNet(l.qty(), l.unitPrice()));
            }
            Invoice inv = null;
            BigDecimal vat = BigDecimal.ZERO;
            if (invoiced) {
                inv = invoices.recordIssued(c, e.getEntryDate(), null, h.lines().stream().map(l -> new InvoiceService.NewLine(null, cut(l.description()), l.qty(), "Adet", l.unitPrice(), rate, false)).toList());
                vat = inv.getVat();
                if (inv.getPayable().compareTo(e.getDebit()) != 0) throw ApiException.rule("Fatura tutarı (" + inv.getPayable().toPlainString() + ") devir borcunu (" + e.getDebit().toPlainString() + ") tutmuyor");
            } else if (net.setScale(2, RoundingMode.HALF_UP).compareTo(e.getDebit()) != 0)
                throw ApiException.rule("Kalemlerin toplamı (" + net.toPlainString() + ") devir borcunu (" + e.getDebit().toPlainString() + ") tutmuyor");
            String no = numbers.next("STS", e.getEntryDate().getYear());
            long id = jdbc.sql("""
                    insert into sale_order (no, customer_id, status, order_date, note, net, vat, total, created_by, branch_id, invoice_id)
                    values (:no, :c, :s, :d, 'Eski kayıtlardan aktarıldı', :net, :vat, :total, :by, :branch, :inv) returning id
                    """).param("no", no).param("c", customerId).param("s", invoiced ? "CONFIRMED" : "DONE").param("d", e.getEntryDate()).param("net", net).param("vat", vat).param("total", net.add(vat))
                    .param("by", currentUser.get().getFullName()).param("branch", BranchScope.active(), Types.BIGINT).param("inv", inv == null ? null : inv.getId(), Types.BIGINT).query(Long.class).single();
            for (LineInput l : h.lines())
                jdbc.sql("insert into sale_order_line (order_id, product_id, description, qty, unit, unit_price, vat_rate, net) values (:o, null, :d, :q, 'Adet', :pr, :v, :n)").param("o", id)
                        .param("d", cut(l.description())).param("q", l.qty()).param("pr", l.unitPrice()).param("v", rate).param("n", InvoiceTotals.lineNet(l.qty(), l.unitPrice())).update();
            if (inv != null) {
                inv.setSourceRef(no);
                ledger.convertCarry(e, com.derli.customer.LedgerEntry.Type.INVOICE, inv.getNo(), null, null, null);
            } else ledger.convertCarry(e, com.derli.customer.LedgerEntry.Type.SALE, no, "Cari satış", "SALE", id);
            activity.flow("SALE", id, "Eski kayıtlardan aktarıldı" + (inv == null ? ", cari satış" : ", fatura " + inv.getNo()));
        }
        activity.log("CUSTOMER", customerId, items.size() + " devir hareketi eski kayıtlardaki kalemleriyle satışa çevrildi");
        return items.size();
    }

    private static String cut(String s) {
        String t = s.trim();
        return t.length() > 300 ? t.substring(0, 300) : t;
    }

    public Detail cancel(long id) {
        Detail d = get(id);
        own(d.sale());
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
