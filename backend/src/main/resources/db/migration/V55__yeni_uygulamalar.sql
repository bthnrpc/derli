-- Yeni uygulamalar (24 Aralık 2026): fırsat takibi, abonelik, kiralama, satış noktası, yardım masası.
-- Hepsi kendi tablosunda durur; para satıştan, stok StockService'ten, cari LedgerService'ten yürür.

alter table definition drop constraint definition_kind_check;
alter table definition add constraint definition_kind_check check (kind in ('PRODUCT_TYPE','UNIT','TICKET_TYPE','PAYMENT_METHOD','CUSTOMER_GROUP','TASK_TYPE','EXPENSE_TYPE','LEAVE_TYPE',
  'DOCUMENT_TYPE','EMPLOYMENT_TYPE','CONTRACT_TYPE','WORKSHOP_STAGE','FAULT_GROUP','KB_TOPIC','CUSTOMER_SOURCE','REQUEST_TYPE','LEAD_STAGE','LEAD_LOST_REASON','HELP_TYPE'));

-- ---- Fırsat takibi: aşamalar ve kaybetme nedenleri tanım listesidir (firma değiştirir)
insert into definition (kind, name, sort, active) values
  ('LEAD_STAGE', 'Yeni', 1, true), ('LEAD_STAGE', 'Görüşülüyor', 2, true), ('LEAD_STAGE', 'Teklif verildi', 3, true), ('LEAD_STAGE', 'Pazarlık', 4, true),
  ('LEAD_LOST_REASON', 'Fiyat yüksek bulundu', 1, true), ('LEAD_LOST_REASON', 'Rakip tercih edildi', 2, true), ('LEAD_LOST_REASON', 'İhtiyaç kalmadı', 3, true), ('LEAD_LOST_REASON', 'Ulaşılamadı', 4, true);

create table lead (
  id bigint generated always as identity primary key,
  no varchar(20) not null unique,
  title varchar(200) not null,
  customer_id bigint references customer,
  company_name varchar(200),
  contact_name varchar(120),
  phone varchar(40),
  email varchar(160),
  source_id bigint references definition,
  stage_id bigint not null references definition,
  status varchar(10) not null default 'OPEN' check (status in ('OPEN','WON','LOST')),
  expected_amount numeric(14,2),
  probability int not null default 50 check (probability between 0 and 100),
  expected_close date,
  owner_user_id bigint references app_user,
  lost_reason_id bigint references definition,
  note text,
  sale_id bigint references sale_order,
  created_at timestamptz not null default now(),
  closed_at timestamptz,
  search text generated always as (tr_norm(no || ' ' || title || ' ' || coalesce(company_name, '') || ' ' || coalesce(contact_name, '') || ' ' || coalesce(phone, ''))) stored
);
create index on lead (status, stage_id);
create index on lead (customer_id);

-- ---- Abonelik: düzenli aralıkla faturalanan iş. Kiralama da faturasını abonelikle keser (kind = RENTAL).
create table subscription (
  id bigint generated always as identity primary key,
  no varchar(20) not null unique,
  kind varchar(10) not null default 'PLAIN' check (kind in ('PLAIN','RENTAL')),
  customer_id bigint not null references customer,
  site_id bigint references customer_site,
  title varchar(200) not null,
  period_months int not null check (period_months between 1 and 60),
  start_day date not null,
  next_day date not null,
  end_day date,
  status varchar(10) not null default 'ACTIVE' check (status in ('ACTIVE','PAUSED','ENDED')),
  end_reason varchar(300),
  note text,
  created_at timestamptz not null default now(),
  search text generated always as (tr_norm(no || ' ' || title)) stored
);
create index on subscription (status, next_day);
create index on subscription (customer_id);
create table subscription_line (
  id bigint generated always as identity primary key,
  subscription_id bigint not null references subscription on delete cascade,
  product_id bigint references product,
  description varchar(300) not null,
  qty numeric(12,3) not null check (qty > 0),
  unit varchar(20) not null,
  unit_price numeric(15,4) not null check (unit_price >= 0),
  vat_rate int not null
);
create index on subscription_line (subscription_id);
-- Faturalanan her dönem bir satış üretir; satış iptal edilirse dönem yeniden faturalanabilir
create table subscription_period (
  id bigint generated always as identity primary key,
  subscription_id bigint not null references subscription on delete cascade,
  from_day date not null,
  to_day date not null,
  sale_id bigint not null references sale_order,
  created_at timestamptz not null default now()
);
create index on subscription_period (subscription_id);
create index on subscription_period (sale_id);

-- ---- Kiralama: stoktaki ürün müşteriye verilir, dönünce stoğa geri girer; kirası abonelikle faturalanır
create table rental (
  id bigint generated always as identity primary key,
  no varchar(20) not null unique,
  customer_id bigint not null references customer,
  product_id bigint not null references product,
  qty numeric(12,3) not null default 1 check (qty > 0),
  serial_no varchar(120),
  start_day date not null,
  due_day date,
  returned_on date,
  period_months int not null,
  price numeric(15,4) not null check (price >= 0),
  vat_rate int not null,
  deposit numeric(14,2),
  unit_cost numeric(15,4) not null default 0,
  moved_stock boolean not null default false,
  status varchar(10) not null default 'OUT' check (status in ('OUT','RETURNED')),
  subscription_id bigint references subscription,
  return_note varchar(300),
  note text,
  created_at timestamptz not null default now(),
  search text generated always as (tr_norm(no || ' ' || coalesce(serial_no, ''))) stored
);
create index on rental (status, due_day);
create index on rental (customer_id);
create index on rental (product_id);

-- ---- Satış noktası: hızlı satış ve anında tahsilat. Satışın kendisi sale_order'dadır; burada kim, hangi yöntemle aldı durur (gün sonu).
create table pos_sale (
  id bigint generated always as identity primary key,
  sale_id bigint not null references sale_order,
  invoice_id bigint references invoice,
  method_id bigint not null references definition,
  amount numeric(14,2) not null,
  user_id bigint not null references app_user,
  branch_id bigint,
  sold_at timestamptz not null default now()
);
create index on pos_sale (sold_at);
create index on pos_sale (sale_id);
alter table app_settings add column pos_customer_id bigint references customer;

-- ---- Yardım masası: müşterinin sorusu ve isteği; konu türü tanım listesidir
insert into definition (kind, name, sort, active) values ('HELP_TYPE', 'Soru', 1, true), ('HELP_TYPE', 'Şikayet', 2, true), ('HELP_TYPE', 'İstek', 3, true);
create table help_request (
  id bigint generated always as identity primary key,
  no varchar(20) not null unique,
  token varchar(40) not null unique,
  subject varchar(200) not null,
  customer_id bigint references customer,
  contact_name varchar(120),
  email varchar(160),
  phone varchar(40),
  type_id bigint references definition,
  priority varchar(10) not null default 'NORMAL' check (priority in ('LOW','NORMAL','HIGH')),
  status varchar(10) not null default 'OPEN' check (status in ('OPEN','WAITING','SOLVED','CANCELLED')),
  assignee_user_id bigint references app_user,
  from_form boolean not null default false,
  due_at timestamptz,
  first_reply_at timestamptz,
  closed_at timestamptz,
  created_at timestamptz not null default now(),
  search text generated always as (tr_norm(no || ' ' || subject || ' ' || coalesce(contact_name, '') || ' ' || coalesce(email, '') || ' ' || coalesce(phone, ''))) stored
);
create index on help_request (status, due_at);
create index on help_request (customer_id);
create table help_message (
  id bigint generated always as identity primary key,
  request_id bigint not null references help_request on delete cascade,
  from_customer boolean not null,
  author varchar(120) not null,
  body text not null,
  created_at timestamptz not null default now()
);
create index on help_message (request_id, id);
alter table app_settings add column help_sla_hours int not null default 24;
alter table app_settings add column help_public boolean not null default false;

-- Not, geçmiş ve dosya: yeni kayıtlar ortak kayıt panelini kullanır
alter table comment drop constraint comment_entity_check;
alter table comment add constraint comment_entity_check check (entity in ('TASK','TICKET','SALE','INVOICE','CUSTOMER','CONTRACT','PURCHASE','DEVICE','CHEQUE','PAYMENT','REQUEST','ASSET','BUDGET','LEAD','SUB','RENTAL','HELP'));
alter table attachment drop constraint attachment_entity_check;
alter table attachment add constraint attachment_entity_check check (entity in ('TASK','TICKET','PURCHASE','PERSON','PROJECT','CUSTOMER','PAYMENT','REQUEST','ASSET','LEAD','HELP'));
