-- İnsan kaynakları: çalışma planı (kim ofiste, kim uzaktan), bordroya giden veriler (müşavir için), işe alım, performans.
-- Üretim: iş istasyonu, reçete adımları, emirde süre ve fire. Satış noktası: bağlantı yokken yapılan satışın ikinci kez yazılmaması.
alter table definition drop constraint definition_kind_check;
alter table definition add constraint definition_kind_check check (kind in ('PRODUCT_TYPE','UNIT','TICKET_TYPE','PAYMENT_METHOD','CUSTOMER_GROUP','TASK_TYPE','EXPENSE_TYPE','LEAVE_TYPE',
  'DOCUMENT_TYPE','EMPLOYMENT_TYPE','CONTRACT_TYPE','WORKSHOP_STAGE','FAULT_GROUP','KB_TOPIC','CUSTOMER_SOURCE','REQUEST_TYPE','LEAD_STAGE','LEAD_LOST_REASON','HELP_TYPE',
  'WORK_PLACE','PAY_ITEM','RECRUIT_STAGE','PERF_CRITERION'));
alter table definition drop constraint definition_behavior_check;
alter table definition add constraint definition_behavior_check check (behavior in ('REPAIR','MAINTENANCE','OTHER','ANNUAL','PAID','UNPAID','COMP','REFERRAL','STAFF','PURCHASE','LEAVE','EXPENSE','WON','LOST','EARN','CUT'));

insert into definition (kind, name, behavior, sort, active) values
  ('WORK_PLACE', 'Ofis', null, 1, true), ('WORK_PLACE', 'Uzaktan', null, 2, true), ('WORK_PLACE', 'Sahada', null, 3, true),
  ('PAY_ITEM', 'Prim', 'EARN', 1, true), ('PAY_ITEM', 'Yemek yardımı', 'EARN', 2, true), ('PAY_ITEM', 'Yol yardımı', 'EARN', 3, true),
  ('PAY_ITEM', 'Avans', 'CUT', 4, true), ('PAY_ITEM', 'Kesinti', 'CUT', 5, true),
  ('RECRUIT_STAGE', 'Başvuru', null, 1, true), ('RECRUIT_STAGE', 'Ön görüşme', null, 2, true), ('RECRUIT_STAGE', 'Mülakat', null, 3, true), ('RECRUIT_STAGE', 'Teklif', null, 4, true),
  ('PERF_CRITERION', 'İş kalitesi', null, 1, true), ('PERF_CRITERION', 'Zamanında teslim', null, 2, true), ('PERF_CRITERION', 'Ekip çalışması', null, 3, true),
  ('PERF_CRITERION', 'İletişim', null, 4, true), ('PERF_CRITERION', 'Sorumluluk alma', null, 5, true);

-- ---- Çalışma planı: her çalışanın o gün nerede çalıştığı. Haftalık düzen varsayılandır, gün kaydı onu ezer.
create table work_place_plan (
  person_id bigint not null references person on delete cascade,
  day date not null,
  place_id bigint not null references definition,
  note varchar(120),
  primary key (person_id, day)
);
create index on work_place_plan (day);
create table person_place_default (
  person_id bigint not null references person on delete cascade,
  weekday smallint not null check (weekday between 1 and 7),
  place_id bigint not null references definition,
  primary key (person_id, weekday)
);

-- ---- Bordroya giden veriler: bordroyu mali müşavir yapar; program ona gereken bilgiyi hazır verir (ücret hesaplanmaz).
alter table person add column national_id varchar(11), add column sgk_no varchar(30), add column iban varchar(34),
  add column salary numeric(14,2), add column salary_kind varchar(5) check (salary_kind in ('NET','GROSS')), add column payroll_note varchar(300);
create table payroll_item (
  id bigint generated always as identity primary key,
  person_id bigint not null references person on delete cascade,
  month char(7) not null,
  type_id bigint not null references definition,
  amount numeric(14,2) not null check (amount > 0),
  note varchar(300),
  created_by varchar(120),
  created_at timestamptz not null default now()
);
create index on payroll_item (month, person_id);

-- ---- İşe alım
create table job_opening (
  id bigint generated always as identity primary key,
  no varchar(20) not null unique,
  title varchar(200) not null,
  department_id bigint references department,
  headcount int not null default 1 check (headcount > 0),
  status varchar(10) not null default 'OPEN' check (status in ('OPEN','CLOSED')),
  description varchar(4000),
  form_open boolean not null default false,
  form_key varchar(40) not null unique,
  owner_user_id bigint references app_user,
  created_at timestamptz not null default now(),
  closed_at timestamptz,
  search text generated always as (tr_norm(no || ' ' || title)) stored
);
create table candidate (
  id bigint generated always as identity primary key,
  opening_id bigint not null references job_opening,
  name varchar(160) not null,
  phone varchar(40),
  email varchar(160),
  stage_id bigint not null references definition,
  status varchar(10) not null default 'OPEN' check (status in ('OPEN','HIRED','REJECTED')),
  source varchar(120),
  expected_salary numeric(14,2),
  note varchar(4000),
  reject_reason varchar(300),
  person_id bigint references person,
  from_form boolean not null default false,
  consent_at timestamptz,
  created_at timestamptz not null default now(),
  closed_at timestamptz,
  search text generated always as (tr_norm(name || ' ' || coalesce(phone, '') || ' ' || coalesce(email, ''))) stored
);
create index on candidate (opening_id, status);
alter table app_settings add column recruit_notice varchar(4000);

-- ---- Performans
create table review_cycle (
  id bigint generated always as identity primary key,
  name varchar(160) not null,
  from_day date not null,
  to_day date not null,
  status varchar(10) not null default 'OPEN' check (status in ('OPEN','CLOSED')),
  self_review boolean not null default true,
  goal_share int not null default 50 check (goal_share between 0 and 100),
  created_at timestamptz not null default now()
);
create table review (
  id bigint generated always as identity primary key,
  cycle_id bigint not null references review_cycle on delete cascade,
  person_id bigint not null references person,
  reviewer_user_id bigint references app_user,
  status varchar(10) not null default 'DRAFT' check (status in ('DRAFT','DONE')),
  self_note varchar(4000),
  summary varchar(4000),
  score numeric(4,2),
  shared_at timestamptz,
  unique (cycle_id, person_id)
);
create index on review (person_id);
create table review_goal (
  id bigint generated always as identity primary key,
  review_id bigint not null references review on delete cascade,
  title varchar(300) not null,
  weight int not null default 1 check (weight between 1 and 100),
  target varchar(500),
  result varchar(500),
  score smallint check (score between 1 and 5)
);
create index on review_goal (review_id);
create table review_score (
  review_id bigint not null references review on delete cascade,
  criterion_id bigint not null references definition,
  score smallint not null check (score between 1 and 5),
  note varchar(500),
  primary key (review_id, criterion_id)
);

-- ---- Satış noktası: bağlantı yokken cihazda bekleyen satış sunucuya bir kez yazılır
alter table pos_sale add column client_key varchar(40);
create unique index pos_sale_client_key on pos_sale (client_key) where client_key is not null;

-- ---- Üretim: iş istasyonu, reçetenin adımları, emrin adımları ve süresi, fire
create table work_center (
  id bigint generated always as identity primary key,
  name varchar(120) not null,
  hourly_cost numeric(14,2) not null default 0 check (hourly_cost >= 0),
  active boolean not null default true
);
create table bom_step (
  id bigint generated always as identity primary key,
  bom_id bigint not null references bom on delete cascade,
  sort int not null default 0,
  name varchar(160) not null,
  work_center_id bigint references work_center,
  minutes numeric(10,2) not null default 0 check (minutes >= 0)
);
create index on bom_step (bom_id);
create table production_step (
  id bigint generated always as identity primary key,
  order_id bigint not null references production_order on delete cascade,
  sort int not null default 0,
  name varchar(160) not null,
  work_center_id bigint references work_center,
  planned_min numeric(10,2) not null default 0,
  status varchar(5) not null default 'WAIT' check (status in ('WAIT','RUN','PAUSE','DONE')),
  started_at timestamptz,
  spent_min numeric(10,2) not null default 0,
  done_at timestamptz,
  worker varchar(120)
);
create index on production_step (order_id);
create index on production_step (status);
alter table production_order add column scrap_qty numeric(14,3) not null default 0, add column labor_cost numeric(14,2);

alter table comment drop constraint comment_entity_check;
alter table comment add constraint comment_entity_check check (entity in ('TASK','TICKET','SALE','INVOICE','CUSTOMER','CONTRACT','PURCHASE','DEVICE','CHEQUE','PAYMENT','REQUEST','ASSET','BUDGET','LEAD','SUB','RENTAL','HELP','PORDER','MO','OPENING','CANDIDATE','REVIEW'));
alter table attachment drop constraint attachment_entity_check;
alter table attachment add constraint attachment_entity_check check (entity in ('TASK','TICKET','PURCHASE','PERSON','PROJECT','CUSTOMER','PAYMENT','REQUEST','ASSET','LEAD','HELP','CANDIDATE'));

-- Yeni uygulamalar var olan firmada kapalı gelir; yönetici Mağaza'dan açar
insert into module_choice (key, open) values ('isealim', false), ('performans', false) on conflict (key) do nothing;
