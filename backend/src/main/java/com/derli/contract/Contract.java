package com.derli.contract;

import com.derli.common.BaseEntity;
import com.derli.device.Device;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ManyToOne;
import java.math.BigDecimal;
import java.time.LocalDate;
import lombok.Getter;
import lombok.Setter;

/** Kopya başı bakım/kiralama sözleşmesi: aylık sabit ücret + dahil adedi aşan kopya. */
@Getter
@Setter
@Entity
public class Contract extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY)
    private Device device;
    private LocalDate startOn;
    private LocalDate endOn;
    private BigDecimal monthlyFee;
    private long includedBw;
    private long includedColor;
    private BigDecimal bwPrice;
    private BigDecimal colorPrice;
    private int vatRate;
    private long startBw;
    private long startColor;
    private boolean coversLabor;
    private boolean coversParts;
    private boolean active = true;
    /** Firmanın tanımladığı sözleşme türü; ek alanlar buna göre görünür. */
    private Long typeId;
}
