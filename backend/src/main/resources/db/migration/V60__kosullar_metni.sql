-- Ortak bulutun kullanım koşulları ve kişisel veri aydınlatma metni; yalnızca ana veritabanında dolar, ana adresin yöneticisi yazar.
-- Boşken kayıt formunda onay kutusu ve bağlantılar çıkmaz.
alter table app_settings add column terms_text text;
alter table app_settings add column privacy_text text;
