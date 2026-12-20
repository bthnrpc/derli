package com.derli.billing;

import com.derli.common.ApiException;
import com.derli.customer.Balances;
import com.derli.customer.Customer;
import com.derli.customer.CustomerRepository;
import com.derli.stock.Product;
import com.derli.stock.ProductRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/invoices")
@RequiredArgsConstructor
@Transactional
public class InvoiceController {
    private final InvoiceService service;
    private final InvoiceRepository invoices;
    private final CustomerRepository customers;
    private final ProductRepository products;
    private final Balances balances;
    private final org.springframework.jdbc.core.simple.JdbcClient jdbc;

    public record SaleLine(@NotNull Long productId, @NotNull @Positive @Digits(integer = 12, fraction = 3) BigDecimal qty,
                           @NotNull @PositiveOrZero @Digits(integer = 11, fraction = 4) BigDecimal unitPrice) {}
    public record SaleInput(@NotNull Long customerId, @NotEmpty List<@Valid SaleLine> lines) {}
    public record WithholdingInput(@Size(max = 3) String code) {}

    public record LineDto(String description, BigDecimal qty, String unit, BigDecimal unitPrice, int vatRate, BigDecimal net) {}
    public record InvoiceDto(Long id, String no, Long customerId, String customerTitle, String customerTaxNo,
                             String customerTaxOffice, String customerAddress, Invoice.Status status,
                             Invoice.Source source, String sourceRef, LocalDate issueDate, LocalDate dueDate,
                             String withholdingCode, int withholdingTenths, BigDecimal net, BigDecimal vat,
                             BigDecimal withheld, BigDecimal payable, BigDecimal openAmount, List<LineDto> lines, Long branchId, String siteName) {
        static InvoiceDto of(Invoice i, boolean withLines, BigDecimal open) {
            return of(i, withLines, open, null);
        }

        static InvoiceDto of(Invoice i, boolean withLines, BigDecimal open, String siteName) {
            Customer c = i.getCustomer();
            return new InvoiceDto(i.getId(), i.getNo(), c.getId(), c.getTitle(), c.getTaxNo(), c.getTaxOffice(),
                    c.getAddress(), i.getStatus(), i.getSource(), i.getSourceRef(), i.getIssueDate(), i.getDueDate(),
                    i.getWithholdingCode(), i.getWithholdingTenths(), i.getNet(), i.getVat(), i.getWithheld(), i.getPayable(), open,
                    !withLines ? List.of() : i.getLines().stream().map(l -> new LineDto(l.getDescription(), l.getQty(),
                            l.getUnit(), l.getUnitPrice(), l.getVatRate(), l.getNet())).toList(), i.getBranchId(), siteName);
        }
    }

    @GetMapping
    List<InvoiceDto> list(@RequestParam(defaultValue = "0") long customerId) {
        var open = balances.openByInvoice(customerId);
        return invoices.list(customerId).stream().filter(i -> com.derli.common.BranchScope.sees(i.getBranchId())).map(i -> InvoiceDto.of(i, false, open.getOrDefault(i.getId(), BigDecimal.ZERO))).toList();
    }

    @GetMapping("/{id}")
    InvoiceDto get(@PathVariable Long id) {
        return full(service.find(id));
    }

    private InvoiceDto full(Invoice i) {
        invoices.flush();
        // Fatura müşterinin bir şubesine aitse adı gösterilir
        String site = i.getSiteId() == null ? null : jdbc.sql("select name from customer_site where id = :i").param("i", i.getSiteId()).query(String.class).optional().orElse(null);
        return InvoiceDto.of(i, true, balances.openByInvoice(i.getCustomer().getId()).getOrDefault(i.getId(), BigDecimal.ZERO), site);
    }

    /** Doğrudan ürün satışı; stok, fatura kesinleşince düşer. */
    @PostMapping
    InvoiceDto createSale(@Valid @RequestBody SaleInput in) {
        Customer c = customers.findById(in.customerId()).orElseThrow(() -> ApiException.notFound("Müşteri"));
        List<InvoiceService.NewLine> lines = in.lines().stream().map(l -> {
            Product p = products.findById(l.productId()).orElseThrow(() -> ApiException.notFound("Ürün"));
            return new InvoiceService.NewLine(p, p.getName(), l.qty(), p.getUnit(), l.unitPrice(), p.getVatRate(), true);
        }).toList();
        return full(service.createDraft(c, Invoice.Source.SALE, null, lines));
    }

    @PutMapping("/{id}/withholding")
    InvoiceDto withholding(@PathVariable Long id, @Valid @RequestBody WithholdingInput in) {
        return full(service.setWithholding(id, in.code()));
    }

    @PostMapping("/{id}/issue")
    InvoiceDto issue(@PathVariable Long id) {
        return full(service.issue(id));
    }

    @PostMapping("/{id}/cancel")
    InvoiceDto cancel(@PathVariable Long id) {
        return full(service.cancel(id));
    }
}
