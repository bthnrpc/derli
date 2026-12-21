-- Satınalınan şey nereye gidiyor? (kullanıcı, 21 Aralık 2026: "stoğa mı girecek, birimin kullanımına mı, bir iş için mi")
--   STOCK   stoğa girer, sonra satılır ya da serviste kullanılır
--   CONSUME birimin kullanımı için, tüketilir (sarf); stoğa girmez, gider yazılır
--   ASSET   demirbaş: yıllarca kullanılır; stoğa girmez, demirbaş kaydı açılır ve birine zimmetlenebilir
--   JOB     belli bir iş için (proje ya da servis kaydı); stoğa girmez, o işin maliyetine yazılır
alter table purchase_line add column use_kind varchar(10) not null default 'STOCK' check (use_kind in ('STOCK','CONSUME','ASSET','JOB'));
update purchase_line set use_kind = 'CONSUME' where product_id is null;
alter table purchase_line add column department_id bigint references department(id);
alter table purchase_line add column project_id bigint references project(id);
alter table purchase_line add column ticket_id bigint references ticket(id);
alter table purchase_line add constraint purchase_line_job_check check (use_kind <> 'JOB' or (project_id is null) <> (ticket_id is null));
alter table purchase_line add constraint purchase_line_stock_check check (use_kind <> 'STOCK' or product_id is not null);
-- Demirbaş ve iş için alınan şey ürün listesinde olmayabilir; o satırda yalnızca açıklama yeter
alter table purchase_line drop constraint purchase_line_check;
alter table purchase_line add constraint purchase_line_check check ((product_id is null or expense_type_id is null)
  and (product_id is not null or expense_type_id is not null or use_kind in ('ASSET','JOB')));

-- Bütçe: birimden bağımsız bir etikettir ("Pazarlama 2027" de olur, "2027 Fuarı" da). Harcanan, bu bütçeye yazılan alış satırlarının
-- KDV hariç toplamıdır; onaylanmış ama henüz alınmamış talepler "bekleyen" olarak ayrıca gösterilir.
create table budget (
  id bigint generated always as identity primary key,
  name varchar(120) not null,
  from_day date not null,
  to_day date not null,
  amount numeric(15,2) not null check (amount >= 0),
  department_id bigint references department(id),
  project_id bigint references project(id),
  owner_id bigint references person(id),
  note varchar(500),
  active boolean not null default true,
  created_at timestamptz not null default now(),
  check (to_day >= from_day)
);
alter table purchase_line add column budget_id bigint references budget(id);
create index on purchase_line (budget_id) where budget_id is not null;
create index on purchase_line (project_id) where project_id is not null;
create index on purchase_line (ticket_id) where ticket_id is not null;

-- Demirbaş: alıştan doğar ya da elle girilir. Amortisman hesaplanmaz (muhasebe programının işi); kimde ve hangi birimde olduğu tutulur.
create table asset (
  id bigint generated always as identity primary key,
  name varchar(200) not null,
  serial_no varchar(80),
  acquired_on date not null,
  cost numeric(15,2) not null default 0 check (cost >= 0),
  purchase_id bigint references purchase(id),
  department_id bigint references department(id),
  person_id bigint references person(id),
  status varchar(10) not null default 'ACTIVE' check (status in ('ACTIVE','DISPOSED')),
  disposed_on date,
  note varchar(500),
  created_at timestamptz not null default now()
);
create index on asset (person_id) where person_id is not null;
-- Çalışanın zimmet kaydı demirbaşa bağlanır; demirbaş zimmetlenince çalışanın özlüğünde de görünür
alter table person_asset add column asset_id bigint references asset(id);

-- Talep ve onay: tür tanım listesidir, onay zinciri türe göre Ayarlar'dan belirlenir.
alter table definition drop constraint definition_kind_check;
alter table definition add constraint definition_kind_check check (kind in ('PRODUCT_TYPE','UNIT','TICKET_TYPE','PAYMENT_METHOD','CUSTOMER_GROUP','TASK_TYPE','EXPENSE_TYPE','LEAVE_TYPE',
  'DOCUMENT_TYPE','EMPLOYMENT_TYPE','CONTRACT_TYPE','WORKSHOP_STAGE','FAULT_GROUP','KB_TOPIC','CUSTOMER_SOURCE','REQUEST_TYPE'));
alter table definition drop constraint definition_behavior_check;
alter table definition add constraint definition_behavior_check check (behavior in ('REPAIR','MAINTENANCE','OTHER','ANNUAL','PAID','UNPAID','COMP','REFERRAL','STAFF','PURCHASE'));

-- who: MANAGER talep edenin amiri, DEPT_HEAD ilgili birimin yöneticisi, BUDGET_OWNER bütçenin sahibi, USER belirli bir kullanıcı.
-- min_amount: adım yalnızca bu tutar ve üstündeki taleplerde devreye girer.
create table approval_rule (
  id bigint generated always as identity primary key,
  type_id bigint not null references definition(id) on delete cascade,
  step_no int not null check (step_no between 1 and 20),
  who varchar(12) not null check (who in ('MANAGER','DEPT_HEAD','BUDGET_OWNER','USER')),
  user_id bigint references app_user(id),
  min_amount numeric(15,2) not null default 0 check (min_amount >= 0),
  unique (type_id, step_no),
  check (who <> 'USER' or user_id is not null)
);

create table request (
  id bigint generated always as identity primary key,
  no varchar(20) not null unique,
  type_id bigint not null references definition(id),
  user_id bigint not null references app_user(id),
  person_id bigint references person(id),
  title varchar(200) not null,
  description varchar(2000),
  amount numeric(15,2) check (amount >= 0),
  needed_on date,
  use_kind varchar(10) check (use_kind in ('STOCK','CONSUME','ASSET','JOB')),
  department_id bigint references department(id),
  project_id bigint references project(id),
  ticket_id bigint references ticket(id),
  budget_id bigint references budget(id),
  status varchar(10) not null default 'PENDING' check (status in ('PENDING','APPROVED','REJECTED','CANCELLED','DONE')),
  purchase_id bigint references purchase(id),
  created_at timestamptz not null default now(),
  decided_at timestamptz
);
create index on request (user_id, id);
create index on request (status, id);
create index on request (budget_id) where budget_id is not null;

-- approver_user_id boşsa adımı herhangi bir yönetici karara bağlar (amiri bulunamayan ya da amiri kendisi olan talep).
create table request_step (
  id bigint generated always as identity primary key,
  request_id bigint not null references request(id) on delete cascade,
  step_no int not null,
  who varchar(12) not null,
  approver_user_id bigint references app_user(id),
  status varchar(10) not null default 'WAITING' check (status in ('WAITING','PENDING','APPROVED','REJECTED')),
  decided_at timestamptz,
  decided_by varchar(120),
  note varchar(500),
  unique (request_id, step_no)
);
create index on request_step (approver_user_id, status);
alter table purchase add column request_id bigint references request(id);

insert into definition (kind, name, behavior, sort, active) values ('REQUEST_TYPE', 'Satınalma talebi', 'PURCHASE', 1, true), ('REQUEST_TYPE', 'Genel talep', 'OTHER', 2, true);
insert into approval_rule (type_id, step_no, who) select id, 1, 'MANAGER' from definition where kind = 'REQUEST_TYPE';
insert into approval_rule (type_id, step_no, who) select id, 2, 'BUDGET_OWNER' from definition where kind = 'REQUEST_TYPE' and behavior = 'PURCHASE';

alter table comment drop constraint comment_entity_check;
alter table comment add constraint comment_entity_check check (entity in ('TASK','TICKET','SALE','INVOICE','CUSTOMER','CONTRACT','PURCHASE','DEVICE','CHEQUE','PAYMENT','REQUEST','ASSET','BUDGET'));
alter table attachment drop constraint attachment_entity_check;
alter table attachment add constraint attachment_entity_check check (entity in ('TASK','TICKET','PURCHASE','PERSON','PROJECT','CUSTOMER','PAYMENT','REQUEST','ASSET'));
