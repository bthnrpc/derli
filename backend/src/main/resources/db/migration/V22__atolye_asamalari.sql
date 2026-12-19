-- Atölye aşamaları firmaya göre tanımlanır. Cihazın nerede olduğu (müşteride, atölyede, dış serviste, teslim edildi) sabittir,
-- çünkü teslim ve fatura kuralları ona bağlıdır; aşama, atölyedeki cihazın firmaya özgü iş adımıdır.
alter table definition drop constraint definition_kind_check;
alter table definition add constraint definition_kind_check check (kind in ('PRODUCT_TYPE','UNIT','TICKET_TYPE','PAYMENT_METHOD','CUSTOMER_GROUP','TASK_TYPE','EXPENSE_TYPE','LEAVE_TYPE','DOCUMENT_TYPE','EMPLOYMENT_TYPE','CONTRACT_TYPE','WORKSHOP_STAGE'));
insert into definition (kind, name, sort) values ('WORKSHOP_STAGE', 'Sırada', 1), ('WORKSHOP_STAGE', 'Arıza tespiti', 2), ('WORKSHOP_STAGE', 'Onarımda', 3), ('WORKSHOP_STAGE', 'Test', 4);
alter table ticket add column stage_id bigint references definition;

-- Fatura kesilmeyecek satış "tamamlandı" olarak kapatılır; fatura bekleyenler listesine girmez. Stoktan düşmekle ilgisi yoktur.
alter table sale_order drop constraint sale_order_status_check;
alter table sale_order add constraint sale_order_status_check check (status in ('QUOTE','CONFIRMED','DONE','CANCELLED'));
