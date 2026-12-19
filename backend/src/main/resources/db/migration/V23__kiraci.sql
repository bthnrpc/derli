-- Çok firmalı (online) kullanım: her firmanın kendi veritabanı vardır. Bu tablo yalnızca ana veritabanında dolar
-- ve hangi alt alan adının hangi veritabanına gittiğini söyler. Firma veritabanlarında boş durur.
create table tenant (
  id bigint generated always as identity primary key,
  slug varchar(40) not null unique check (slug ~ '^[a-z][a-z0-9-]{2,39}$'),
  name varchar(200) not null,
  db_name varchar(63) not null unique,
  active boolean not null default true,
  created_at timestamptz not null default now()
);
