-- Dördüncü yetki düzeyi: FULL, düzenlemenin üstüne silme ve iptal. Hazır roller tam yetkilidir.
alter table access_role_area drop constraint access_role_area_level_check;
alter table access_role_area add constraint access_role_area_level_check check (level in ('NONE','READ','WRITE','FULL'));
update access_role_area a set level = 'FULL' from access_role r where r.id = a.role_id and r.built_in and a.level = 'WRITE';
