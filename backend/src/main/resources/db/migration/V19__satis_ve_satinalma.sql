-- Satış kaydı faturadan ayrıdır: önce teklif ya da satış yazılır, fatura ayrı adımda ondan üretilir.
-- Böylece eski satışlar faturasız girilebilir; stoktan düşüp düşmeyeceği de kayıt başına seçilir.
create table sale_order (
  id bigint generated always as identity primary key,
  no varchar(30) not null unique,
  customer_id bigint not null references customer,
  status varchar(12) not null check (status in ('QUOTE','CONFIRMED','CANCELLED')),
  order_date date not null,
  valid_until date,
  note varchar(1000),
  moved_stock boolean not null default false,
  net numeric(15,2) not null,
  vat numeric(15,2) not null,
  total numeric(15,2) not null,
  invoice_id bigint references invoice,
  created_by varchar(120) not null,
  created_at timestamptz not null default now(),
  branch_id bigint references branch
);
create index on sale_order (customer_id);
create index on sale_order (branch_id);
create trigger sale_order_branch before insert on sale_order for each row execute function fill_branch();
create table sale_order_line (
  id bigint generated always as identity primary key,
  order_id bigint not null references sale_order on delete cascade,
  product_id bigint references product,
  description varchar(300) not null,
  qty numeric(15,3) not null check (qty > 0),
  unit varchar(20) not null,
  unit_price numeric(15,4) not null check (unit_price >= 0),
  vat_rate int not null check (vat_rate between 0 and 100),
  net numeric(15,2) not null,
  unit_cost numeric(15,4)
);
create index on sale_order_line (order_id);

-- Satınalma ayrı bir yetki alanıdır; bugüne kadar satış yetkisi ne ise satınalma da odur.
alter table access_role_area drop constraint access_role_area_area_check;
alter table access_role_area add constraint access_role_area_area_check check (area in ('musteri','servis','stok','satis','satinalma','finans','proje','ik'));
insert into access_role_area (role_id, area, level) select role_id, 'satinalma', level from access_role_area where area = 'satis';
