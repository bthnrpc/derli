-- İki adımlı giriş: kullanıcının telefonundaki doğrulama uygulamasıyla ürettiği kod. Anahtar şifreli durur (Vault).
alter table app_user add column totp_secret bytea;
alter table app_user add column totp_on boolean not null default false;
-- Aynı kod ikinci kez kullanılamasın diye son kabul edilen zaman adımı
alter table app_user add column totp_step bigint;
-- Telefon kaybolursa kullanılan tek seferlik yedek kodlar; kodun kendisi değil özeti saklanır
create table login_code (
  id bigint generated always as identity primary key,
  user_id bigint not null references app_user on delete cascade,
  code_hash varchar(64) not null,
  used_at timestamptz
);
create index on login_code (user_id);
-- Firma iki adımlı girişi herkes için zorunlu tutabilir
alter table app_settings add column two_factor_required boolean not null default false;

-- Denetim kaydı: girişler ve yönetim işlemleri. Kayıtların kendi geçmişi activity, ticket_event ve task_event tablolarındadır.
create table audit_event (
  id bigint generated always as identity primary key,
  at timestamptz not null default now(),
  user_name varchar(120) not null,
  kind varchar(30) not null,
  detail varchar(300),
  ip varchar(60)
);
create index on audit_event (at desc);

-- Durum sayfası (yalnızca ana veritabanında kullanılır): dakikada bir atılan işaretin günlük sayısı ve duyurular
create table uptime_day (
  day date primary key,
  beats int not null default 0,
  first_at timestamptz not null default now()
);
create table status_notice (
  id bigint generated always as identity primary key,
  kind varchar(12) not null check (kind in ('INCIDENT','MAINTENANCE','NOTE')),
  title varchar(160) not null,
  body varchar(2000),
  starts_at timestamptz not null default now(),
  ends_at timestamptz,
  created_at timestamptz not null default now()
);
-- Hizmet taahhüdü ve veri işleme sözleşmesi metinleri (koşul metinleri gibi ana veritabanında durur)
alter table app_settings add column sla_text text;
alter table app_settings add column dpa_text text;
