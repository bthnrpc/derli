-- Yapay zekâ araçlarının OAuth 2 ile bağlanması ve yapay zekâ özelliklerinin açılırken alınan onay.

-- Bağlanan araç (istemci) kendini kaydeder; sır verilmez, kimliği PKCE ile kanıtlanır.
create table oauth_client (
  id bigserial primary key,
  client_id varchar(60) not null unique,
  name varchar(120) not null,
  redirect_uris text not null,
  created_at timestamptz not null default now()
);

-- Kullanıcının onayından sonra verilen tek kullanımlık kod (özeti saklanır).
create table oauth_code (
  code_hash varchar(64) primary key,
  client_id varchar(60) not null,
  user_id bigint not null references app_user(id),
  redirect_uri varchar(500) not null,
  challenge varchar(128) not null,
  can_write boolean not null default false,
  expires_at timestamptz not null
);

-- Verilen bağlantı: erişim ve yenileme anahtarlarının özeti. Kullanıcı ya da yönetici istediği an keser.
create table oauth_grant (
  id bigserial primary key,
  client_id varchar(60) not null,
  client_name varchar(120) not null,
  user_id bigint not null references app_user(id),
  can_write boolean not null default false,
  access_hash varchar(64) not null unique,
  access_expires timestamptz not null,
  refresh_hash varchar(64) not null unique,
  refresh_expires timestamptz not null,
  created_at timestamptz not null default now(),
  last_used_at timestamptz
);

-- Kullanıcıların kendi yapay zekâ araçlarını bağlaması firma başına açılır. Yapay zekâ özelliği ilk açılırken yönetici bilgilendirmeyi onaylar.
alter table assistant_config add column oauth_enabled boolean not null default false;
alter table assistant_config add column accepted_by bigint references app_user(id);
alter table assistant_config add column accepted_at timestamptz;
