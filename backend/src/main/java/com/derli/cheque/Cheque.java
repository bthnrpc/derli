package com.derli.cheque;

import com.derli.common.BaseEntity;
import com.derli.customer.Customer;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.Set;
import lombok.Getter;
import lombok.Setter;

/** Müşteriden alınan çek veya senet. */
@Getter
@Setter
@Entity
public class Cheque extends BaseEntity {
    /** Kaydın şubesi; açılırken seçili şube yazılır, sonra değişmez. */
    @jakarta.persistence.Column(updatable = false)
    private Long branchId;

    @jakarta.persistence.PrePersist
    void stampBranch() {
        if (branchId == null) branchId = com.derli.common.BranchScope.active();
    }

    public enum Kind { CHEQUE, NOTE }

    public enum Status {
        PORTFOLIO, DEPOSITED, ENDORSED, COLLECTED, BOUNCED, RETURNED;

        public Set<Status> next() {
            return switch (this) {
                case PORTFOLIO -> EnumSet.of(DEPOSITED, ENDORSED, COLLECTED, BOUNCED, RETURNED);
                case DEPOSITED -> EnumSet.of(PORTFOLIO, COLLECTED, BOUNCED);
                case ENDORSED -> EnumSet.of(PORTFOLIO, COLLECTED, BOUNCED);
                case BOUNCED -> EnumSet.of(COLLECTED, RETURNED);
                case COLLECTED, RETURNED -> EnumSet.noneOf(Status.class);
            };
        }

        /** Müşterinin borcunu düşürmüş sayılır mı? Karşılıksız ve iade durumunda borç geri döner. */
        public boolean settlesDebt() {
            return this != BOUNCED && this != RETURNED;
        }
    }

    @ManyToOne(fetch = FetchType.LAZY)
    private Customer customer;
    @Enumerated(EnumType.STRING)
    private Kind kind;
    private String serialNo;
    private String bank;
    private String drawer;
    private BigDecimal amount;
    private LocalDate receivedOn;
    private LocalDate dueOn;
    @Enumerated(EnumType.STRING)
    private Status status = Status.PORTFOLIO;
    private String endorsedTo;
    /** Çekin karşılığı olan belge: INVOICE, SALE ya da TICKET; isteğe bağlı. */
    private String linkKind;
    private Long linkId;
    private String note;
}
