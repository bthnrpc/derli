-- Uygulama içi özellik: bir uygulamanın açılıp kapatılabilen parçası (fiyat listesi, sevk irsaliyesi gibi). Satırı olmayan özellik kapalıdır;
-- firma Mağaza'dan açar. Uygulama (modül) seçiminden ayrıdır: özellik, sahibi olan uygulama açıkken anlam taşır.
create table feature_choice (
  key varchar(40) primary key,
  open boolean not null
);

-- İade ve fiyat farkı faturası: kesilmiş faturanın bir kısmı ya da tamamı geri alınır. Ayrı tabloda durur; fatura tablosunu okuyan hiçbir
-- hesap (açık borç, vade, gelir) iadeyi borç sanmaz. Cariye alacak yazar ve bağlı olduğu faturayı kapatır.
create table invoice_return (
  id bigint generated always as identity primary key,
  no varchar(20) not null unique,
  invoice_id bigint not null references invoice(id),
  customer_id bigint not null references customer(id),
  return_date date not null,
  reason varchar(300),
  restock boolean not null default false,
  net numeric(15,2) not null,
  vat numeric(15,2) not null,
  total numeric(15,2) not null,
  status varchar(10) not null default 'ISSUED' check (status in ('ISSUED','CANCELLED')),
  created_by varchar(120) not null,
  created_at timestamptz not null default now()
);
create index on invoice_return (invoice_id);
create index on invoice_return (customer_id);
create table invoice_return_line (
  id bigint generated always as identity primary key,
  return_id bigint not null references invoice_return(id) on delete cascade,
  invoice_line_id bigint not null references invoice_line(id),
  description varchar(300) not null,
  qty numeric(15,3) not null check (qty > 0),
  unit varchar(20) not null,
  unit_price numeric(15,4) not null,
  vat_rate int not null,
  net numeric(15,2) not null
);
create index on invoice_return_line (invoice_line_id);

alter table ledger_entry alter column type type varchar(30);
alter table ledger_entry drop constraint ledger_entry_type_check;
alter table ledger_entry add constraint ledger_entry_type_check check (type in ('INVOICE','INVOICE_CANCEL','PAYMENT','CHEQUE','CHEQUE_RETURN','SALE','SALE_CANCEL',
  'SERVICE','SERVICE_CANCEL','PAYMENT_CANCEL','REFUND','CARRY','INVOICE_RETURN','INVOICE_RETURN_CANCEL'));

-- Tedarikçiye iade: alış faturasının bir kısmı geri gönderilir; tedarikçi borcu azalır, stoğa giren ürün stoktan çıkar.
create table purchase_return (
  id bigint generated always as identity primary key,
  no varchar(20) not null unique,
  purchase_id bigint not null references purchase(id),
  supplier_id bigint not null references supplier(id),
  return_date date not null,
  reason varchar(300),
  net numeric(15,2) not null,
  vat numeric(15,2) not null,
  total numeric(15,2) not null,
  status varchar(10) not null default 'ISSUED' check (status in ('ISSUED','CANCELLED')),
  created_by varchar(120) not null,
  created_at timestamptz not null default now()
);
create index on purchase_return (purchase_id);
create table purchase_return_line (
  id bigint generated always as identity primary key,
  return_id bigint not null references purchase_return(id) on delete cascade,
  purchase_line_id bigint not null references purchase_line(id),
  description varchar(300) not null,
  qty numeric(15,3) not null check (qty > 0),
  unit varchar(20) not null,
  unit_price numeric(15,4) not null,
  vat_rate int not null,
  net numeric(15,2) not null
);
create index on purchase_return_line (purchase_line_id);
alter table supplier_entry alter column type type varchar(30);
alter table supplier_entry drop constraint supplier_entry_type_check;
alter table supplier_entry add constraint supplier_entry_type_check check (type in ('PURCHASE','PURCHASE_CANCEL','PAYMENT','PURCHASE_RETURN','PURCHASE_RETURN_CANCEL'));

-- Fiyat listesi (Satış uygulamasının özelliği): müşteriye bağlanır; kural ürüne, ürün türüne ya da bütün ürünlere uygulanır,
-- en az adet ve tarih aralığı taşıyabilir; ya sabit fiyat ya da liste fiyatından yüzde indirim verir.
create table price_list (
  id bigint generated always as identity primary key,
  name varchar(120) not null,
  note varchar(300),
  active boolean not null default true
);
create table price_list_item (
  id bigint generated always as identity primary key,
  list_id bigint not null references price_list(id) on delete cascade,
  product_id bigint references product(id),
  type_id bigint references definition(id),
  min_qty numeric(15,3) not null default 0 check (min_qty >= 0),
  fixed_price numeric(15,4) check (fixed_price >= 0),
  discount_pct numeric(5,2) check (discount_pct between 0 and 100),
  from_day date,
  to_day date,
  check ((fixed_price is null) <> (discount_pct is null)),
  check (product_id is null or type_id is null)
);
create index on price_list_item (list_id);
alter table customer add column price_list_id bigint references price_list(id);

-- Masraf: çalışanın cebinden yaptığı harcama. Ortak talep ve onay yapısının bir türüdür (davranış EXPENSE); onaylanınca çalışana ödenir.
alter table definition drop constraint definition_behavior_check;
alter table definition add constraint definition_behavior_check check (behavior in ('REPAIR','MAINTENANCE','OTHER','ANNUAL','PAID','UNPAID','COMP','REFERRAL','STAFF','PURCHASE','LEAVE','EXPENSE','WON','LOST'));
alter table request add column expense_type_id bigint references definition(id);
alter table request add column spent_on date;
alter table request add column paid_on date;
alter table request add column paid_method varchar(60);
update definition set behavior = 'EXPENSE' where kind = 'REQUEST_TYPE' and name = 'Masraf talebi' and behavior = 'OTHER';
insert into definition (kind, name, behavior, sort, active)
  select 'REQUEST_TYPE', 'Masraf talebi', 'EXPENSE', 4, true where not exists (select 1 from definition where kind = 'REQUEST_TYPE' and behavior = 'EXPENSE');
insert into approval_rule (type_id, step_no, who)
  select d.id, 1, 'MANAGER' from definition d where d.kind = 'REQUEST_TYPE' and d.behavior = 'EXPENSE' and not exists (select 1 from approval_rule r where r.type_id = d.id);
alter table money_entry drop constraint money_entry_kind_check;
alter table money_entry add constraint money_entry_kind_check check (kind in ('OPENING','CUSTOMER','SUPPLIER','CHEQUE','MANUAL','TRANSFER','EXPENSE'));

-- Aynı firma hem müşteri hem tedarikçi olabilir: iki kart birbirine bağlanır (cariler ayrı kalır), karşılıklı borç mahsup edilebilir.
alter table supplier add column customer_id bigint unique references customer(id);

-- Sevk irsaliyesi (Stok uygulamasının özelliği): satışın bir kısmı ya da tamamı teslim edilir; neyin teslim edildiği satır satır izlenir.
create table delivery (
  id bigint generated always as identity primary key,
  no varchar(20) not null unique,
  sale_id bigint not null references sale_order(id),
  delivery_date date not null,
  address varchar(500),
  carrier varchar(120),
  note varchar(500),
  status varchar(10) not null default 'ISSUED' check (status in ('ISSUED','CANCELLED')),
  created_by varchar(120) not null,
  created_at timestamptz not null default now()
);
create index on delivery (sale_id);
create table delivery_line (
  id bigint generated always as identity primary key,
  delivery_id bigint not null references delivery(id) on delete cascade,
  sale_line_id bigint not null references sale_order_line(id),
  description varchar(300) not null,
  qty numeric(15,3) not null check (qty > 0),
  unit varchar(20) not null
);
create index on delivery_line (sale_line_id);
-- Ürünün depodaki yeri (raf); stok takibi açıkken ürün kartında görünür
alter table product add column shelf varchar(60);
