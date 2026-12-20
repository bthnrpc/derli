package com.derli.billing;

import com.derli.common.BaseEntity;
import com.derli.customer.Customer;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
public class Invoice extends BaseEntity {
    /** Kaydın şubesi; açılırken seçili şube yazılır, sonra değişmez. */
    @jakarta.persistence.Column(updatable = false)
    private Long branchId;

    @jakarta.persistence.PrePersist
    void stampBranch() {
        if (branchId == null) branchId = com.derli.common.BranchScope.active();
    }

    public enum Status { DRAFT, ISSUED, CANCELLED }
    public enum Source { SALE, SERVICE, CONTRACT }

    /** Taslakta boştur, kesinleşince verilir. */
    private String no;
    @ManyToOne(fetch = FetchType.LAZY)
    private Customer customer;
    @Enumerated(EnumType.STRING)
    private Status status = Status.DRAFT;
    @Enumerated(EnumType.STRING)
    private Source source;
    private String sourceRef;
    private LocalDate issueDate;
    private LocalDate dueDate;
    private String withholdingCode;
    /** Kod tablosundaki oran sonradan değişse de kesilmiş fatura değişmesin diye kopyalanır. */
    private int withholdingTenths;
    private BigDecimal net;
    private BigDecimal vat;
    private BigDecimal withheld;
    private BigDecimal payable;
    private Instant createdAt = Instant.now();
    /** Faturanın ait olduğu müşteri şubesi; işten (servis kaydı, satış, sözleşme cihazı) gelir. */
    private Long siteId;

    @OneToMany(mappedBy = "invoice", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id")
    private List<InvoiceLine> lines = new ArrayList<>();

    void recalculate() {
        InvoiceTotals t = InvoiceTotals.of(
                lines.stream().map(l -> new InvoiceTotals.Line(l.getNet(), l.getVatRate())).toList(), withholdingTenths);
        net = t.net();
        vat = t.vat();
        withheld = t.withheld();
        payable = t.payable();
    }
}
