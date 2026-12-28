-- Bazı satış kanalları üçüncü bir gizli değer ister (Amazon: yenileme anahtarı).
alter table sales_channel add column token bytea;

-- Google İşletme Profili: yorum bağlantısı (bağlantı gerektirmez) ve Google hesabı bağlantısı (firma başına tek profil).
create table google_profile (
  id int primary key default 1 check (id = 1),
  review_url varchar(500),
  account varchar(120),
  location varchar(120),
  location_title varchar(300),
  access_enc bytea,
  refresh_enc bytea,
  access_expires timestamptz,
  connected_by varchar(120),
  last_sync timestamptz
);
insert into google_profile (id) values (1);

create table google_review (
  id bigint generated always as identity primary key,
  review_id varchar(300) not null unique,
  name varchar(500) not null,
  reviewer varchar(200) not null,
  stars int not null check (stars between 0 and 5),
  comment text,
  created_at timestamptz not null,
  reply text,
  reply_at timestamptz,
  fetched_at timestamptz not null default now()
);
create index on google_review (created_at desc);
