-- Yetki uygulama başınadır ve rol türü kalkar (kullanıcı kararı, 24 Aralık 2026): "her uygulama için ayrı yetki, uygulamanın içinde özel izin;
-- hazır yetki gelmesin, teknik servis yoksa teknisyen rolü de olmasın". Eski türlerin kayıt düzeyi kuralları özel izne döner.

-- Rolü atanmamış kullanıcı türünün hazır rolüne bağlanır; artık rolsüz kullanıcının yetkisi yoktur
update app_user u set access_role_id = (select r.id from access_role r where r.built_in and r.kind = u.role) where u.access_role_id is null;

-- Eski türün göremediği bölümler satır olarak durmasın (tür artık sınır koymuyor)
delete from access_role_area a using access_role r where r.id = a.role_id and r.kind = 'TECHNICIAN' and a.area not in ('servis','proje','ik');
delete from access_role_area a using access_role r where r.id = a.role_id and r.kind = 'MEMBER' and a.area not in ('proje','ik');
delete from access_role_area a using access_role r where r.id = a.role_id and r.kind = 'ADMIN';

alter table access_role_area drop constraint access_role_area_area_check;

-- Yeni bölümler: eski kapsayan bölümün düzeyini alır, kimsenin yetkisi daralmaz
insert into access_role_area (role_id, area, level) select role_id, n.area, level from access_role_area a, (values ('firsat'), ('destek')) n(area) where a.area = 'musteri' and a.level <> 'NONE' on conflict do nothing;
insert into access_role_area (role_id, area, level) select role_id, n.area, level from access_role_area a, (values ('abonelik'), ('kiralama'), ('pos')) n(area) where a.area = 'satis' and a.level <> 'NONE' on conflict do nothing;
-- Talep ve bilgi defteri herkese açıktı
insert into access_role_area (role_id, area, level) select r.id, n.area, case when r.kind = 'OFFICE' then 'FULL' else 'WRITE' end from access_role r, (values ('talep'), ('bilgi')) n(area) where r.kind <> 'ADMIN' on conflict do nothing;

create table access_role_perm (
  role_id bigint not null references access_role on delete cascade,
  perm varchar(40) not null,
  primary key (role_id, perm)
);
-- Ofis türündeki roller açık bölümlerinin bütün özel izinlerini alır (bugüne kadar hepsini yapabiliyorlardı)
insert into access_role_perm (role_id, perm)
select a.role_id, p.perm from access_role_area a join access_role r on r.id = a.role_id and r.kind = 'OFFICE'
join (values ('musteri','musteri.cari'), ('musteri','musteri.tahsilat'), ('musteri','musteri.devir'),
             ('servis','servis.hepsi'), ('servis','servis.ucret'),
             ('stok','stok.hareket'), ('stok','stok.maliyet'),
             ('satis','satis.fatura'), ('satis','satis.iade'), ('satis','satis.fiyat'),
             ('satinalma','satinalma.butce'), ('satinalma','satinalma.odeme'),
             ('finans','finans.hareket'), ('finans','finans.rapor'), ('finans','finans.muhasebe'),
             ('proje','proje.hepsi'), ('ik','ik.hepsi'), ('talep','talep.hepsi'), ('firsat','firsat.hepsi'),
             ('abonelik','abonelik.fatura'), ('pos','pos.gunsonu')) p(area, perm) on p.area = a.area
where a.level <> 'NONE';

-- Tür kalkar: yönetici ve diğerleri. Yönetici dışındaki hazır roller sıradan role döner; kullanıcısı olmayan silinir
alter table app_user drop constraint app_user_role_check;
update app_user set role = 'USER' where role <> 'ADMIN';
alter table app_user add constraint app_user_role_check check (role in ('ADMIN','USER'));
alter table access_role drop constraint access_role_kind_check;
delete from access_role r where r.built_in and r.kind <> 'ADMIN' and not exists (select 1 from app_user u where u.access_role_id = r.id);
update access_role set built_in = false where kind <> 'ADMIN';
update access_role set kind = 'USER' where kind <> 'ADMIN';
alter table access_role add constraint access_role_kind_check check (kind in ('ADMIN','USER'));
