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

    private void post(Customer c, LedgerEntry.Type type, LocalDate date, BigDecimal debit, BigDecimal credit, String ref, String note,
                      String method) {
        LedgerEntry e = new LedgerEntry();
        e.setCustomer(c);
        e.setEntryDate(date);
        e.setType(type);
        e.setDebit(debit);
        e.setCredit(credit);
        e.setReference(ref);
        e.setNote(note);
        e.setMethod(method);
        e.setCreatedBy(currentUser.get().getUsername());
        ledger.saveAndFlush(e);
    }
}
