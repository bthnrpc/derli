-- Soruyla sor kutusunun yapay zekâ sağlayıcısı firma başına seçilir: Claude ya da OpenAI uyumlu bir adres (başka sağlayıcı ya da firmanın kendi yerel modeli).
alter table assistant_config add column provider varchar(20) not null default 'claude';
alter table assistant_config add column base_url varchar(300);
alter table assistant_config add column model varchar(120);

-- Kutunun çalışma şekli. yonlendir (varsayılan): yapay zekâya yalnızca soru cümlesi gider, kayıt gitmez; yapay zekâ hangi ekranın açılacağını söyler.
-- cevap: yapay zekâ kayıtlara bakıp cevabı kendisi yazar; cevap için gereken kayıtlar ona gönderilir.
alter table assistant_config add column mode varchar(20) not null default 'yonlendir';
