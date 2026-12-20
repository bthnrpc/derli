-- Firma grubu: aynı sahibin ayrı vergi numaralı firmalarını bir arada görmek için. Grup yalnızca bir addır;
-- carisi ve vergi numarası yoktur, fatura ve tahsilat her zaman tek firmaya yazılır.
create table firm_group (
  id bigint generated always as identity primary key,
  name varchar(120) not null
);
create unique index firm_group_name_key on firm_group (tr_norm(name));
alter table customer add column firm_group_id bigint references firm_group;
create index on customer (firm_group_id);

-- Müşterinin şubeleri: aynı vergi numarası, farklı adres. Ayrı müşteri açılmaz, cari tektir.
-- pay_account: şubenin ödeme yaptığı hesap (banka, IBAN); yalnızca bilgidir.
create table customer_site (
  id bigint generated always as identity primary key,
  customer_id bigint not null references customer,
  name varchar(120) not null,
  address varchar(500),
  district varchar(60),
  city varchar(60),
  pay_account varchar(160),
  active boolean not null default true
);
create index on customer_site (customer_id);

-- Yetkili kişiler: firmada aranan, imza atan kişiler. İstenirse bir şubeye bağlanır.
create table customer_contact (
  id bigint generated always as identity primary key,
  customer_id bigint not null references customer,
  site_id bigint references customer_site on delete set null,
  name varchar(120) not null,
  role varchar(80),
  phone varchar(40),
  email varchar(120)
);
create index on customer_contact (customer_id);

-- Cihaz ve belgeler müşterinin bir şubesine ait olabilir; şubenin açık borcu belgelerden hesaplanır.
alter table device add column site_id bigint references customer_site;
alter table ticket add column site_id bigint references customer_site;
alter table sale_order add column site_id bigint references customer_site;
alter table invoice add column site_id bigint references customer_site;
create index on device (site_id) where site_id is not null;
