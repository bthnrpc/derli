-- Firma başına e-Fatura bağlantısı: her firma kendi entegratör hesabını girer (ortak bulutta kurulum genelindeki ayar yetmez).
create table einvoice_config (
  id int primary key default 1 check (id = 1),
  provider varchar(30),
  username varchar(120),
  secret bytea,
  sender_alias varchar(160),
  test boolean not null default true,
  url varchar(300)
);
insert into einvoice_config (id) values (1);

-- Gelen fatura: entegratörden çekilir ya da entegratörün ekranından indirilen dosya yüklenir; kullanıcı gözden geçirip alışa çevirir.
create table incoming_invoice (
  id bigint generated always as identity primary key,
  uuid varchar(60) not null unique,
  no varchar(60) not null,
  supplier_tax_no varchar(11),
  supplier_title varchar(200) not null,
  doc_date date not null,
  due_date date,
  net numeric(15,2) not null default 0,
  vat numeric(15,2) not null default 0,
  total numeric(15,2) not null default 0,
  currency varchar(3) not null default 'TRY',
  xml text not null,
  source varchar(20) not null,
  status varchar(10) not null default 'NEW' check (status in ('NEW','DONE','IGNORED')),
  purchase_id bigint references purchase(id) on delete set null,
  created_at timestamptz not null default now()
);
create index on incoming_invoice (status, doc_date desc);

-- Tedarikçinin faturasındaki kalem adı bizim hangi ürünümüz: bir kez seçilir, sonraki faturada kendiliğinden eşleşir.
create table supplier_item (
  supplier_id bigint not null references supplier on delete cascade,
  their_name varchar(300) not null,
  product_id bigint not null references product on delete cascade,
  primary key (supplier_id, their_name)
);

-- Ortak bulutta firma başına sınırlar (yalnız ana veritabanındaki tenant tablosunda anlamlıdır):
-- ai_daily: kurulumun anahtarıyla günlük soru hakkı (boşsa kurulumun varsayılanı); user_limit: etkin kullanıcı sayısı sınırı (boşsa sınırsız).
alter table tenant add column ai_daily int check (ai_daily >= 0), add column user_limit int check (user_limit >= 1);
