-- Servis kaydının durumları ve geçişleri firmaya göre tanımlanır (Jira'daki iş akışı gibi).
-- category programın bildiği sınıftır (Ticket.Status); kurallar ona bakar, ekranda name görünür.
create table ticket_state (
  id bigint generated always as identity primary key,
  name varchar(60) not null,
  category varchar(20) not null check (category in ('OPEN','IN_PROGRESS','WAITING_PART','COMPLETED','CANCELLED')),
  sort int not null default 0,
  active boolean not null default true
);
create table ticket_transition (
  from_id bigint not null references ticket_state on delete cascade,
  to_id bigint not null references ticket_state on delete cascade,
  primary key (from_id, to_id)
);
insert into ticket_state (name, category, sort) values ('Açık', 'OPEN', 10), ('İşlemde', 'IN_PROGRESS', 20), ('Parça bekliyor', 'WAITING_PART', 30), ('Müşteri onayı bekliyor', 'WAITING_PART', 40),
  ('Tamamlandı', 'COMPLETED', 50), ('İptal edildi', 'CANCELLED', 60);
-- Varsayılan akış: açık ve işlemdeki kayıt her yere gider; bekleyen işleme döner ya da kapanır; tamamlanan yalnızca yeniden işleme alınır
insert into ticket_transition (from_id, to_id)
select a.id, b.id from ticket_state a, ticket_state b where a.id <> b.id and (
  (a.category = 'OPEN' and b.category <> 'OPEN')
  or (a.category = 'IN_PROGRESS' and b.category in ('WAITING_PART', 'COMPLETED', 'CANCELLED'))
  or (a.category = 'WAITING_PART' and b.category in ('IN_PROGRESS', 'COMPLETED', 'CANCELLED'))
  or (a.category = 'COMPLETED' and b.category = 'IN_PROGRESS'));
alter table ticket add column state_id bigint references ticket_state;
update ticket t set state_id = (select s.id from ticket_state s where s.category = t.status order by s.sort limit 1);
