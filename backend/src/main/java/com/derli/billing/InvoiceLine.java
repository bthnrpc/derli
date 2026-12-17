package com.derli.billing;

import com.derli.common.BaseEntity;
import com.derli.stock.Product;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ManyToOne;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
public class InvoiceLine extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY)
    private Invoice invoice;
    @ManyToOne(fetch = FetchType.LAZY)
    private Product product;
    private String description;
    private BigDecimal qty;
    private String unit;
    private BigDecimal unitPrice;
    private int vatRate;
    private BigDecimal net;
    /** Servis parçaları stoktan zaten düştüğü için yalnızca doğrudan satış satırları true olur. */
    private boolean movesStock;
    private BigDecimal unitCost;
}
