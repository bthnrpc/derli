-- Tek satırlık uygulama ayarları; ekrandan değiştirilir
create table app_settings (
  id int primary key default 1 check (id = 1),
  company_name varchar(200) not null default '',
  hourly_rate numeric(15,2) not null default 750 check (hourly_rate >= 0),
  labor_vat_rate int not null default 20 check (labor_vat_rate between 0 and 100),
  low_stock_default numeric(15,3) not null default 5 check (low_stock_default >= 0),
  maintenance_notice_days int not null default 7 check (maintenance_notice_days between 0 and 365),
  cheque_notice_days int not null default 7 check (cheque_notice_days between 0 and 365),
  payment_days int not null default 30 check (payment_days between 0 and 365)
);
insert into app_settings (id) values (1);

-- Boş = genel ayar geçerli, 0 = bu ürün için uyarma
alter table product alter column min_stock drop not null;
alter table product alter column min_stock drop default;
update product set min_stock = null where min_stock = 0;
