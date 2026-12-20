-- Servis kaydı faturasız kapatılabilir: KDV'siz tutar müşteriye borç yazılır, kayıt fatura bekleyenlerden çıkar.
alter table ticket add column closed_unbilled boolean not null default false;
alter table ticket add column unbilled_amount numeric(15,2);
alter table ticket add column unbilled_on date;

-- SERVICE: faturasız kapatılan servisin borcu. PAYMENT_CANCEL: yanlış girilen tahsilatın ters kaydı. REFUND: müşteriye para iadesi.
alter table ledger_entry drop constraint ledger_entry_type_check;
alter table ledger_entry add constraint ledger_entry_type_check check (type in ('INVOICE','INVOICE_CANCEL','PAYMENT','CHEQUE','CHEQUE_RETURN','SALE','SALE_CANCEL','SERVICE','SERVICE_CANCEL','PAYMENT_CANCEL','REFUND'));

-- Faturasız işte KDV olmaz (kullanıcı kararı, 20 Aralık 2026). Daha önce KDV dahil borç yazılmış faturasız satışların
-- KDV'si ters kayıtla geri alınır; hareket silinmez.
insert into ledger_entry (customer_id, entry_date, type, debit, credit, reference, note, created_by)
select customer_id, current_date, 'SALE_CANCEL', 0, vat, no, 'Faturasız işte KDV kaldırıldı', 'sistem' from sale_order where status = 'DONE' and vat > 0;
