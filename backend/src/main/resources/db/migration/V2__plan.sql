-- Kaba plan ve senaryoları. Plan içeriği esnek parametrelerden oluştuğu için tek belge olarak saklanır;
-- göreve dökülen işler ileride ilişkisel tablolarda tutulacak.
create table plan (
  id bigint generated always as identity primary key,
  version bigint not null default 0,
  name varchar(200) not null,
  parent_id bigint references plan,
  finish_on date,
  data jsonb not null,
  archived boolean not null default false,
  updated_at timestamptz not null,
  updated_by varchar(120) not null
);
create index on plan (parent_id);
