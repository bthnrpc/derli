package com.derli.service;

import com.derli.billing.Invoice;
import com.derli.common.BaseEntity;
import com.derli.customer.Customer;
import com.derli.device.Device;
import com.derli.security.AppUser;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
public class Ticket extends BaseEntity {
    /** Firmanın tanımladığı atölye aşaması; boş olabilir. */
    private Long stageId;
    /** Firmanın tanımladığı durum (ticket_state); status bu durumun sınıfıdır ve onunla birlikte değişir. */
    private Long stateId;
    /** Aynı ziyarette bakılan cihazların kayıtlarını bağlar; tek cihazlı işte boştur. */
    private String visitNo;
    /** Firmanın tanımladığı arıza grubu; bilgi defteri önerileri ve raporlar buna bakar. */
    private Long faultGroupId;

    /** Kaydın şubesi; açılırken seçili şube yazılır, sonra değişmez. */
    @jakarta.persistence.Column(updatable = false)
    private Long branchId;

    @jakarta.persistence.PrePersist
    void stampBranch() {
        if (branchId == null) branchId = com.derli.common.BranchScope.active();
    }

    public enum Type { REPAIR, MAINTENANCE, OTHER }
    public enum Priority { NORMAL, URGENT }
    /** Nerede yapılacak: müşterinin yerinde, müşteri getirdi, biz alacağız. */
    public enum Place { ON_SITE, CARRY_IN, PICKUP }
    /** Cihaz şu an kimde: müşteride, bizde, dış serviste, geri verildi. */
    public enum Custody { CUSTOMER, WORKSHOP, EXTERNAL, DELIVERED }
    public enum Quote { NONE, WAITING, APPROVED, REJECTED }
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
    /** Doğrudan yazılan toplam işçilik ücreti; doluysa saat ücreti x süre yerine bu faturalanır. */
    private BigDecimal laborFee;
    private Instant openedAt = Instant.now();
    private Instant completedAt;
    @ManyToOne(fetch = FetchType.LAZY)
    private Invoice invoice;
    @Enumerated(EnumType.STRING)
    private Place place = Place.ON_SITE;
    @Enumerated(EnumType.STRING)
    private Custody custody = Custody.CUSTOMER;
    /** Cihaz listesinde kaydı olmayan makinenin adı. */
    private String itemName;
    private String accessories;
    private String conditionNote;
    private String shelf;
    private LocalDate promisedOn;
    private Instant receivedAt;
    private Instant deliveredAt;
    private String deliveredTo;
    /** Onarım sürerken müşteriye verilen yedek cihaz. */
    private String loaner;
    private boolean loanerReturned;
    /** Faturası kesilmeden kapatıldı: KDV'siz tutar (unbilledAmount) müşteriye borç yazıldı. */
    private boolean closedUnbilled;
    private BigDecimal unbilledAmount;
    private LocalDate unbilledOn;
    /** Kaydın ait olduğu müşteri şubesi; açılırken cihazın şubesinden gelir. */
    private Long siteId;
    @Enumerated(EnumType.STRING)
    private Quote quoteStatus = Quote.NONE;
    private BigDecimal quoteAmount;
    private String quoteNote;
}
