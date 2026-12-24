package com.derli.customer;

import com.derli.common.BaseEntity;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
public class LedgerEntry extends BaseEntity {
    public enum Type {
        INVOICE, INVOICE_CANCEL, PAYMENT, CHEQUE, CHEQUE_RETURN, SALE, SALE_CANCEL,
        /** Cari servis olarak kapatılan servis kaydının borcu ve geri alınması. */
        SERVICE, SERVICE_CANCEL,
        /** Yanlış girilen tahsilatın ters kaydı; müşteriye geri ödenen para. */
        PAYMENT_CANCEL, REFUND,
        /** Devir: programdan önceki dönemden gelen borç ya da tahsilat; kasaya yazılmaz. */
        CARRY,
        /** İade ve fiyat farkı faturası: müşteriye alacak yazar, bağlı olduğu faturayı kapatır. */
        INVOICE_RETURN, INVOICE_RETURN_CANCEL
    }

    @ManyToOne(fetch = FetchType.LAZY)
    private Customer customer;
    private LocalDate entryDate;
    @Enumerated(EnumType.STRING)
    private Type type;
    private BigDecimal debit = BigDecimal.ZERO;
    private BigDecimal credit = BigDecimal.ZERO;
    /** Tahsilatta ödeme yönteminin o günkü adı. */
    private String method;
    private String reference;
    private String note;
    private String createdBy;
    /** Kaydın bağlı olduğu belge: INVOICE, SALE ya da TICKET ve onun numarası. Tahsilatta isteğe bağlıdır. */
    private String linkKind;
    private Long linkId;
    /** Tahsilatta paranın geldiği hesap (banka, IBAN); yalnızca bilgidir. */
    private String senderAccount;
    /** Tahsilatın kasa ya da bankadaki karşılığı; iptalde o hareket ters çevrilir. */
    private Long moneyEntryId;
    /** Bu kayıt bir tahsilatın iptaliyse, iptal edilen tahsilat. */
    private Long reversalOf;
}
