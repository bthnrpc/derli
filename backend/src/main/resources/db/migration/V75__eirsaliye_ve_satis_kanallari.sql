-- e-İrsaliye: sevk irsaliyesi entegratör üzerinden gönderilir (e-Fatura ile aynı bağlantı). Taşıyan bilgisi belgede zorunludur.
create table edespatch (
  delivery_id bigint primary key references delivery(id) on delete cascade,
  uuid uuid not null,
  official_no varchar(16) not null unique,
  alias varchar(160),
  status varchar(10) not null default 'READY' check (status in ('READY','SENDING','SENT','ACCEPTED','FAILED')),
  message varchar(1000),
  remote_id varchar(80),
  sent_at timestamptz,
  plate varchar(20),
  driver_name varchar(80),
  driver_surname varchar(80),
  driver_id_no varchar(11),
  carrier_title varchar(200),
  carrier_tax_no varchar(11),
  despatch_time time not null default '09:00'
);

-- Satış kanalı: pazaryeri ya da e-ticaret sitesi. Siparişler buradan çekilir, satışı yine SaleService yazar.
create table sales_channel (
  id bigint generated always as identity primary key,
  kind varchar(20) not null,
  name varchar(120) not null,
  seller_id varchar(60),
  api_key varchar(200),
  secret bytea,
  url varchar(300),
  customer_mode varchar(4) not null default 'ONE' check (customer_mode in ('ONE','EACH')),
  customer_id bigint references customer,
  move_stock boolean not null default true,
  active boolean not null default true,
  last_sync timestamptz,
  last_message varchar(300)
);
create table channel_order (
  id bigint generated always as identity primary key,
  channel_id bigint not null references sales_channel on delete cascade,
  remote_id varchar(80) not null,
  order_no varchar(80) not null,
  order_date date not null,
  buyer varchar(200) not null,
  total numeric(15,2) not null default 0,
  status varchar(10) not null default 'NEW' check (status in ('NEW','DONE','IGNORED')),
  sale_id bigint references sale_order(id) on delete set null,
  payload text not null,
  created_at timestamptz not null default now(),
  unique (channel_id, remote_id)
);
create index on channel_order (status, order_date desc);
-- Kanaldaki ürün kodu bizim hangi ürünümüz: stok kodu tutmuyorsa bir kez seçilir, sonra kendiliğinden eşleşir.
create table channel_item (
  channel_id bigint not null references sales_channel on delete cascade,
  their_code varchar(120) not null,
  product_id bigint not null references product on delete cascade,
  primary key (channel_id, their_code)
);
