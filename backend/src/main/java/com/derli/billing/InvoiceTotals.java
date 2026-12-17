package com.derli.billing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Fatura toplamları. KDV satır satır değil, oran bazında toplam matrah üzerinden bir kez yuvarlanır;
 * böylece çok satırlı faturada kuruş farkı birikmez.
 */
public record InvoiceTotals(BigDecimal net, BigDecimal vat, BigDecimal withheld, BigDecimal payable) {
    public record Line(BigDecimal net, int vatRate) {}

    public static BigDecimal lineNet(BigDecimal qty, BigDecimal unitPrice) {
        return qty.multiply(unitPrice).setScale(2, RoundingMode.HALF_UP);
    }

    public static InvoiceTotals of(List<Line> lines, int withholdingTenths) {
        Map<Integer, BigDecimal> baseByRate = new TreeMap<>();
        lines.forEach(l -> baseByRate.merge(l.vatRate(), l.net(), BigDecimal::add));
        BigDecimal net = BigDecimal.ZERO.setScale(2);
        BigDecimal vat = BigDecimal.ZERO.setScale(2);
        for (var e : baseByRate.entrySet()) {
            net = net.add(e.getValue());
            vat = vat.add(e.getValue().multiply(BigDecimal.valueOf(e.getKey())).movePointLeft(2)
                    .setScale(2, RoundingMode.HALF_UP));
        }
        BigDecimal withheld = vat.multiply(BigDecimal.valueOf(withholdingTenths)).movePointLeft(1)
                .setScale(2, RoundingMode.HALF_UP);
        return new InvoiceTotals(net, vat, withheld, net.add(vat).subtract(withheld));
    }
}
