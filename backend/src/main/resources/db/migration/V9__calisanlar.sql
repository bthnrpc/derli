alter table definition drop constraint definition_kind_check;
alter table definition add constraint definition_kind_check check (kind in ('PRODUCT_TYPE','UNIT','TICKET_TYPE','PAYMENT_METHOD','CUSTOMER_GROUP','TASK_TYPE','EXPENSE_TYPE','LEAVE_TYPE'));
alter table definition drop constraint definition_behavior_check;
alter table definition add constraint definition_behavior_check check (behavior in ('REPAIR','MAINTENANCE','OTHER','ANNUAL','PAID','UNPAID'));
-- ANNUAL: yıllık haktan düşer, PAID: ücretli ama haktan düşmez, UNPAID: ücretsiz
insert into definition (kind, name, behavior, sort) values ('LEAVE_TYPE', 'Yıllık izin', 'ANNUAL', 1), ('LEAVE_TYPE', 'Rapor', 'PAID', 2), ('LEAVE_TYPE', 'Mazeret izni', 'PAID', 3), ('LEAVE_TYPE', 'Ücretsiz izin', 'UNPAID', 4);

-- Çalışan kaydı tektir; servis, proje ve puantaj buradan beslenir. Giriş hesabı olmayan çalışan da olabilir.
alter table person add column title varchar(120), add column phone varchar(40), add column email varchar(120), add column started_on date, add column left_on date, add column note varchar(1000),
  -- Şirket düzeninden farklı çalışıyorsa pazartesiden pazara saatleri; boşsa şirket düzeni
  add column work_week jsonb;
create unique index person_user on person (user_id) where user_id is not null;
insert into person (name, user_id) select u.full_name, u.id from app_user u
  where u.role <> 'ADMIN' and not exists (select 1 from person p where p.user_id = u.id) and not exists (select 1 from person p where p.name = u.full_name);

create table leave_request (
  id bigint generated always as identity primary key,
  person_id bigint not null references person,
  type_id bigint not null references definition,
  from_day date not null,
  to_day date not null,
  half_day boolean not null default false,
  status varchar(10) not null default 'REQUESTED' check (status in ('REQUESTED','APPROVED','REJECTED')),
  note varchar(500),
  decided_by varchar(120),
  created_at timestamptz not null default now(),
  check (to_day >= from_day),
  check (not half_day or from_day = to_day)
);
create index on leave_request (person_id, from_day);
insert into leave_request (person_id, type_id, from_day, to_day, status, decided_by)
  select p.id, (select id from definition where kind = 'LEAVE_TYPE' and behavior = 'ANNUAL'), cast(l->>'from' as date), cast(l->>'to' as date), 'APPROVED', 'Aktarım'
  from person p, jsonb_array_elements(p.leaves) l;
alter table person drop column leaves;

-- Giriş çıkış. Gece yarısını geçen vardiyada ended_at ertesi gündür; gün, girişin yapıldığı gündür.
create table attendance (
  id bigint generated always as identity primary key,
  person_id bigint not null references person,
  day date not null,
  started_at timestamp not null,
  ended_at timestamp,
  break_minutes int not null default 0 check (break_minutes between 0 and 600),
  source varchar(10) not null check (source in ('MANUAL','CLOCK')),
  note varchar(300),
  check (ended_at is null or (ended_at > started_at and ended_at <= started_at + interval '24 hours'))
);
create index on attendance (person_id, day);
create unique index attendance_open on attendance (person_id) where ended_at is null;

-- Şirketin çalışma düzeni; boşsa hafta içi 8 saat. Puantaj ve yeni planlar bunu kullanır.
alter table app_settings add column work_calendar jsonb,
  add column break_minutes int not null default 60 check (break_minutes between 0 and 600),
  add column overtime_rate numeric(4,2) not null default 1.50 check (overtime_rate between 1 and 5),
  add column extra_rate numeric(4,2) not null default 1.25 check (extra_rate between 1 and 5),
  add column rest_day_rate numeric(4,2) not null default 1.50 check (rest_day_rate between 1 and 5),
  add column holiday_rate numeric(4,2) not null default 1.00 check (holiday_rate between 0 and 5);
alter table einvoice drop constraint einvoice_status_check;
alter table einvoice add constraint einvoice_status_check check (status in ('READY','SENDING','SENT','ACCEPTED','FAILED','REVOKED'));
