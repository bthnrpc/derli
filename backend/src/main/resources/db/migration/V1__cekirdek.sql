-- Türkçe karakter ve büyük/küçük harf duyarsız arama: "cinar" -> "Çınar"
create function tr_norm(t text) returns text language sql immutable parallel safe as $$
  select translate(lower(translate(coalesce(t, ''), 'İIŞĞÜÖÇ', 'iışğüöç')), 'ışğüöç', 'isguoc')
$$;

create table app_user (
  id bigint generated always as identity primary key,
  version bigint not null default 0,
  username varchar(60) not null unique,
  password_hash varchar(120) not null,
  full_name varchar(120) not null,
  role varchar(20) not null check (role in ('ADMIN','OFFICE','TECHNICIAN')),
  active boolean not null default true
);

-- Boşluksuz belge numarası üretimi (satır kilidi ile)
create table document_counter (
  kind varchar(20) not null,
  year int not null,
  last_no bigint not null,
  primary key (kind, year)
);

-- GİB kısmi KDV tevkifatı kodları (hizmet grubu). Oranlar mevzuatla değişebilir.
create table withholding_code (
  code varchar(3) primary key,
  name varchar(200) not null,
  tenths int not null check (tenths between 1 and 10)
);
insert into withholding_code (code, name, tenths) values
  ('602', 'Etüt, plan-proje, danışmanlık, denetim ve benzeri hizmetler', 9),
  ('603', 'Makine, teçhizat, demirbaş ve taşıtlara ait tadil, bakım ve onarım hizmetleri', 7),
  ('606', 'İşgücü temin hizmetleri', 9),
  ('612', 'Temizlik hizmeti', 9),
  ('615', 'Her türlü baskı ve basım hizmetleri', 7),
  ('616', 'Diğer hizmetler', 5);

create table customer (
  id bigint generated always as identity primary key,
  version bigint not null default 0,
  title varchar(200) not null,
  tax_no varchar(11),
  tax_office varchar(80),
  phone varchar(40),
  email varchar(120),
  city varchar(60),
  address varchar(500),
  note varchar(1000),
  withholding_code varchar(3) references withholding_code,
  payment_days int not null default 30 check (payment_days between 0 and 365),
  credit_limit numeric(15,2) check (credit_limit >= 0),
  active boolean not null default true
);

create table product (
  id bigint generated always as identity primary key,
  version bigint not null default 0,
  sku varchar(60) not null unique,
  name varchar(200) not null,
  kind varchar(20) not null check (kind in ('PART','CONSUMABLE','DEVICE')),
  unit varchar(20) not null default 'Adet',
  sale_price numeric(15,2) not null default 0 check (sale_price >= 0),
  vat_rate int not null default 20 check (vat_rate between 0 and 100),
  stock_qty numeric(15,3) not null default 0 check (stock_qty >= 0),
  avg_cost numeric(15,4) not null default 0 check (avg_cost >= 0),
  min_stock numeric(15,3) not null default 0,
  max_stock numeric(15,3) not null default 0,
  active boolean not null default true
);

-- Stok defteri: yalnızca eklenir, güncellenmez/silinmez
create table stock_move (
  id bigint generated always as identity primary key,
  version bigint not null default 0,
  product_id bigint not null references product,
  type varchar(20) not null check (type in ('PURCHASE','SALE','SERVICE','RETURN','COUNT')),
  qty numeric(15,3) not null,
  unit_cost numeric(15,4) not null,
  balance_after numeric(15,3) not null,
  reference varchar(60),
  note varchar(500),
  created_at timestamptz not null,
  created_by varchar(60) not null
);
create index on stock_move (product_id, id desc);

create table device (
  id bigint generated always as identity primary key,
  version bigint not null default 0,
  customer_id bigint not null references customer,
  brand varchar(80) not null,
  model varchar(120) not null,
  serial_no varchar(80) not null unique,
  color boolean not null default false,
  location varchar(200),
  warranty_until date,
  maintenance_months int check (maintenance_months between 1 and 60),
  next_maintenance_on date,
  active boolean not null default true
);
create index on device (customer_id);

create table meter_reading (
  id bigint generated always as identity primary key,
  version bigint not null default 0,
  device_id bigint not null references device,
  read_on date not null,
  bw bigint not null check (bw >= 0),
  color bigint not null default 0 check (color >= 0),
  created_by varchar(60) not null
);
create index on meter_reading (device_id, id desc);

create table contract (
  id bigint generated always as identity primary key,
  version bigint not null default 0,
  device_id bigint not null references device,
  start_on date not null,
  end_on date not null,
  monthly_fee numeric(15,2) not null default 0 check (monthly_fee >= 0),
  included_bw bigint not null default 0 check (included_bw >= 0),
  included_color bigint not null default 0 check (included_color >= 0),
  bw_price numeric(15,4) not null default 0 check (bw_price >= 0),
  color_price numeric(15,4) not null default 0 check (color_price >= 0),
  vat_rate int not null default 20 check (vat_rate between 0 and 100),
  start_bw bigint not null,
  start_color bigint not null default 0,
  covers_labor boolean not null default true,
  covers_parts boolean not null default true,
  active boolean not null default true,
  check (end_on >= start_on)
);
-- Bir cihazın aynı anda tek aktif sözleşmesi olur
create unique index contract_one_active on contract (device_id) where active;

create table invoice (
  id bigint generated always as identity primary key,
  version bigint not null default 0,
  no varchar(30) unique,
  customer_id bigint not null references customer,
  status varchar(20) not null check (status in ('DRAFT','ISSUED','CANCELLED')),
  source varchar(20) not null check (source in ('SALE','SERVICE','CONTRACT')),
  source_ref varchar(120),
  issue_date date,
  due_date date,
  withholding_code varchar(3) references withholding_code,
  withholding_tenths int not null default 0 check (withholding_tenths between 0 and 10),
  net numeric(15,2) not null,
  vat numeric(15,2) not null,
  withheld numeric(15,2) not null,
  payable numeric(15,2) not null,
  created_at timestamptz not null
);
create index on invoice (customer_id);

create table invoice_line (
  id bigint generated always as identity primary key,
  version bigint not null default 0,
  invoice_id bigint not null references invoice on delete cascade,
  product_id bigint references product,
  description varchar(400) not null,
  qty numeric(15,3) not null check (qty > 0),
  unit varchar(20) not null,
  unit_price numeric(15,4) not null check (unit_price >= 0),
  vat_rate int not null,
  net numeric(15,2) not null,
  moves_stock boolean not null default false,
  unit_cost numeric(15,4)
);
create index on invoice_line (invoice_id);

create table contract_period (
  id bigint generated always as identity primary key,
  version bigint not null default 0,
  contract_id bigint not null references contract,
  invoice_id bigint not null references invoice,
  period varchar(7) not null,          -- YYYY-MM
  end_bw bigint not null,
  end_color bigint not null,
  cancelled boolean not null default false
);
create unique index contract_period_once on contract_period (contract_id, period) where not cancelled;

create table ticket (
  id bigint generated always as identity primary key,
  version bigint not null default 0,
  no varchar(30) not null unique,
  customer_id bigint not null references customer,
  device_id bigint references device,
  type varchar(20) not null check (type in ('REPAIR','MAINTENANCE','INSTALLATION')),
  priority varchar(20) not null check (priority in ('NORMAL','URGENT')),
  status varchar(20) not null check (status in ('OPEN','IN_PROGRESS','WAITING_PART','COMPLETED','CANCELLED')),
  complaint varchar(2000) not null,
  resolution varchar(2000),
  technician_id bigint references app_user,
  coverage varchar(20) not null check (coverage in ('NONE','WARRANTY','CONTRACT')),
  labor_covered boolean not null,
  parts_covered boolean not null,
  labor_rate numeric(15,2) not null check (labor_rate >= 0),
  opened_at timestamptz not null,
  completed_at timestamptz,
  invoice_id bigint references invoice
);
create index on ticket (status);
create index on ticket (device_id);
create index on ticket (customer_id);

create table ticket_part (
  id bigint generated always as identity primary key,
  version bigint not null default 0,
  ticket_id bigint not null references ticket,
  product_id bigint not null references product,
  qty numeric(15,3) not null check (qty > 0),
  unit_price numeric(15,2) not null check (unit_price >= 0),
  unit_cost numeric(15,4) not null
);
create index on ticket_part (ticket_id);

-- Zaman kaydı: servis, ileride proje ve puantaj aynı tabloyu kullanacak
create table work_log (
  id bigint generated always as identity primary key,
  version bigint not null default 0,
  user_id bigint not null references app_user,
  ticket_id bigint references ticket,
  work_date date not null,
  minutes int not null check (minutes between 1 and 1440),
  note varchar(500)
);
create index on work_log (ticket_id);
create index on work_log (user_id, work_date);

create table ticket_event (
  id bigint generated always as identity primary key,
  version bigint not null default 0,
  ticket_id bigint not null references ticket,
  at timestamptz not null,
  by_user varchar(120) not null,
  message varchar(500) not null
);
create index on ticket_event (ticket_id);

-- Müşteriden alınan çek ve senetler
create table cheque (
  id bigint generated always as identity primary key,
  version bigint not null default 0,
  customer_id bigint not null references customer,
  kind varchar(20) not null check (kind in ('CHEQUE','NOTE')),
  serial_no varchar(60) not null,
  bank varchar(120),
  drawer varchar(200),
  amount numeric(15,2) not null check (amount > 0),
  received_on date not null,
  due_on date not null,
  status varchar(20) not null check (status in ('PORTFOLIO','DEPOSITED','ENDORSED','COLLECTED','BOUNCED','RETURNED')),
  endorsed_to varchar(200),
  note varchar(500)
);
create index on cheque (status, due_on);

-- Cari hareketler: yalnızca eklenir; iptal ters kayıtla yapılır
create table ledger_entry (
  id bigint generated always as identity primary key,
  version bigint not null default 0,
  customer_id bigint not null references customer,
  entry_date date not null,
  type varchar(20) not null check (type in ('INVOICE','INVOICE_CANCEL','CASH','BANK','CARD','CHEQUE','CHEQUE_RETURN')),
  debit numeric(15,2) not null default 0 check (debit >= 0),
  credit numeric(15,2) not null default 0 check (credit >= 0),
  reference varchar(60),
  note varchar(500),
  created_by varchar(60) not null
);
create index on ledger_entry (customer_id, id);
