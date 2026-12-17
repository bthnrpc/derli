package com.derli.service;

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
public class TicketPart extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY)
    private Ticket ticket;
    @ManyToOne(fetch = FetchType.LAZY)
    private Product product;
    private BigDecimal qty;
    private BigDecimal unitPrice;
    private BigDecimal unitCost;
}
