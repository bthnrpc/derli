-- Uzmanlık ekibi: hangi işin türünü kimin yapabileceğini belirler (ör. Analist)
create table work_team (
  id bigint generated always as identity primary key,
  name varchar(80) not null unique
);

-- Planlardan bağımsız ortak kişi listesi. skills: [{"teamId":1,"power":0.7}]
create table person (
  id bigint generated always as identity primary key,
  name varchar(120) not null,
  annual_leave_days int not null default 14 check (annual_leave_days between 0 and 200),
  skills jsonb not null default '[]',
  leaves jsonb not null default '[]',
  active boolean not null default true
);

alter table plan add column kind varchar(10) not null default 'ROUGH' check (kind in ('ROUGH', 'DETAIL'));
-- Detaylı planın çıktığı kaba plan
alter table plan add column source_id bigint references plan;

-- Azalan katkı tek katsayıya indi: ikinci kişinin katkısı da (iki kişilik iş - 1) aynı yüzdeden gelir
update plan set data = regexp_replace(data::text, '"decay": [^,}]+, "overlap": ([^,}]+), "pairOutput": 1\.([0-9]+)',
                                      '"decay": 0.\2, "overlap": \1', 'g')::jsonb;
