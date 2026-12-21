-- Devir: programa geçmeden önceki cari hareketler (eski borç ve tahsilatlar). Kasa ve bankaya yazılmaz, belgeye bağlı değildir;
-- yalnızca müşterinin bakiyesini ve hesap geçmişini doğru başlatır.
alter table ledger_entry drop constraint ledger_entry_type_check;
alter table ledger_entry add constraint ledger_entry_type_check check (type in ('INVOICE','INVOICE_CANCEL','PAYMENT','CHEQUE','CHEQUE_RETURN','SALE','SALE_CANCEL','SERVICE','SERVICE_CANCEL','PAYMENT_CANCEL','REFUND','CARRY'));
