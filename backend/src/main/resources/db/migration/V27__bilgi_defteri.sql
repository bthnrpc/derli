-- Bilgi defteri: arıza grupları (tanım listesi), servis kaydının arıza grubu ve çözüm yazıları.
alter table definition drop constraint definition_kind_check;
alter table definition add constraint definition_kind_check check (kind in ('PRODUCT_TYPE','UNIT','TICKET_TYPE','PAYMENT_METHOD','CUSTOMER_GROUP','TASK_TYPE','EXPENSE_TYPE','LEAVE_TYPE','DOCUMENT_TYPE','EMPLOYMENT_TYPE','CONTRACT_TYPE','WORKSHOP_STAGE','FAULT_GROUP'));
insert into definition (kind, name, sort) values ('FAULT_GROUP', 'Kağıt sıkışması', 1), ('FAULT_GROUP', 'Baskı kalitesi', 2), ('FAULT_GROUP', 'Tarayıcı', 3), ('FAULT_GROUP', 'Ağ ve bağlantı', 4),
  ('FAULT_GROUP', 'Sarf malzeme', 5), ('FAULT_GROUP', 'Mekanik', 6), ('FAULT_GROUP', 'Elektrik ve kart', 7), ('FAULT_GROUP', 'Yazılım ve ayar', 8);
alter table ticket add column fault_group_id bigint references definition;
create table kb_article (
  id bigint generated always as identity primary key,
  title varchar(200) not null,
  body varchar(20000) not null,
  fault_group_id bigint references definition,
  device_model varchar(200),
  tags varchar(400) not null default '',
  created_by varchar(120) not null,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
-- Çözümün işe yaradığı servis kayıtları
create table kb_link (
  article_id bigint not null references kb_article on delete cascade,
  ticket_id bigint not null references ticket,
  primary key (article_id, ticket_id)
);
create index on kb_link (ticket_id);
-- Cihaz kartına da not düşülebilir
alter table comment drop constraint comment_entity_check;
alter table comment add constraint comment_entity_check check (entity in ('TASK','TICKET','SALE','INVOICE','CUSTOMER','CONTRACT','PURCHASE','DEVICE'));
