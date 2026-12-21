-- Borcun yaşı dilimlerinin sınırları (ay, virgülle). Hazır süzgeç ve Finans'taki özet bu sınırlardan üretilir; firma Ayarlar > Müşteriler'den değiştirir.
alter table app_settings add column aging_months varchar(60) not null default '3,12,36';
