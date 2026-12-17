package com.derli.service;

import com.derli.billing.Invoice;
import com.derli.common.BaseEntity;
import com.derli.customer.Customer;
import com.derli.device.Device;
import com.derli.security.AppUser;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
public class Ticket extends BaseEntity {
    public enum Type { REPAIR, MAINTENANCE, OTHER }
    public enum Priority { NORMAL, URGENT }
    public enum Coverage { NONE, WARRANTY, CONTRACT }
    public enum Status {
        OPEN, IN_PROGRESS, WAITING_PART, COMPLETED, CANCELLED;

        public boolean isClosed() {
            return this == COMPLETED || this == CANCELLED;
        }

        public boolean canMoveTo(Status next) {
            return switch (this) {
                case OPEN, IN_PROGRESS, WAITING_PART -> next != this && next != OPEN;
                case COMPLETED -> next == IN_PROGRESS; // yeniden açma
                case CANCELLED -> false;
            };
        }
    }

    private String no;
    @ManyToOne(fetch = FetchType.LAZY)
    private Customer customer;
    @ManyToOne(fetch = FetchType.LAZY)
    private Device device;
    @Enumerated(EnumType.STRING)
    private Type type;
    /** Müşterinin verdiği ad; davranışı type belirler. */
    private Long typeId;
    @Enumerated(EnumType.STRING)
    private Priority priority;
    @Enumerated(EnumType.STRING)
    private Status status = Status.OPEN;
    private String complaint;
    private String resolution;
    @ManyToOne(fetch = FetchType.LAZY)
    private AppUser technician;
    /** Kapsam kayıt açılırken garanti/sözleşmeden belirlenir, ofis ücretlendirmeyi değiştirebilir. */
    @Enumerated(EnumType.STRING)
    private Coverage coverage = Coverage.NONE;
    private boolean laborCovered;
    private boolean partsCovered;
    private BigDecimal laborRate;
    private Instant openedAt = Instant.now();
    private Instant completedAt;
    @ManyToOne(fetch = FetchType.LAZY)
    private Invoice invoice;
}
