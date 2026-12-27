package com.derli.billing;

import com.derli.common.ApiException;
import com.derli.common.DocumentNumbers;
import com.derli.customer.Customer;
import com.derli.customer.LedgerEntry;
import com.derli.customer.LedgerService;
import com.derli.stock.Product;
import com.derli.stock.StockMove;
import com.derli.stock.StockService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
@RequiredArgsConstructor
public class InvoiceService {
    private final InvoiceRepository invoices;
    private final LedgerService ledger;
    private final StockService stock;
    private final DocumentNumbers numbers;
    private final JdbcClient jdbc;
    private final ApplicationEventPublisher events;
    private final com.derli.collab.Activity activity;

    public record NewLine(Product product, String description, BigDecimal qty, String unit, BigDecimal unitPrice,
                          int vatRate, boolean movesStock) {}

    /** Müşterinin tevkifat kodu hizmet faturalarına otomatik uygulanır, mal satışına uygulanmaz. */
    public Invoice createDraft(Customer customer, Invoice.Source source, String ref, List<NewLine> lines) {
        if (lines.isEmpty()) throw ApiException.rule("Faturalanacak kalem yok");
        Invoice inv = new Invoice();
        inv.setCustomer(customer);
        inv.setSource(source);
        inv.setSourceRef(ref);
        applyWithholding(inv, source == Invoice.Source.SALE ? null : customer.getWithholdingCode());
        for (NewLine n : lines) {
            InvoiceLine l = new InvoiceLine();
            l.setInvoice(inv);
            l.setProduct(n.product());
            l.setDescription(n.description());
            l.setQty(n.qty());
            l.setUnit(n.unit());
            l.setUnitPrice(n.unitPrice());
            l.setVatRate(n.vatRate());
            l.setNet(InvoiceTotals.lineNet(n.qty(), n.unitPrice()));
            l.setMovesStock(n.movesStock());
            inv.getLines().add(l);
        }
        inv.recalculate();
        Invoice saved = invoices.saveAndFlush(inv);
        activity.flow("INVOICE", saved.getId(), "Taslak oluşturuldu" + (ref == null ? "" : " (" + ref + ")"));
        return saved;
    }

    public Invoice setWithholding(Long id, String code) {
        Invoice inv = find(id);
        requireDraft(inv);
        applyWithholding(inv, code == null || code.isBlank() ? null : code);
        inv.recalculate();
        return inv;
    }

    /**
     * Programdan önce kesilmiş faturayı kayda geçirir (eski kayıtların aktarımı): kendi tarihiyle ve o yılın sırasından numarayla "kesilmiş" olarak yazılır.
     * Stoğa dokunmaz ve cariye borç yazmaz; borç zaten devir hareketi olarak vardır ve çağıran onu bu faturaya çevirir. GİB'e gönderilmez.
     */
    public Invoice recordIssued(Customer customer, LocalDate date, String ref, List<NewLine> lines) {
        Invoice inv = new Invoice();
        inv.setCustomer(customer);
        inv.setSource(Invoice.Source.SALE);
        inv.setSourceRef(ref);
        for (NewLine n : lines) {
            InvoiceLine l = new InvoiceLine();
            l.setInvoice(inv);
            l.setDescription(n.description());
            l.setQty(n.qty());
            l.setUnit(n.unit());
            l.setUnitPrice(n.unitPrice());
            l.setVatRate(n.vatRate());
            l.setNet(InvoiceTotals.lineNet(n.qty(), n.unitPrice()));
            l.setMovesStock(false);
            inv.getLines().add(l);
        }
        inv.recalculate();
        inv.setNo(numbers.next("FTR", date.getYear()));
        inv.setIssueDate(date);
        inv.setDueDate(date.plusDays(customer.getPaymentDays()));
        inv.setStatus(Invoice.Status.ISSUED);
        Invoice saved = invoices.saveAndFlush(inv);
        activity.flow("INVOICE", saved.getId(), "Eski kayıtlardan aktarıldı: " + saved.getNo());
        return saved;
    }

    /** Kesinleştirir: numara verir, satış satırlarını stoktan düşer, cariye borç yazar. */
    public Invoice issue(Long id) {
        Invoice inv = find(id);
        requireDraft(inv);
        inv.setNo(numbers.next("FTR"));
        inv.setIssueDate(LocalDate.now());
        inv.setDueDate(inv.getIssueDate().plusDays(inv.getCustomer().getPaymentDays()));
        inv.setStatus(Invoice.Status.ISSUED);
        for (InvoiceLine l : inv.getLines())
            if (l.isMovesStock())
                l.setUnitCost(stock.issue(l.getProduct().getId(), l.getQty(), StockMove.Type.SALE, inv.getNo()));
        ledger.debit(inv.getCustomer(), LedgerEntry.Type.INVOICE, inv.getIssueDate(), inv.getPayable(), inv.getNo(), null);
        activity.flow("INVOICE", id, "Fatura kesildi: " + inv.getNo());
        invoices.flush();
        events.publishEvent(new com.derli.common.Happened("fatura.kesildi", id));
        return inv;
    }

    /** Kesilmiş faturada stok ve cari ters kayıtla düzeltilir, hiçbir kayıt silinmez. */
    public Invoice cancel(Long id) {
        Invoice inv = find(id);
        if (jdbc.sql("select count(*) from einvoice where invoice_id = :i and status in ('SENDING','SENT','ACCEPTED')").param("i", id).query(Long.class).single() > 0)
            throw ApiException.rule("Bu fatura GİB'e gönderildi. Önce entegratörünüzden iptal edin, sonra burada iptal edildi olarak işaretleyin.");
        if (inv.getStatus() == Invoice.Status.CANCELLED) throw ApiException.rule("Fatura zaten iptal edilmiş");
        if (inv.getStatus() == Invoice.Status.ISSUED) {
            for (InvoiceLine l : inv.getLines())
                if (l.isMovesStock())
                    stock.giveBack(l.getProduct().getId(), l.getQty(), l.getUnitCost(), inv.getNo());
            ledger.credit(inv.getCustomer(), LedgerEntry.Type.INVOICE_CANCEL, LocalDate.now(), inv.getPayable(), inv.getNo(), null);
        }
        inv.setStatus(Invoice.Status.CANCELLED);
        activity.flow("INVOICE", id, "İptal edildi");
        events.publishEvent(new InvoiceCancelled(id));
        return inv;
    }

    @Transactional(readOnly = true)
    public Invoice find(Long id) {
        Invoice i = invoices.findById(id).orElseThrow(() -> ApiException.notFound("Fatura"));
        com.derli.common.BranchScope.guard(i.getBranchId());
        return i;
    }

    private void applyWithholding(Invoice inv, String code) {
        inv.setWithholdingCode(code);
        inv.setWithholdingTenths(code == null ? 0 : jdbc.sql("select tenths from withholding_code where code = :c")
                .param("c", code).query(Integer.class).optional()
                .orElseThrow(() -> ApiException.notFound("Tevkifat kodu")));
    }

    private static void requireDraft(Invoice inv) {
        if (inv.getStatus() != Invoice.Status.DRAFT) throw ApiException.rule("Bu işlem yalnızca taslak faturada yapılabilir");
    }
}
