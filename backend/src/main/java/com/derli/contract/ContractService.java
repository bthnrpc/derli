package com.derli.contract;

import com.derli.billing.Invoice;
import com.derli.billing.InvoiceCancelled;
import com.derli.billing.InvoiceService;
import com.derli.billing.InvoiceTotals;
import com.derli.common.ApiException;
import com.derli.device.Device;
import com.derli.device.MeterReading;
import com.derli.device.MeterReadingRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
@RequiredArgsConstructor
public class ContractService {
    private final ContractRepository contracts;
    private final ContractPeriodRepository periods;
    private final MeterReadingRepository readings;
    private final InvoiceService invoices;

    public record Preview(String period, LocalDate readOn, long fromBw, long toBw, long fromColor, long toColor,
                          MeterUsage bw, MeterUsage color, BigDecimal net) {}

    /** Sıradaki faturalanmamış ayı, son sayaç okumasına göre hesaplar. */
    @Transactional(readOnly = true)
    public Preview preview(Long contractId) {
        Contract c = find(contractId);
        var last = periods.findTopByContractIdAndCancelledFalseOrderByPeriodDesc(contractId);
        YearMonth period = last.map(p -> YearMonth.parse(p.getPeriod()).plusMonths(1)).orElse(YearMonth.from(c.getStartOn()));
        if (period.isAfter(YearMonth.from(c.getEndOn()))) throw ApiException.rule("Sözleşmenin tüm dönemleri faturalandı");
        if (period.isAfter(YearMonth.now())) throw ApiException.rule("Bu ayın faturası zaten oluşturuldu");

        long fromBw = last.map(ContractPeriod::getEndBw).orElse(c.getStartBw());
        long fromColor = last.map(ContractPeriod::getEndColor).orElse(c.getStartColor());
        MeterReading r = readings.findTopByDeviceIdOrderByIdDesc(c.getDevice().getId())
                .orElseThrow(() -> ApiException.rule("Cihaz için sayaç okuması yok"));
        MeterUsage bw = MeterUsage.of(fromBw, r.getBw(), c.getIncludedBw());
        MeterUsage color = MeterUsage.of(fromColor, r.getColor(), c.getIncludedColor());
        BigDecimal net = c.getMonthlyFee()
                .add(InvoiceTotals.lineNet(BigDecimal.valueOf(bw.billable()), c.getBwPrice()))
                .add(InvoiceTotals.lineNet(BigDecimal.valueOf(color.billable()), c.getColorPrice()));
        return new Preview(period.toString(), r.getReadOn(), fromBw, r.getBw(), fromColor, r.getColor(), bw, color, net);
    }

    /** Sıradaki ayın taslak faturasını oluşturur. Aynı ay iki kez faturalanamaz (DB'de de kısıtlı). */
    public Invoice bill(Long contractId) {
        Contract c = find(contractId);
        Preview p = preview(contractId);
        Device d = c.getDevice();
        List<InvoiceService.NewLine> lines = new ArrayList<>();
        if (c.getMonthlyFee().signum() > 0)
            lines.add(line(p.period() + " aylık bakım/kira bedeli - " + d.label(), BigDecimal.ONE, "Ay", c.getMonthlyFee(), c));
        addCopies(lines, "S/B kopya aşımı", p.period(), p.bw(), c.getBwPrice(), c);
        addCopies(lines, "renkli kopya aşımı", p.period(), p.color(), c.getColorPrice(), c);

        Invoice inv = invoices.createDraft(d.getCustomer(), Invoice.Source.CONTRACT, d.getSerialNo() + " / " + p.period(), lines);
        inv.setSiteId(d.getSiteId());
        ContractPeriod cp = new ContractPeriod();
        cp.setContract(c);
        cp.setInvoice(inv);
        cp.setPeriod(p.period());
        cp.setEndBw(p.toBw());
        cp.setEndColor(p.toColor());
        periods.saveAndFlush(cp);
        return inv;
    }

    @EventListener
    public void on(InvoiceCancelled e) {
        periods.findByInvoiceIdAndCancelledFalse(e.invoiceId()).ifPresent(p -> {
            var last = periods.findTopByContractIdAndCancelledFalseOrderByPeriodDesc(p.getContract().getId());
            if (last.isPresent() && !last.get().getId().equals(p.getId()))
                throw ApiException.rule("Önce sonraki dönemin (%s) faturası iptal edilmeli".formatted(last.get().getPeriod()));
            p.setCancelled(true);
        });
    }

    public Contract find(Long id) {
        return contracts.findById(id).orElseThrow(() -> ApiException.notFound("Sözleşme"));
    }

    private static void addCopies(List<InvoiceService.NewLine> lines, String label, String period, MeterUsage u,
                                  BigDecimal price, Contract c) {
        if (u.billable() > 0 && price.signum() > 0)
            lines.add(line("%s %s (kullanım %d)".formatted(period, label, u.used()),
                    BigDecimal.valueOf(u.billable()), "Kopya", price, c));
    }

    private static InvoiceService.NewLine line(String text, BigDecimal qty, String unit, BigDecimal price, Contract c) {
        return new InvoiceService.NewLine(null, text, qty, unit, price, c.getVatRate(), false);
    }
}
