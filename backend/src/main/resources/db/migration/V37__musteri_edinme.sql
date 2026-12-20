-- Müşteri edinme şekli: tanım listesidir (Ayarlar > Müşteriler). Her şeklin ne soracağı "davranış"ındadır:
-- REFERRAL referans edeni, STAFF müşteriyi kazandıran personeli sorar; boşsa ek soru yoktur.
alter table definition drop constraint definition_kind_check;
alter table definition add constraint definition_kind_check check (kind in ('PRODUCT_TYPE','UNIT','TICKET_TYPE','PAYMENT_METHOD','CUSTOMER_GROUP','TASK_TYPE','EXPENSE_TYPE','LEAVE_TYPE','DOCUMENT_TYPE','EMPLOYMENT_TYPE','CONTRACT_TYPE','WORKSHOP_STAGE','FAULT_GROUP','KB_TOPIC','CUSTOMER_SOURCE'));
alter table definition drop constraint definition_behavior_check;
alter table definition add constraint definition_behavior_check check (behavior in ('REPAIR','MAINTENANCE','OTHER','ANNUAL','PAID','UNPAID','COMP','REFERRAL','STAFF'));
insert into definition (kind, name, behavior, sort) values ('CUSTOMER_SOURCE', 'Referans', 'REFERRAL', 1), ('CUSTOMER_SOURCE', 'Konum', null, 2),
  ('CUSTOMER_SOURCE', 'Saha satışı', 'STAFF', 3), ('CUSTOMER_SOURCE', 'Telefonla arama', 'STAFF', 4);

alter table customer add column source_id bigint references definition;
-- Referans eden mevcut bir müşteriyse ona bağlanır; değilse yalnızca adı yazılır.
alter table customer add column referrer_id bigint references customer;
alter table customer add column referrer_name varchar(120);
alter table customer add column won_by_id bigint references person;
create index on customer (referrer_id) where referrer_id is not null;
