-- Tahsilatın kendi sayfası olur: gönderen hesap (IBAN) ayrı tutulur, dekont eklenir, not düşülür.
-- Yanlış girilen tahsilat silinmez; ters kayıtla iptal edilir (reversal_of iptal edilen tahsilatı gösterir).
alter table ledger_entry add column sender_account varchar(160);
alter table ledger_entry add column money_entry_id bigint references money_entry;
alter table ledger_entry add column reversal_of bigint references ledger_entry;
create unique index ledger_reversal_once on ledger_entry (reversal_of) where reversal_of is not null;

alter table comment drop constraint comment_entity_check;
alter table comment add constraint comment_entity_check check (entity in ('TASK','TICKET','SALE','INVOICE','CUSTOMER','CONTRACT','PURCHASE','DEVICE','CHEQUE','PAYMENT'));
alter table attachment drop constraint attachment_entity_check;
alter table attachment add constraint attachment_entity_check check (entity in ('TASK','TICKET','PURCHASE','PERSON','PROJECT','CUSTOMER','PAYMENT'));
