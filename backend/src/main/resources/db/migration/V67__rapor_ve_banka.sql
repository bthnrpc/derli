-- Kullanıcının kurduğu rapor: hangi kaynak, hangi satır ve sütun, hangi ölçü. Tanım kaydedilir; sonuç her açılışta yeniden hesaplanır.
create table saved_report (
  id bigint generated always as identity primary key,
  name varchar(120) not null,
  user_id bigint not null references app_user,
  shared boolean not null default false,
  spec text not null,
  created_at timestamptz not null default now()
);
create index on saved_report (user_id);

-- Banka hareketleri: banka ekstresinden içe alınan satırlar. Satır para kaydı değildir; eşleştirilince tahsilat, tedarikçi ödemesi ya da hesap hareketi doğar.
create table bank_line (
  id bigint generated always as identity primary key,
  account_id bigint not null references money_account,
  day date not null,
  amount numeric(15,2) not null check (amount <> 0),
  description varchar(500) not null,
  status varchar(10) not null default 'NEW' check (status in ('NEW','MATCHED','IGNORED')),
  match_kind varchar(10),
  match_label varchar(300),
  match_link varchar(120),
  hash varchar(64) not null,
  created_by varchar(120),
  created_at timestamptz not null default now(),
  unique (account_id, hash)
);
create index on bank_line (account_id, status, day);
