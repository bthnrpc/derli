-- Şirket (ayrı vergi numarası) ve şube (ayrı dükkân, kasa, ekip). Her kurulumda en az bir şirket ve bir şube vardır;
-- tek şubeli firmada kullanıcı bunu hiç görmez. Müşteri ve ürün kartı ortaktır, aşağıdaki kayıtlar şubeye bağlıdır.
create table company (
  id bigint generated always as identity primary key,
  name varchar(160) not null,
  tax_no varchar(11),
  tax_office varchar(80),
  address varchar(400),
  active boolean not null default true
);
create table branch (
  id bigint generated always as identity primary key,
  company_id bigint not null references company,
  name varchar(120) not null,
  active boolean not null default true,
  unique (company_id, name)
);
insert into company (name) select coalesce(nullif((select company_name from app_settings limit 1), ''), 'Şirket');
insert into branch (company_id, name) select id, 'Merkez' from company;
-- Kullanıcının görebildiği şubeler; hiç satırı yoksa hepsini görür
create table app_user_branch (
  user_id bigint not null references app_user on delete cascade,
  branch_id bigint not null references branch,
  primary key (user_id, branch_id)
);
-- Şubesi verilmeden eklenen kayıt ilk şubeye yazılır (istek dışı işler, eski araçlar)
create function fill_branch() returns trigger language plpgsql as $$
begin
  if new.branch_id is null then new.branch_id := (select min(id) from branch); end if;
  return new;
end $$;
do $$
declare t text;
begin
  foreach t in array array['ticket', 'invoice', 'purchase', 'cheque', 'money_account'] loop
    execute format('alter table %I add column branch_id bigint references branch', t);
    execute format('update %I set branch_id = (select min(id) from branch)', t);
    execute format('alter table %I alter column branch_id set not null', t);
    execute format('create index on %I (branch_id)', t);
    execute format('create trigger %I before insert on %I for each row execute function fill_branch()', t || '_branch', t);
  end loop;
end $$;
