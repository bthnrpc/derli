package com.derli.contract;

import com.derli.billing.Invoice;
import com.derli.common.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ManyToOne;
import lombok.Getter;
import lombok.Setter;

/** Faturalanan ay ve o faturanın kapandığı sayaç. Sonraki dönem buradan başlar. */
@Getter
@Setter
@Entity
public class ContractPeriod extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY)
    private Contract contract;
    @ManyToOne(fetch = FetchType.LAZY)
    private Invoice invoice;
    private String period;
    private long endBw;
    private long endColor;
    private boolean cancelled;
}
