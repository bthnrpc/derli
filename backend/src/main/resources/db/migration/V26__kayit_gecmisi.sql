-- Her kaydın geçmişi: kim, ne zaman, ne yaptı. Program kendiliğinden yazar, elle girilmez ve silinmez.
create table activity (
  id bigint generated always as identity primary key,
  entity varchar(10) not null,
  entity_id bigint not null,
  at timestamptz not null default now(),
  by_user varchar(120) not null,
  message varchar(500) not null
);
create index on activity (entity, entity_id, id);
-- Not (yorum) artık satış, fatura, müşteri, sözleşme ve alışa da düşülebilir
alter table comment drop constraint comment_entity_check;
alter table comment add constraint comment_entity_check check (entity in ('TASK','TICKET','SALE','INVOICE','CUSTOMER','CONTRACT','PURCHASE'));
