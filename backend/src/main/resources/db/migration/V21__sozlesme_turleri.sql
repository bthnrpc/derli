-- Sözleşme türleri firmaya göre tanımlanır (bakım, kopya başı, kiralama...) ve her türe kendi alanları eklenebilir.
-- Kopya ve sayaç alanları sabit kalır: aylık faturayı onlar hesaplar; tür ve ek alanlar firmanın kendi bilgisidir.
alter table definition drop constraint definition_kind_check;
alter table definition add constraint definition_kind_check check (kind in ('PRODUCT_TYPE','UNIT','TICKET_TYPE','PAYMENT_METHOD','CUSTOMER_GROUP','TASK_TYPE','EXPENSE_TYPE','LEAVE_TYPE','DOCUMENT_TYPE','EMPLOYMENT_TYPE','CONTRACT_TYPE'));
insert into definition (kind, name, sort) values ('CONTRACT_TYPE', 'Kopya başı', 1), ('CONTRACT_TYPE', 'Bakım', 2), ('CONTRACT_TYPE', 'Kiralama', 3);
alter table contract add column type_id bigint references definition;
update contract set type_id = (select id from definition where kind = 'CONTRACT_TYPE' and name = 'Kopya başı');
alter table custom_field drop constraint custom_field_entity_check;
alter table custom_field add constraint custom_field_entity_check check (entity in ('TASK','PROJECT','TICKET','CUSTOMER','DEVICE','PERSON','CONTRACT'));
