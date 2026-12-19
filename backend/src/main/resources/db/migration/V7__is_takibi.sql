-- Çalışan: yalnızca üyesi olduğu projelerin işlerini görür
alter table app_user drop constraint app_user_role_check;
alter table app_user add constraint app_user_role_check check (role in ('ADMIN','OFFICE','TECHNICIAN','MEMBER'));

alter table definition drop constraint definition_kind_check;
alter table definition add constraint definition_kind_check check (kind in ('PRODUCT_TYPE','UNIT','TICKET_TYPE','PAYMENT_METHOD','CUSTOMER_GROUP','TASK_TYPE'));
insert into definition (kind, name, sort) values ('TASK_TYPE', 'Görev', 1), ('TASK_TYPE', 'Hata', 2), ('TASK_TYPE', 'İyileştirme', 3), ('TASK_TYPE', 'İş paketi', 4);

-- Plandaki kişi ile uygulamaya giren kullanıcı eşleşirse iş doğrudan ona atanır
alter table person add column user_id bigint references app_user;

create table project (
  id bigint generated always as identity primary key,
  version bigint not null default 0,
  key varchar(10) not null unique,
  name varchar(200) not null,
  kind varchar(20) not null default 'PROJECT' check (kind in ('PROJECT','MAINTENANCE')),
  status varchar(20) not null default 'ACTIVE' check (status in ('ACTIVE','DONE')),
  customer_id bigint references customer,
  description varchar(4000),
  start_on date,
  due_on date,
  plan_id bigint unique references plan,
  source_id bigint references project,
  next_no int not null default 1,
  created_at timestamptz not null default now()
);
create table project_member (
  project_id bigint not null references project,
  user_id bigint not null references app_user,
  primary key (project_id, user_id)
);
-- Her projenin kendi durum akışı; category programın davranışını belirler
create table project_status (
  id bigint generated always as identity primary key,
  project_id bigint not null references project,
  name varchar(60) not null,
  category varchar(10) not null check (category in ('TODO','DOING','DONE')),
  sort int not null,
  unique (project_id, name)
);

create table task (
  id bigint generated always as identity primary key,
  version bigint not null default 0,
  project_id bigint not null references project,
  no int not null,
  parent_id bigint references task,
  title varchar(300) not null,
  description varchar(20000),
  type_id bigint not null references definition,
  priority varchar(10) not null default 'NORMAL' check (priority in ('LOW','NORMAL','HIGH','URGENT')),
  status_id bigint not null references project_status,
  assignee_id bigint references app_user,
  reporter_id bigint not null references app_user,
  start_on date,
  due_on date,
  effort numeric(10,2) check (effort >= 0),
  progress int not null default 0 check (progress between 0 and 100),
  labels varchar(400) not null default '',
  sort double precision not null,
  plan_item varchar(40),
  plan_stage varchar(40),
  planned_start date,
  planned_finish date,
  created_at timestamptz not null default now(),
  done_at timestamptz,
  unique (project_id, no)
);
create index on task (assignee_id);
create index on task (parent_id);
create unique index task_plan_row on task (project_id, plan_item, coalesce(plan_stage, '')) where plan_item is not null;

-- BLOCKS: from biterse to bitebilir
create table task_link (
  id bigint generated always as identity primary key,
  from_id bigint not null references task on delete cascade,
  to_id bigint not null references task on delete cascade,
  kind varchar(12) not null check (kind in ('BLOCKS','RELATES','DUPLICATES')),
  unique (from_id, to_id, kind),
  check (from_id <> to_id)
);
create index on task_link (to_id);
create table task_watcher (
  task_id bigint not null references task on delete cascade,
  user_id bigint not null references app_user,
  primary key (task_id, user_id)
);
create table task_event (
  id bigint generated always as identity primary key,
  task_id bigint not null references task on delete cascade,
  at timestamptz not null default now(),
  by_user varchar(120) not null,
  message varchar(500) not null
);
create index on task_event (task_id);

alter table work_log add column task_id bigint references task;
create index on work_log (task_id);

-- Yorum ve dosya ortak altyapıdır: iş (TASK) ve servis kaydı (TICKET) aynısını kullanır
create table comment (
  id bigint generated always as identity primary key,
  entity varchar(10) not null check (entity in ('TASK','TICKET')),
  entity_id bigint not null,
  user_id bigint not null references app_user,
  body varchar(10000) not null,
  created_at timestamptz not null default now()
);
create index on comment (entity, entity_id);
create table attachment (
  id bigint generated always as identity primary key,
  entity varchar(10) not null check (entity in ('TASK','TICKET','PURCHASE')),
  entity_id bigint not null,
  user_id bigint not null references app_user,
  name varchar(255) not null,
  content_type varchar(120) not null,
  size bigint not null,
  storage_key varchar(60) not null unique,
  created_at timestamptz not null default now()
);
create index on attachment (entity, entity_id);
create table notification (
  id bigint generated always as identity primary key,
  user_id bigint not null references app_user,
  message varchar(400) not null,
  link varchar(200) not null,
  seen boolean not null default false,
  created_at timestamptz not null default now()
);
create index on notification (user_id, seen);

create view task_row as
select t.id, t.version, t.project_id, p.key || '-' || t.no as code, p.name as project_name, t.no, t.parent_id, t.title, t.type_id, t.priority, t.status_id,
       s.name as status_name, s.category, t.assignee_id, a.full_name as assignee_name, r.full_name as reporter_name, t.start_on, t.due_on, t.effort, t.progress,
       t.labels, t.sort, t.planned_start, t.planned_finish, t.plan_item, t.created_at, t.done_at,
       exists (select 1 from task_link l join task b on b.id = l.from_id join project_status bs on bs.id = b.status_id
               where l.to_id = t.id and l.kind = 'BLOCKS' and bs.category <> 'DONE') as blocked,
       (select count(*) from task c where c.parent_id = t.id) as children,
       (select count(*) from comment c where c.entity = 'TASK' and c.entity_id = t.id) as comments,
       (select count(*) from attachment f where f.entity = 'TASK' and f.entity_id = t.id) as files
from task t join project p on p.id = t.project_id join project_status s on s.id = t.status_id
  left join app_user a on a.id = t.assignee_id join app_user r on r.id = t.reporter_id;
