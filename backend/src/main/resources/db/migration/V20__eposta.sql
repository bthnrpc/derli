-- Giden e-posta sunucusu; tek satır, Ayarlar ekranından girilir. Şifre şifreli durur, anahtarı dosya deposundadır.
create table mail_settings (
  id int primary key check (id = 1),
  host varchar(200) not null,
  port int not null check (port between 1 and 65535),
  security varchar(10) not null check (security in ('STARTTLS','SSL','NONE')),
  username varchar(200),
  password_enc bytea,
  from_address varchar(200) not null,
  from_name varchar(120)
);
-- Kime ne gönderildi; belge sayfasında "gönderildi" bilgisi buradan gelir.
create table mail_log (
  id bigint generated always as identity primary key,
  kind varchar(10) not null check (kind in ('INVOICE','SALE','TEST')),
  ref_id bigint,
  to_address varchar(200) not null,
  subject varchar(300) not null,
  sent_at timestamptz not null default now(),
  sent_by varchar(120) not null
);
create index on mail_log (kind, ref_id);
