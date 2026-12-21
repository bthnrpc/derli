package com.derli.sale;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Teklifler ve satışlar. */
@RestController
@RequestMapping("/api/sales")
@RequiredArgsConstructor
public class SaleController {
    private final SaleService sales;

    public record LineInput(Long productId, @Size(max = 300) String description, @NotNull @Positive @Digits(integer = 12, fraction = 3) BigDecimal qty,
                            @NotNull @PositiveOrZero @Digits(integer = 11, fraction = 4) BigDecimal unitPrice, @Min(0) @Max(100) Integer vatRate) {}
    /** quote: teklif olarak kaydet. moveStock: ürünleri stoktan düş. done: fatura kesilmeyecek, tamamlandı olarak kaydet. Üçü birbirinden bağımsızdır. */
    public record SaleInput(@NotNull Long customerId, LocalDate date, LocalDate validUntil, @Size(max = 1000) String note, boolean quote, boolean moveStock, Boolean done, Long contractId, Long siteId, @NotEmpty @Size(max = 200) List<@Valid LineInput> lines) {}
    public record ConfirmInput(boolean moveStock) {}
    public record HistoryInput(@NotNull Long entryId, @Min(0) @Max(100) Integer vatRate, @jakarta.validation.constraints.NotEmpty @Size(max = 300) List<@Valid LineInput> lines) {}

    /** Eski kayıtların aktarımı: müşterinin devir borçlarını eski defterdeki kalemleriyle satışa ve faturaya çevirir. Yalnızca yönetici. */
    @org.springframework.web.bind.annotation.PostMapping("/history/{customerId}")
    java.util.Map<String, Integer> history(@org.springframework.web.bind.annotation.PathVariable long customerId, @Valid @RequestBody @Size(min = 1, max = 500) List<@Valid HistoryInput> in) {
        return java.util.Map.of("converted", sales.fromHistory(customerId, in.stream().map(h -> new SaleService.History(h.entryId(), h.vatRate(),
                h.lines().stream().map(l -> new SaleService.LineInput(null, l.description(), l.qty(), l.unitPrice(), null)).toList())).toList()));
    }

    @GetMapping
    List<SaleService.Sale> list(@RequestParam(defaultValue = "0") long customerId) {
        return sales.list(customerId);
    }

    @GetMapping("/{id}")
    SaleService.Detail get(@PathVariable long id) {
        return sales.get(id);
    }

    @PostMapping
    SaleService.Detail create(@Valid @RequestBody SaleInput in) {
        SaleService.Detail d = sales.create(in.customerId(), in.date(), in.validUntil(), in.note(), in.quote(), in.moveStock(), Boolean.TRUE.equals(in.done()),
                in.lines().stream().map(l -> new SaleService.LineInput(l.productId(), l.description(), l.qty(), l.unitPrice(), l.vatRate())).toList());
        if (in.contractId() == null && in.siteId() == null) return d;
        sales.setContract(d.sale().id(), in.contractId());
        sales.setSite(d.sale().id(), in.siteId());
        return sales.get(d.sale().id());
    }

    @PostMapping("/{id}/confirm")
    SaleService.Detail confirm(@PathVariable long id, @RequestBody ConfirmInput in) {
        return sales.confirm(id, in.moveStock());
    }

    @PostMapping("/{id}/done")
    SaleService.Detail done(@PathVariable long id) {
        return sales.done(id);
    }

    @PostMapping("/{id}/reopen")
    SaleService.Detail reopen(@PathVariable long id) {
        return sales.reopen(id);
    }

    @PostMapping("/{id}/invoice")
    Map<String, Long> invoice(@PathVariable long id) {
        return Map.of("invoiceId", sales.invoice(id));
    }

    @PostMapping("/{id}/cancel")
    SaleService.Detail cancel(@PathVariable long id) {
        return sales.cancel(id);
    }
}
