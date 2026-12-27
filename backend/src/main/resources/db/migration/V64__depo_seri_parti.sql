-- Depo: şubenin içindeki stok yeri (mağaza, arka depo, servis aracı). Şube stoğu depolara dağılır; toplamı her zaman şube stoğuna eşittir.
-- Her şubenin bir ana deposu vardır; depo özelliği kapalı firmada yalnızca o kullanılır ve kimse fark etmez.
create table warehouse (
  id bigint generated always as identity primary key,
  branch_id bigint not null references branch,
  name varchar(80) not null,
  main boolean not null default false,
  active boolean not null default true,
  unique (branch_id, name)
);
insert into warehouse (branch_id, name, main) select id, 'Ana depo', true from branch;
create table warehouse_stock (
  product_id bigint not null references product,
  warehouse_id bigint not null references warehouse,
  qty numeric(15,3) not null default 0,
  primary key (product_id, warehouse_id)
);
insert into warehouse_stock (product_id, warehouse_id, qty) select s.product_id, w.id, s.qty from branch_stock s join warehouse w on w.branch_id = s.branch_id and w.main where s.qty <> 0;
alter table stock_move add column warehouse_id bigint references warehouse;
-- Kullanıcının çalıştığı depo: o kullanıcının yaptığı giriş ve çıkış önce bu depoya işlenir (teknisyenin araç stoğu, mağazadaki kasiyer)
alter table app_user add column warehouse_id bigint references warehouse;

-- Seri ve parti: ürün adet adet (seri no) ya da parti parti (parti no, son kullanma tarihi) izlenir. Stok miktarını değiştirmez; hangisinin nereye gittiğini söyler.
create table product_tracking (
  product_id bigint primary key references product on delete cascade,
  mode varchar(10) not null check (mode in ('SERIAL','LOT'))
);
create table stock_unit (
  id bigint generated always as identity primary key,
  product_id bigint not null references product,
  code varchar(80) not null,
  expires_on date,
  qty numeric(15,3) not null default 1 check (qty > 0),
  left_qty numeric(15,3) not null,
  note varchar(300),
  created_at timestamptz not null default now(),
  created_by varchar(120),
  search text generated always as (tr_norm(code)) stored,
  unique (product_id, code)
);
create index on stock_unit (search);
create table stock_unit_use (
  id bigint generated always as identity primary key,
  unit_id bigint not null references stock_unit on delete cascade,
  qty numeric(15,3) not null check (qty > 0),
  kind varchar(10) not null check (kind in ('SALE','TICKET','OTHER')),
  ref_id bigint,
  ref_no varchar(40),
  customer_id bigint references customer,
  note varchar(300),
  used_at timestamptz not null default now(),
  used_by varchar(120)
);
create index on stock_unit_use (unit_id);
create index on stock_unit_use (kind, ref_id);

-- Üretim hareketi: hammadde çıkışı ve bitmiş ürün girişi (üretim uygulaması V65'te)
alter table stock_move drop constraint stock_move_type_check;
alter table stock_move add constraint stock_move_type_check check (type in ('PURCHASE','SALE','SERVICE','RETURN','COUNT','TRANSFER','RENTAL','PRODUCTION'));
