-- Otomasyon kuralları: "şu olunca şunu yap". Kural firmanın kendi veritabanındadır; neyin tetikleyeceği ve ne yapılacağı koddaki katalogdan seçilir.
create table automation_rule (
  id bigserial primary key,
  name varchar(160) not null,
  trigger_key varchar(40) not null,
  days int not null default 0,
  min_amount numeric(14,2),
  action varchar(20) not null,
  target varchar(10),
  target_id bigint,
  email varchar(200),
  subject varchar(200),
  message varchar(2000) not null,
  repeat_days int not null default 0,
  active boolean not null default true,
  created_at timestamptz not null default now(),
  last_run timestamptz,
  last_count int
);
-- Kuralın işlediği her kayıt: aynı kayıt için ikinci kez çalışmasın diye bakılır, ekranda "ne yaptı" diye gösterilir
create table automation_log (
  id bigserial primary key,
  rule_id bigint not null references automation_rule on delete cascade,
  entity varchar(30) not null,
  entity_id bigint not null,
  title varchar(300),
  result varchar(300) not null,
  ok boolean not null,
  created_at timestamptz not null default now()
);
create index on automation_log (rule_id, entity, entity_id, created_at desc);
create index on automation_log (rule_id, id desc);
