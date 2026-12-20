-- Cari hesap ekstresi müşteriye e-postayla gönderilebilir.
alter table mail_log drop constraint mail_log_kind_check;
alter table mail_log add constraint mail_log_kind_check check (kind in ('INVOICE','SALE','TEST','CUSTOMER'));

-- Tevkifat kodları Ayarlar'dan yönetilir: yeni kod eklenir, oran güncellenir, kullanılmayan kapatılır.
-- Kesilmiş fatura kendi oranını sakladığı için oran değişikliği yalnızca yeni faturaları etkiler.
alter table withholding_code add column active boolean not null default true;

-- Geçerli KDV oranları; ürün ve satır formlarında oran bu listeden seçilir. Mevzuat değişince firma günceller.
alter table app_settings add column vat_rates varchar(60) not null default '0,1,10,20';
