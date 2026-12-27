package com.derli.customer;

import com.derli.security.CurrentUser;
import java.math.BigDecimal;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Cariye yazan tek sınıf. Kayıt silinmez; düzeltme ters kayıtla yapılır (tek istisna devir hareketi, bkz. editCarry). */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class LedgerService {
    private final LedgerRepository ledger;
    private final CurrentUser currentUser;
    private final org.springframework.jdbc.core.simple.JdbcClient jdbc;
    private final org.springframework.context.ApplicationEventPublisher happenings;

    public LedgerEntry entry(Long id) {
        return ledger.findById(id).orElseThrow(() -> com.derli.common.ApiException.notFound("Hesap hareketi"));
    }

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

    /** Tahsilat ekranından girilen tahsilat: gönderen hesap ve kasa/banka hareketi de saklanır, kendi sayfası olur. */
    public LedgerEntry payment(Customer c, String method, LocalDate date, BigDecimal amount, String ref, String note, String linkKind, Long linkId, String senderAccount, Long moneyEntryId) {
        LedgerEntry e = post(c, LedgerEntry.Type.PAYMENT, date, BigDecimal.ZERO, amount, ref, note, method, linkKind, linkId);
        e.setSenderAccount(senderAccount);
        e.setMoneyEntryId(moneyEntryId);
        ledger.flush();
        happenings.publishEvent(new com.derli.common.Happened("tahsilat.girildi", e.getId()));
        return e;
    }

    /** Yanlış girilen tahsilat silinmez: aynı belgeye bağlı ters kayıt atılır, böylece belge yeniden açık görünür. */
    public LedgerEntry cancelPayment(LedgerEntry p) {
        LedgerEntry e = post(p.getCustomer(), LedgerEntry.Type.PAYMENT_CANCEL, LocalDate.now(), p.getCredit(), BigDecimal.ZERO, p.getReference(), "Tahsilat iptal edildi", p.getMethod(), p.getLinkKind(), p.getLinkId());
        e.setReversalOf(p.getId());
        return ledger.saveAndFlush(e);
    }

    /**
     * Devir hareketi: programa geçmeden önceki borç ya da tahsilat, kendi tarihiyle. Kasa ve bankaya dokunmaz ve bir belgeye bağlanmaz;
     * eski kayıtların aktarımında müşterinin bakiyesini ve hesap geçmişini doğru başlatmak içindir.
     */
    public void carry(Customer c, LocalDate date, BigDecimal debit, BigDecimal credit, String note, String method) {
        post(c, LedgerEntry.Type.CARRY, date, debit, credit, null, note, method);
    }

    /**
     * Devir hareketi yerinde düzeltilir ve silinebilir: carinin "silinmez, ters kayıt atılır" kuralının tek istisnasıdır (kullanıcı kararı, 21 Aralık 2026).
     * Devir programdan önceki defterin kopyasıdır; kasaya, stoğa ve belgeye bağlı değildir, yanlış aktarılan satır ters kayıtla değil düzeltilerek giderilir.
     * Değişiklik müşterinin geçmişine yazılır (çağıran yazar).
     */
    public void editCarry(LedgerEntry e, LocalDate date, BigDecimal debit, BigDecimal credit, String note) {
        requireCarry(e);
        e.setEntryDate(date);
        e.setDebit(debit);
        e.setCredit(credit);
        e.setNote(note);
        ledger.saveAndFlush(e);
    }

    public void removeCarry(LedgerEntry e) {
        requireCarry(e);
        ledger.delete(e);
        ledger.flush();
    }

    /**
     * Devir borcunu gerçek belgesine çevirir (eski kayıtların aktarımı): aynı satır, aynı tarih ve aynı tutarla belgenin hareketi olur; bakiye değişmez.
     * Satırda tahsilat da varsa tahsilat ayrı bir devir hareketi olarak kalır. Devirin "yerinde düzeltilir" istisnasının parçasıdır.
     */
    public void convertCarry(LedgerEntry e, LedgerEntry.Type type, String reference, String note, String linkKind, Long linkId) {
        requireCarry(e);
        if (e.getDebit().signum() <= 0) throw com.derli.common.ApiException.rule("Bu devir hareketinde borç yok");
        if (e.getCredit().signum() > 0) {
            LedgerEntry paid = post(e.getCustomer(), LedgerEntry.Type.CARRY, e.getEntryDate(), BigDecimal.ZERO, e.getCredit(), null, e.getNote(), e.getMethod(), null, null);
            paid.setCreatedBy(e.getCreatedBy());
        }
        e.setType(type);
        e.setCredit(BigDecimal.ZERO);
        e.setReference(reference);
        e.setNote(note);
        e.setMethod(null);
        e.setLinkKind(linkKind);
        e.setLinkId(linkId);
        ledger.saveAndFlush(e);
    }

    private static void requireCarry(LedgerEntry e) {
        if (e.getType() != LedgerEntry.Type.CARRY) throw com.derli.common.ApiException.rule("Yalnızca devir hareketi düzeltilebilir");
    }

    /** Müşteriye geri ödenen para: alacağını azaltır (borç yazar). */
    public void refund(Customer c, String method, LocalDate date, BigDecimal amount, String note) {
        post(c, LedgerEntry.Type.REFUND, date, amount, BigDecimal.ZERO, null, note, method);
    }

    /**
     * Bir belgeye bağlı tahsilat ve çekleri başka belgeye taşır. Fatura iptal edilince, faturaya bağlı girilmiş tahsilat
     * faturanın çıktığı işe (servis kaydı ya da satış) bağlanır; iş yeniden faturalanınca yeni faturaya sayılır. Tutarlar değişmez.
     */
    public int relink(String fromKind, Long fromId, String toKind, Long toId) {
        jdbc.sql("update cheque set link_kind = :tk, link_id = :ti where link_kind = :fk and link_id = :fi").param("tk", toKind).param("ti", toId).param("fk", fromKind).param("fi", fromId).update();
        return jdbc.sql("update ledger_entry set link_kind = :tk, link_id = :ti where link_kind = :fk and link_id = :fi and type in ('PAYMENT','PAYMENT_CANCEL','CHEQUE','CHEQUE_RETURN')")
                .param("tk", toKind).param("ti", toId).param("fk", fromKind).param("fi", fromId).update();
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

    private LedgerEntry post(Customer c, LedgerEntry.Type type, LocalDate date, BigDecimal debit, BigDecimal credit, String ref, String note,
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
        return ledger.saveAndFlush(e);
    }
}
