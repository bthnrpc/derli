-- Bilgi defteri yalnız arıza çözümü değil, her konuda yazı tutar: konu tanım listesidir.
alter table definition drop constraint definition_kind_check;
alter table definition add constraint definition_kind_check check (kind in ('PRODUCT_TYPE','UNIT','TICKET_TYPE','PAYMENT_METHOD','CUSTOMER_GROUP','TASK_TYPE','EXPENSE_TYPE','LEAVE_TYPE','DOCUMENT_TYPE','EMPLOYMENT_TYPE','CONTRACT_TYPE','WORKSHOP_STAGE','FAULT_GROUP','KB_TOPIC'));
insert into definition (kind, name, sort) values ('KB_TOPIC', 'Arıza çözümü', 1), ('KB_TOPIC', 'Kurulum', 2), ('KB_TOPIC', 'Nasıl yapılır', 3), ('KB_TOPIC', 'Genel bilgi', 4);
alter table kb_article add column topic_id bigint references definition;
update kb_article set topic_id = (select id from definition where kind = 'KB_TOPIC' and name = 'Arıza çözümü');
-- Çek ve senede de not düşülür
alter table comment drop constraint comment_entity_check;
alter table comment add constraint comment_entity_check check (entity in ('TASK','TICKET','SALE','INVOICE','CUSTOMER','CONTRACT','PURCHASE','DEVICE','CHEQUE'));
