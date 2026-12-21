package com.derli.stock;

import com.derli.common.BaseEntity;
import jakarta.persistence.Entity;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.Setter;

/** stockQty ve avgCost yalnızca {@link StockService} tarafından değiştirilir. */
@Getter
@Setter
@Entity
public class Product extends BaseEntity {
    private String sku;
    private String name;
    /** Müşterinin tanımladığı ürün türü. */
    private Long typeId;
    private String unit = "Adet";
    private BigDecimal salePrice = BigDecimal.ZERO;
    private int vatRate = 20;
    private BigDecimal stockQty = BigDecimal.ZERO;
    private BigDecimal avgCost = BigDecimal.ZERO;
    /** Bu adede inince uyarılır. Boşsa genel ayar geçerli, 0 ise uyarılmaz. maxStock'a tamamlayacak kadar sipariş önerilir. */
    private BigDecimal minStock;
    private BigDecimal maxStock = BigDecimal.ZERO;
    /** Muhasebe programındaki stok kodu. */
    private String accountingCode;
    private boolean active = true;
    /** Stoğu tutulur mu? Hizmet ve işçilik gibi kalemlerde kapalıdır: satılır ve alınır ama miktarı izlenmez. */
    private boolean tracked = true;
}
