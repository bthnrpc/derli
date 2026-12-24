-- Ortak bulut: deneme süresi, kayıt doğrulama ve firma yönetimi. tenant ve signup_request yalnızca ana veritabanında dolar.
-- status: TRIAL deneme (trial_until geçince firma yalnız okunur olur), PAID ücretli, CLOSED kapalı (adres çalışmaz). Var olan firmalar ücretli sayılır.
alter table tenant add column status varchar(10) not null default 'PAID' check (status in ('TRIAL','PAID','CLOSED'));
update tenant set status = 'CLOSED' where not active;
alter table tenant add column trial_until date;
alter table tenant add column contact_name varchar(120);
alter table tenant add column email varchar(160);
alter table tenant add column phone varchar(40);
alter table tenant add column last_seen_at timestamptz;
alter table tenant add column note varchar(500);

-- E-postası doğrulanmayı bekleyen kayıt: bağlantıya tıklanınca firma açılır
create table signup_request (
  id bigint generated always as identity primary key,
  token varchar(64) not null unique,
  slug varchar(40) not null,
  company varchar(200) not null,
  full_name varchar(120) not null,
  username varchar(60) not null,
  password_hash varchar(100) not null,
  email varchar(160) not null,
  phone varchar(40),
  pack varchar(40),
  ip varchar(64),
  created_at timestamptz not null default now(),
  confirmed_at timestamptz
);
create index on signup_request (created_at);

-- Şifremi unuttum: kullanıcının e-postasına tek kullanımlık, bir saat geçerli bağlantı gider. Anahtarın kendisi değil özeti saklanır
alter table app_user add column email varchar(160);
create table password_reset (
  id bigint generated always as identity primary key,
  user_id bigint not null references app_user,
  token_hash varchar(64) not null unique,
  created_at timestamptz not null default now(),
  expires_at timestamptz not null,
  used_at timestamptz
);
create index on password_reset (user_id, created_at);
