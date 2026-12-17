package com.derli.device;

import com.derli.common.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ManyToOne;
import java.time.LocalDate;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
public class MeterReading extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY)
    private Device device;
    private LocalDate readOn;
    private long bw;
    private long color;
    private String createdBy;
}
