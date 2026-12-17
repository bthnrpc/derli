package com.derli.stock;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Ağırlıklı ortalama maliyet: giriş ortalamayı değiştirir, çıkış değiştirmez. */
public final class AverageCost {
    private AverageCost() {}

    public static BigDecimal afterReceipt(BigDecimal qty, BigDecimal avg, BigDecimal inQty, BigDecimal inCost) {
        if (qty.signum() <= 0) return inCost.setScale(4, RoundingMode.HALF_UP);
        return qty.multiply(avg).add(inQty.multiply(inCost)).divide(qty.add(inQty), 4, RoundingMode.HALF_UP);
    }
}
