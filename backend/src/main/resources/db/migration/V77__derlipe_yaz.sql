-- Derlip'e yaz: programı kullanan firmanın bize (kurulumu işletene) hata bildirmesi, soru sorması, istekte bulunması.
-- Kayıtlar yalnızca ana veritabanında tutulur (bütün firmaların talepleri tek yerde görülsün diye); firma veritabanlarında tablo boş kalır.
create table support_ticket (
  id bigint generated always as identity primary key,
  tenant varchar(60) not null,
  firm varchar(200) not null,
  username varchar(120) not null,
  full_name varchar(200) not null,
  email varchar(160),
  kind varchar(10) not null check (kind in ('HATA','SORU','ISTEK')),
  message text not null,
  page varchar(300),
  browser varchar(300),
  status varchar(10) not null default 'OPEN' check (status in ('OPEN','ANSWERED','CLOSED')),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create index on support_ticket (tenant, id desc);
create index on support_ticket (status, updated_at desc);
create table support_reply (
  id bigint generated always as identity primary key,
  ticket_id bigint not null references support_ticket on delete cascade,
  from_us boolean not null,
  author varchar(200) not null,
  body text not null,
  created_at timestamptz not null default now()
);
create index on support_reply (ticket_id, id);
