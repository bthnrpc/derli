-- Satınalma siparişi: tedarikçiye verilen sipariş. Para ve stok tutmaz; mal gelince alış faturası siparişten açılır, stoğu ve borcu o yazar.
create table purchase_order (
  id bigint generated always as identity primary key,
  no varchar(20) not null unique,
  supplier_id bigint not null references supplier,
  status varchar(10) not null default 'DRAFT' check (status in ('DRAFT','SENT','PARTIAL','RECEIVED','CANCELLED')),
  order_date date not null default current_date,
  expected_on date,
  note varchar(500),
  net numeric(14,2) not null default 0,
  closed boolean not null default false,
  auto boolean not null default false,
  created_by varchar(120),
  created_at timestamptz not null default now(),
  branch_id bigint references branch,
  search text generated always as (tr_norm(no || ' ' || coalesce(note, ''))) stored
);
create index on purchase_order (status);
create index on purchase_order (supplier_id);
create trigger purchase_order_branch before insert on purchase_order for each row execute function fill_branch();

create table purchase_order_line (
  id bigint generated always as identity primary key,
  order_id bigint not null references purchase_order on delete cascade,
  product_id bigint references product,
  description varchar(300) not null,
  qty numeric(14,3) not null check (qty > 0),
  unit varchar(20) not null default 'Adet',
  unit_price numeric(14,4) not null default 0,
  vat_rate int not null default 20,
  received_qty numeric(14,3) not null default 0
);
create index on purchase_order_line (order_id);
create index on purchase_order_line (product_id);

-- Hangi alış faturası siparişin hangi satırından ne kadar karşıladı; alış iptal edilince geri alınır
create table purchase_order_receipt (
  order_line_id bigint not null references purchase_order_line on delete cascade,
  purchase_id bigint not null references purchase,
  qty numeric(14,3) not null
);
create index on purchase_order_receipt (purchase_id);
alter table purchase add column order_id bigint references purchase_order;

-- Ürünün her zamanki tedarikçisi: sipariş önerisi siparişi buna göre gruplar. Seçilmemişse son alınan tedarikçi sayılır.
create table product_supplier (
  product_id bigint primary key references product on delete cascade,
  supplier_id bigint not null references supplier
);

alter table comment drop constraint comment_entity_check;
alter table comment add constraint comment_entity_check check (entity in ('TASK','TICKET','SALE','INVOICE','CUSTOMER','CONTRACT','PURCHASE','DEVICE','CHEQUE','PAYMENT','REQUEST','ASSET','BUDGET','LEAD','SUB','RENTAL','HELP','PORDER'));
