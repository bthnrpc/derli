package com.derli.service;

import com.derli.common.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ManyToOne;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
public class TicketEvent extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY)
    private Ticket ticket;
    private Instant at = Instant.now();
    private String byUser;
    private String message;
    /** Durum değiştiren adım; kayıt sayfasındaki Akış sekmesinde görünür. */
    private boolean flow;
}
