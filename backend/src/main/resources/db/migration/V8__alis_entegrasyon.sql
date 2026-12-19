alter table definition drop constraint definition_kind_check;
alter table definition add constraint definition_kind_check check (kind in ('PRODUCT_TYPE','UNIT','TICKET_TYPE','PAYMENT_METHOD','CUSTOMER_GROUP','TASK_TYPE','EXPENSE_TYPE'));
insert into definition (kind, name, sort) values ('EXPENSE_TYPE', 'Kira', 1), ('EXPENSE_TYPE', 'Yakıt ve yol', 2), ('EXPENSE_TYPE', 'Telefon ve internet', 3), ('EXPENSE_TYPE', 'Diğer gider', 4);

create table supplier (
  id bigint generated always as identity primary key,
  title varchar(200) not null,
  tax_no varchar(11),
  tax_office varchar(80),
  phone varchar(40),
  email varchar(120),
  city varchar(60),
  address varchar(500),
  note varchar(1000),
  payment_days int not null default 30 check (payment_days between 0 and 365),
  accounting_code varchar(40),
  active boolean not null default true
);
-- Alış faturası. Kaydedildiği anda stoğa ve tedarikçi hesabına işler; düzeltme iptal edip yeniden girerek yapılır.
create table purchase (
  id bigint generated always as identity primary key,
  no varchar(60) not null,
  supplier_id bigint not null references supplier,
  status varchar(10) not null default 'POSTED' check (status in ('POSTED','CANCELLED')),
  doc_date date not null,
  due_date date not null,
  net numeric(15,2) not null,
  vat numeric(15,2) not null,
  total numeric(15,2) not null,
  note varchar(500),
  created_at timestamptz not null default now(),
  created_by varchar(120) not null
);
create unique index purchase_once on purchase (supplier_id, no) where status = 'POSTED';
-- Ürünlü satır stoğa girer, gider türü olan satır giderdir
create table purchase_line (
  id bigint generated always as identity primary key,
  purchase_id bigint not null references purchase,
  product_id bigint references product,
  expense_type_id bigint references definition,
  description varchar(300) not null,
  qty numeric(15,3) not null check (qty > 0),
  unit varchar(80) not null,
  unit_price numeric(15,4) not null check (unit_price >= 0),
  vat_rate int not null check (vat_rate between 0 and 100),
  net numeric(15,2) not null,
  check ((product_id is null) <> (expense_type_id is null))
);
create index on purchase_line (purchase_id);
-- credit: tedarikçiye borçlandığımız, debit: ödediğimiz
create table supplier_entry (
  id bigint generated always as identity primary key,
  supplier_id bigint not null references supplier,
  entry_date date not null,
  type varchar(20) not null check (type in ('PURCHASE','PURCHASE_CANCEL','PAYMENT')),
  method varchar(80),
  debit numeric(15,2) not null default 0 check (debit >= 0),
  credit numeric(15,2) not null default 0 check (credit >= 0),
  reference varchar(60),
  note varchar(500),
  created_by varchar(120) not null
);
create index on supplier_entry (supplier_id);

-- Muhasebe programındaki kodlar
alter table customer add column accounting_code varchar(40);
alter table product add column accounting_code varchar(40);
alter table customer add column district varchar(60);

-- Firma bilgileri ve e-Fatura
alter table app_settings add column tax_no varchar(11) not null default '', add column tax_office varchar(80) not null default '', add column address varchar(500) not null default '',
  add column district varchar(60) not null default '', add column city varchar(60) not null default '', add column phone varchar(40) not null default '', add column email varchar(120) not null default '',
  add column einvoice_prefix varchar(3) not null default 'DRL', add column service_accounting_code varchar(40) not null default '';

-- Faturanın GİB tarafı; resmî numara ilk hazırlamada verilir ve değişmez
create table einvoice (
  invoice_id bigint primary key references invoice,
  uuid uuid not null unique,
  official_no varchar(16) not null unique,
  profile varchar(20) not null check (profile in ('TEMELFATURA','EARSIVFATURA')),
  alias varchar(200),
  status varchar(20) not null check (status in ('READY','SENDING','SENT','ACCEPTED','FAILED')),
  message varchar(1000),
  sent_at timestamptz
);
