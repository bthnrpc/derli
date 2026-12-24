-- Tanıtım sayfasının alt bilgisinde ve "kendi sunucunuza kurulum" kutusunda gösterilen iletişim bilgisi;
-- yalnızca ana veritabanında dolar, ana adresin yöneticisi yazar. Boş olan gösterilmez.
alter table app_settings add column contact_email varchar(200);
alter table app_settings add column contact_phone varchar(40);
