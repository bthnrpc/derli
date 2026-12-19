alter table definition drop constraint definition_kind_check;
alter table definition add constraint definition_kind_check check (kind in ('PRODUCT_TYPE','UNIT','TICKET_TYPE','PAYMENT_METHOD','CUSTOMER_GROUP','TASK_TYPE','EXPENSE_TYPE','LEAVE_TYPE','DOCUMENT_TYPE','EMPLOYMENT_TYPE'));
alter table definition drop constraint definition_behavior_check;
alter table definition add constraint definition_behavior_check check (behavior in ('REPAIR','MAINTENANCE','OTHER','ANNUAL','PAID','UNPAID','COMP'));
-- COMP: fazla mesai karşılığı izin, mesai bakiyesinden düşer
insert into definition (kind, name, behavior, sort) values ('LEAVE_TYPE', 'Mesai karşılığı izin', 'COMP', 5);
insert into definition (kind, name, sort) values
  ('EMPLOYMENT_TYPE', 'Tam zamanlı', 1), ('EMPLOYMENT_TYPE', 'Yarı zamanlı', 2), ('EMPLOYMENT_TYPE', 'Stajyer', 3), ('EMPLOYMENT_TYPE', 'Dışarıdan', 4),
  ('DOCUMENT_TYPE', 'İş sözleşmesi', 1), ('DOCUMENT_TYPE', 'Sürücü belgesi', 2), ('DOCUMENT_TYPE', 'İSG eğitimi', 3), ('DOCUMENT_TYPE', 'Sağlık raporu', 4);

-- Organizasyon
create table department (
  id bigint generated always as identity primary key,
  name varchar(120) not null unique,
  parent_id bigint references department,
  manager_id bigint references person
);
alter table person add column department_id bigint references department, add column employment_type_id bigint references definition,
  add column emergency_name varchar(120), add column emergency_phone varchar(40);

-- Özlük belgeleri; dosyası attachment tablosunda (PERSON)
create table person_document (
  id bigint generated always as identity primary key,
  person_id bigint not null references person,
  type_id bigint not null references definition,
  number varchar(80),
  valid_until date,
  note varchar(300)
);
create index on person_document (person_id);
create table person_asset (
  id bigint generated always as identity primary key,
  person_id bigint not null references person,
  name varchar(200) not null,
  serial_no varchar(80),
  given_on date not null,
  returned_on date,
  note varchar(300),
  check (returned_on is null or returned_on >= given_on)
);
create index on person_asset (person_id);

-- Ay kapanışında fazla mesainin ücret mi izin mi olacağı. Kapanan ayın saatleri değiştirilemez.
create table overtime_settlement (
  person_id bigint not null references person,
  month varchar(7) not null,
  mode varchar(10) not null check (mode in ('PAY','LEAVE')),
  hours numeric(8,2) not null,
  decided_by varchar(120) not null,
  decided_at timestamptz not null default now(),
  primary key (person_id, month)
);
alter table app_settings add column overtime_mode varchar(10) not null default 'PAY' check (overtime_mode in ('PAY','LEAVE')),
  add column document_notice_days int not null default 30 check (document_notice_days between 0 and 365),
  add column uncollected_days int not null default 15 check (uncollected_days between 0 and 365),
  add column workshop_terms varchar(2000) not null default '';

-- Finans: kasa ve banka. Hareket silinmez, ters kayıt atılır.
create table money_account (
  id bigint generated always as identity primary key,
  name varchar(120) not null unique,
  kind varchar(10) not null check (kind in ('CASH','BANK')),
  iban varchar(40),
  active boolean not null default true
);
insert into money_account (name, kind) values ('Kasa', 'CASH'), ('Banka', 'BANK');
alter table definition add column account_id bigint references money_account;
update definition d set account_id = a.id from money_account a where d.kind = 'PAYMENT_METHOD' and a.kind = case when d.name = 'Nakit' then 'CASH' else 'BANK' end;
create table money_entry (
  id bigint generated always as identity primary key,
  account_id bigint not null references money_account,
  entry_date date not null,
  amount numeric(15,2) not null check (amount <> 0),
  kind varchar(12) not null check (kind in ('OPENING','CUSTOMER','SUPPLIER','CHEQUE','MANUAL','TRANSFER')),
  title varchar(300) not null,
  reversal_of bigint unique references money_entry,
  created_by varchar(120) not null,
  created_at timestamptz not null default now()
);
create index on money_entry (account_id, entry_date);
insert into money_entry (account_id, entry_date, amount, kind, title, created_by)
  select coalesce(d.account_id, (select id from money_account where kind = 'BANK')), l.entry_date, l.credit, 'CUSTOMER', c.title, l.created_by
  from ledger_entry l join customer c on c.id = l.customer_id left join definition d on d.kind = 'PAYMENT_METHOD' and d.name = l.method where l.type = 'PAYMENT' and l.credit > 0;
insert into money_entry (account_id, entry_date, amount, kind, title, created_by)
  select coalesce(d.account_id, (select id from money_account where kind = 'BANK')), e.entry_date, -e.debit, 'SUPPLIER', s.title, e.created_by
  from supplier_entry e join supplier s on s.id = e.supplier_id left join definition d on d.kind = 'PAYMENT_METHOD' and d.name = e.method where e.type = 'PAYMENT' and e.debit > 0;

-- Atölye: cihaz müşterinin yerinde değil bizde onarılıyorsa. custody: cihaz şu an kimde
alter table ticket add column place varchar(10) not null default 'ON_SITE' check (place in ('ON_SITE','CARRY_IN','PICKUP')),
  add column custody varchar(10) not null default 'CUSTOMER' check (custody in ('CUSTOMER','WORKSHOP','EXTERNAL','DELIVERED')),
  add column item_name varchar(200), add column accessories varchar(500), add column condition_note varchar(1000), add column shelf varchar(60),
  add column promised_on date, add column received_at timestamptz, add column delivered_at timestamptz, add column delivered_to varchar(120),
  add column loaner varchar(200), add column loaner_returned boolean not null default false,
  add column quote_status varchar(10) not null default 'NONE' check (quote_status in ('NONE','WAITING','APPROVED','REJECTED')),
  add column quote_amount numeric(15,2) check (quote_amount >= 0), add column quote_note varchar(1000);

-- Proje şablonu: durum akışı, kullanılacak iş türleri ve hazır işler
create table project_template (
  id bigint generated always as identity primary key,
  name varchar(120) not null unique,
  description varchar(500),
  is_default boolean not null default false,
  active boolean not null default true,
  data jsonb not null
);
create unique index project_template_default on project_template (is_default) where is_default;
alter table project add column type_ids jsonb not null default '[]';
insert into project_template (name, description, is_default, data) values
 ('Boş proje', 'Yalnızca durum akışı, iş yok', true, '{"statuses":[{"name":"Yapılacak","category":"TODO"},{"name":"Sürüyor","category":"DOING"},{"name":"Kontrol","category":"DOING"},{"name":"Bitti","category":"DONE"}],"typeIds":[],"tasks":[]}'),
 ('Yazılım projesi', 'Analizden yayına', false, '{"statuses":[{"name":"Yapılacak","category":"TODO"},{"name":"Geliştiriliyor","category":"DOING"},{"name":"İncelemede","category":"DOING"},{"name":"Testte","category":"DOING"},{"name":"Bitti","category":"DONE"}],"typeIds":[],"tasks":[
   {"key":"a","title":"İhtiyaç analizi","role":"Analist","startDay":0,"days":5,"effort":5,"priority":"HIGH","after":[],"labels":[]},
   {"key":"b","title":"Ekran tasarımı","role":"Tasarımcı","startDay":5,"days":5,"effort":5,"priority":"NORMAL","after":["a"],"labels":[]},
   {"key":"c","title":"Geliştirme","role":"Yazılımcı","startDay":10,"days":15,"effort":15,"priority":"NORMAL","after":["b"],"labels":[]},
   {"key":"d","title":"Test","role":"Test uzmanı","startDay":25,"days":5,"effort":5,"priority":"NORMAL","after":["c"],"labels":[]},
   {"key":"e","title":"Eğitim ve yayına alma","role":"Analist","startDay":30,"days":2,"effort":2,"priority":"HIGH","after":["d"],"labels":[]}]}'),
 ('Cihaz kurulumu', 'Keşiften eğitime, yeni müşteri kurulumu', false, '{"statuses":[{"name":"Yapılacak","category":"TODO"},{"name":"Sürüyor","category":"DOING"},{"name":"Müşteri onayında","category":"DOING"},{"name":"Bitti","category":"DONE"}],"typeIds":[],"tasks":[
   {"key":"a","title":"Yerinde keşif","role":"Saha teknisyeni","startDay":0,"days":1,"effort":1,"priority":"NORMAL","after":[],"labels":[]},
   {"key":"b","title":"Cihazların hazırlanması","role":"Atölye","startDay":1,"days":2,"effort":2,"priority":"NORMAL","after":["a"],"labels":[]},
   {"key":"c","title":"Teslimat ve kurulum","role":"Saha teknisyeni","startDay":3,"days":1,"effort":1,"priority":"HIGH","after":["b"],"labels":[]},
   {"key":"d","title":"Kullanıcı eğitimi","role":"Saha teknisyeni","startDay":4,"days":1,"effort":0.5,"priority":"NORMAL","after":["c"],"labels":[]},
   {"key":"e","title":"Teslim tutanağı ve fatura","role":"Ofis","startDay":4,"days":1,"effort":0.5,"priority":"NORMAL","after":["c"],"labels":[]}]}'),
 ('Mimari proje', 'Ön çalışmadan ruhsata', false, '{"statuses":[{"name":"Yapılacak","category":"TODO"},{"name":"Çiziliyor","category":"DOING"},{"name":"İşveren onayında","category":"DOING"},{"name":"Bitti","category":"DONE"}],"typeIds":[],"tasks":[
   {"key":"a","title":"İhtiyaç programı ve arsa verileri","role":"Mimar","startDay":0,"days":5,"effort":4,"priority":"HIGH","after":[],"labels":[]},
   {"key":"b","title":"Konsept proje","role":"Mimar","startDay":5,"days":10,"effort":10,"priority":"NORMAL","after":["a"],"labels":[]},
   {"key":"c","title":"Mimari uygulama projesi","role":"Mimar","startDay":15,"days":20,"effort":25,"priority":"NORMAL","after":["b"],"labels":[]},
   {"key":"d","title":"Statik proje","role":"İnşaat mühendisi","startDay":15,"days":15,"effort":12,"priority":"NORMAL","after":["b"],"labels":[]},
   {"key":"e","title":"Mekanik proje","role":"Makine mühendisi","startDay":20,"days":15,"effort":10,"priority":"NORMAL","after":["b"],"labels":[]},
   {"key":"f","title":"Elektrik projesi","role":"Elektrik mühendisi","startDay":20,"days":15,"effort":10,"priority":"NORMAL","after":["b"],"labels":[]},
   {"key":"g","title":"Ruhsat dosyası","role":"Mimar","startDay":35,"days":5,"effort":4,"priority":"HIGH","after":["c","d","e","f"],"labels":[]}]}');

-- Özel alanlar: her firma ve sektör kendi bilgisini ekler, programa kod yazılmaz
create table custom_field (
  id bigint generated always as identity primary key,
  entity varchar(10) not null check (entity in ('TASK','PROJECT','TICKET','CUSTOMER','DEVICE','PERSON')),
  name varchar(80) not null,
  kind varchar(10) not null check (kind in ('TEXT','NUMBER','DATE','CHOICE','CHECK')),
  choices jsonb not null default '[]',
  type_ids jsonb not null default '[]',
  required boolean not null default false,
  sort int not null default 0,
  active boolean not null default true,
  unique (entity, name)
);
create table custom_value (
  field_id bigint not null references custom_field on delete cascade,
  entity_id bigint not null,
  value varchar(2000) not null,
  primary key (field_id, entity_id)
);

alter table attachment drop constraint attachment_entity_check;
alter table attachment add constraint attachment_entity_check check (entity in ('TASK','TICKET','PURCHASE','PERSON','PROJECT','CUSTOMER'));

-- Entegratörün verdiği belge numarası; durum sorgusu bununla yapılır
alter table einvoice add column remote_id varchar(80);

-- Muhasebe programına doğrudan gönderilen kayıtlar; aynı kayıt iki kez gitmez
create table accounting_push (
  target varchar(20) not null,
  kind varchar(12) not null check (kind in ('CUSTOMER','INVOICE')),
  record_id bigint not null,
  status varchar(10) not null check (status in ('SENDING','SENT','FAILED')),
  message varchar(1000),
  at timestamptz not null default now(),
  primary key (target, kind, record_id)
);
