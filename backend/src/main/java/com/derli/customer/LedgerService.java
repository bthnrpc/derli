package com.derli.customer;

import com.derli.security.CurrentUser;
import java.math.BigDecimal;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Cariye yazan tek sınıf. Kayıt silinmez; düzeltme ters kayıtla yapılır. */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class LedgerService {
    private final LedgerRepository ledger;
    private final CurrentUser currentUser;

    public void debit(Customer c, LedgerEntry.Type type, LocalDate date, BigDecimal amount, String ref, String note) {
        post(c, type, date, amount, BigDecimal.ZERO, ref, note, null);
    }

    public void credit(Customer c, LedgerEntry.Type type, LocalDate date, BigDecimal amount, String ref, String note) {
        post(c, type, date, BigDecimal.ZERO, amount, ref, note, null);
    }

    public void payment(Customer c, String method, LocalDate date, BigDecimal amount, String note) {
        post(c, LedgerEntry.Type.PAYMENT, date, BigDecimal.ZERO, amount, null, note, method);
    }

    /** Belgeye bağlı tahsilat: o belgenin borcunu kapatır. */
    public void payment(Customer c, String method, LocalDate date, BigDecimal amount, String ref, String note, String linkKind, Long linkId) {
        post(c, LedgerEntry.Type.PAYMENT, date, BigDecimal.ZERO, amount, ref, note, method, linkKind, linkId);
    }

    /** Belgeye bağlı alacak (çek alındı gibi). */
    public void credit(Customer c, LedgerEntry.Type type, LocalDate date, BigDecimal amount, String ref, String note, String linkKind, Long linkId) {
        post(c, type, date, BigDecimal.ZERO, amount, ref, note, null, linkKind, linkId);
    }

    /** Belgeye bağlı borç (faturasız satış gibi). */
    public void debit(Customer c, LedgerEntry.Type type, LocalDate date, BigDecimal amount, String ref, String note, String linkKind, Long linkId) {
        post(c, type, date, amount, BigDecimal.ZERO, ref, note, null, linkKind, linkId);
    }

    private void post(Customer c, LedgerEntry.Type type, LocalDate date, BigDecimal debit, BigDecimal credit, String ref, String note, String method) {
        post(c, type, date, debit, credit, ref, note, method, null, null);
    }

    private void post(Customer c, LedgerEntry.Type type, LocalDate date, BigDecimal debit, BigDecimal credit, String ref, String note,
                      String method, String linkKind, Long linkId) {
        LedgerEntry e = new LedgerEntry();
        e.setCustomer(c);
        e.setEntryDate(date);
        e.setType(type);
        e.setDebit(debit);
        e.setCredit(credit);
        e.setReference(ref);
        e.setNote(note);
        e.setMethod(method);
        e.setLinkKind(linkKind);
        e.setLinkId(linkId);
        e.setCreatedBy(currentUser.get().getUsername());
        ledger.saveAndFlush(e);
    }
}
