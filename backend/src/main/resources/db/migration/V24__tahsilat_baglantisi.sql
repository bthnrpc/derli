-- Tahsilat bir belgeye bağlanabilir: fatura, satış ya da servis kaydı. Bağlıysa o belgenin borcunu kapatır,
-- bağlı değilse müşterinin en eski borcundan düşülür. Faturasız tamamlanan satış da müşteriye borç yazar.
alter table ledger_entry add column link_kind varchar(10) check (link_kind in ('INVOICE','SALE','TICKET'));
alter table ledger_entry add column link_id bigint;
alter table ledger_entry add constraint ledger_link_both check ((link_kind is null) = (link_id is null));
create index on ledger_entry (link_kind, link_id) where link_kind is not null;
alter table ledger_entry drop constraint ledger_entry_type_check;
alter table ledger_entry add constraint ledger_entry_type_check check (type in ('INVOICE','INVOICE_CANCEL','PAYMENT','CHEQUE','CHEQUE_RETURN','SALE','SALE_CANCEL'));
-- Daha önce faturasız tamamlanmış satışların borcu
insert into ledger_entry (customer_id, entry_date, type, debit, credit, reference, note, created_by, link_kind, link_id)
select customer_id, order_date, 'SALE', total, 0, no, 'Faturasız satış', created_by, 'SALE', id from sale_order where status = 'DONE';
