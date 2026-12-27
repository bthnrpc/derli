-- Üretim: reçete (bir ürünün hangi malzemelerden yapıldığı) ve üretim emri. Stok ve maliyeti yalnızca StockService yazar:
-- emir tamamlanınca malzemeler stoktan çıkar, bitmiş ürün malzeme maliyeti (ve varsa birim ek maliyet) ile stoğa girer.
create table bom (
  id bigint generated always as identity primary key,
  product_id bigint not null references product,
  name varchar(160) not null,
  output_qty numeric(14,3) not null default 1 check (output_qty > 0),
  extra_cost numeric(14,4) not null default 0,
  note varchar(500),
  active boolean not null default true,
  created_at timestamptz not null default now()
);
create index on bom (product_id);
create table bom_line (
  id bigint generated always as identity primary key,
  bom_id bigint not null references bom on delete cascade,
  product_id bigint not null references product,
  qty numeric(14,4) not null check (qty > 0)
);
create index on bom_line (bom_id);

create table production_order (
  id bigint generated always as identity primary key,
  no varchar(20) not null unique,
  bom_id bigint not null references bom,
  product_id bigint not null references product,
  qty numeric(14,3) not null check (qty > 0),
  done_qty numeric(14,3),
  status varchar(10) not null default 'DRAFT' check (status in ('DRAFT','STARTED','DONE','CANCELLED')),
  planned_on date,
  done_on date,
  unit_cost numeric(14,4),
  note varchar(500),
  created_by varchar(120),
  created_at timestamptz not null default now(),
  branch_id bigint references branch,
  search text generated always as (tr_norm(no || ' ' || coalesce(note, ''))) stored
);
create index on production_order (status);
create trigger production_order_branch before insert on production_order for each row execute function fill_branch();
-- Tamamlanan emrin gerçekte kullandığı malzeme ve çıktığı maliyet; üretim geri alınırsa aynı maliyetle stoğa döner
create table production_use (
  order_id bigint not null references production_order on delete cascade,
  product_id bigint not null references product,
  qty numeric(14,4) not null,
  unit_cost numeric(14,4) not null
);
create index on production_use (order_id);

alter table comment drop constraint comment_entity_check;
alter table comment add constraint comment_entity_check check (entity in ('TASK','TICKET','SALE','INVOICE','CUSTOMER','CONTRACT','PURCHASE','DEVICE','CHEQUE','PAYMENT','REQUEST','ASSET','BUDGET','LEAD','SUB','RENTAL','HELP','PORDER','MO'));

-- Yeni uygulama var olan firmada kendiliğinden açılmaz (satırı olmayan uygulama açık sayıldığı için kapalı satırı yazılır); yönetici Mağaza'dan açar.
-- Yeni kaydolan firmada bu satırın üstüne sektör paketinin seçimi yazılır.
insert into module_choice (key, open) values ('uretim', false) on conflict (key) do nothing;
