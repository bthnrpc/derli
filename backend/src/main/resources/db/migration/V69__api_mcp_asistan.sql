-- Dışarıya açık API anahtarları, yapay zekâ asistanı ve otomasyonun "adrese haber ver" eylemi.

-- Anahtarın bağlantı kullanıcısı: programa giremez, seçim listelerinde görünmez; yetkisi rolünden gelir, yaptığı iş geçmişte adıyla görünür.
alter table app_user add column service boolean not null default false;

create table api_key (
  id bigserial primary key,
  name varchar(120) not null,
  prefix varchar(16) not null,
  token_hash varchar(64) not null unique,
  user_id bigint not null references app_user(id),
  can_write boolean not null default false,
  -- Başlık gönderemeyen araçlar için anahtarın adresin içinde gelmesine izin; yalnızca okuyan anahtarda açılabilir
  url_ok boolean not null default false,
  expires_on date,
  created_at timestamptz not null default now(),
  last_used_at timestamptz
);

-- Asistan firma başına açılır; anahtar şifreli durur. Kapalıyken hiçbir veri yapay zekâ hizmetine gitmez.
create table assistant_config (
  id int primary key default 1 check (id = 1),
  enabled boolean not null default false,
  api_key bytea
);
insert into assistant_config (id) values (1);

create table assistant_log (
  id bigserial primary key,
  user_id bigint not null references app_user(id),
  question text not null,
  answer text,
  tools text,
  input_tokens int not null default 0,
  output_tokens int not null default 0,
  ok boolean not null default true,
  created_at timestamptz not null default now()
);
create index assistant_log_day on assistant_log (created_at);

alter table automation_rule add column url varchar(500);
alter table automation_rule add column secret varchar(64);
