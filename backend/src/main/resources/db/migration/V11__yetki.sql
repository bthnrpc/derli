-- Yöneticinin tanımladığı roller. kind, rolün türüdür: kayıt düzeyindeki kurallar (teknisyen yalnız kendi işini görür gibi) türe bağlıdır.
-- Alan düzeyi: NONE görmez, READ görür, WRITE düzenler. Hazır dört rol değiştirilemez.
create table access_role (
  id bigint generated always as identity primary key,
  name varchar(80) not null unique,
  kind varchar(20) not null check (kind in ('ADMIN','OFFICE','TECHNICIAN','MEMBER')),
  built_in boolean not null default false
);
create table access_role_area (
  role_id bigint not null references access_role on delete cascade,
  area varchar(20) not null check (area in ('musteri','servis','stok','satis','finans','proje','ik')),
  level varchar(10) not null check (level in ('NONE','READ','WRITE')),
  primary key (role_id, area)
);
insert into access_role (name, kind, built_in) values ('Yönetici', 'ADMIN', true), ('Ofis', 'OFFICE', true), ('Teknisyen', 'TECHNICIAN', true), ('Çalışan', 'MEMBER', true);
insert into access_role_area (role_id, area, level)
select r.id, a.area, 'WRITE' from access_role r
cross join (values ('musteri'), ('servis'), ('stok'), ('satis'), ('finans'), ('proje'), ('ik')) a(area)
where r.kind in ('ADMIN', 'OFFICE') or (r.kind = 'TECHNICIAN' and a.area in ('servis', 'proje', 'ik')) or (r.kind = 'MEMBER' and a.area in ('proje', 'ik'));
alter table app_user add column access_role_id bigint references access_role;
update app_user u set access_role_id = (select r.id from access_role r where r.built_in and r.kind = u.role);
