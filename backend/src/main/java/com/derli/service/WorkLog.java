package com.derli.service;

import com.derli.common.BaseEntity;
import com.derli.security.AppUser;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ManyToOne;
import java.time.LocalDate;
import lombok.Getter;
import lombok.Setter;

/** Ortak zaman kaydı. Puantaj modülü de bu tablodan beslenecek. */
@Getter
@Setter
@Entity
public class WorkLog extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY)
    private AppUser user;
    @ManyToOne(fetch = FetchType.LAZY)
    private Ticket ticket;
    private LocalDate workDate;
    private int minutes;
    private String note;
}
