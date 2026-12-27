package com.derli.stock;

import com.derli.common.BaseEntity;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
public class StockMove extends BaseEntity {
    public enum Type { PURCHASE, SALE, SERVICE, RETURN, COUNT, TRANSFER, RENTAL, PRODUCTION }

    @ManyToOne(fetch = FetchType.LAZY)
    private Product product;
    @Enumerated(EnumType.STRING)
    private Type type;
    /** Giriş artı, çıkış eksi. */
    private BigDecimal qty;
    private BigDecimal unitCost;
    private BigDecimal balanceAfter;
    private String reference;
    private String note;
    private Instant createdAt;
    private String createdBy;
    /** Hareketin şubesi. */
    private Long branchId;
    /** Hareketin işlendiği depo (şubenin içindeki stok yeri). */
    private Long warehouseId;
}
