-- Abonelik kendiliğinden faturalanabilir (gece işi); firma Ayarlar'dan açar
alter table app_settings add column subscription_auto boolean not null default false;

-- Satış noktası: parçalı ödeme (bir satış birden çok yöntemle tahsil edilir) ve kasa sayımı (açılış, kapanışta sayılan, fark)
create table pos_session (
  id bigint generated always as identity primary key,
  user_id bigint not null references app_user,
  branch_id bigint,
  opened_at timestamptz not null default now(),
  opening_cash numeric(14,2) not null default 0,
  closed_at timestamptz,
  expected_cash numeric(14,2),
  counted_cash numeric(14,2),
  note varchar(500)
);
create unique index on pos_session (user_id) where closed_at is null;
create index on pos_session (opened_at);
alter table pos_sale add column session_id bigint references pos_session;
create table pos_payment (
  id bigint generated always as identity primary key,
  pos_sale_id bigint not null references pos_sale on delete cascade,
  method_id bigint not null references definition,
  amount numeric(14,2) not null
);
create index on pos_payment (pos_sale_id);
insert into pos_payment (pos_sale_id, method_id, amount) select id, method_id, amount from pos_sale;

-- Yardım masası: ofisin cevabı müşteriye e-postayla da gider (firma Ayarlar'dan açar)
alter table app_settings add column help_mail boolean not null default false;
alter table help_message add column mailed boolean not null default false;
