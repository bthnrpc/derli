-- Yapay zekâya ve "kişisel alanları gizle" ile açılan bağlantılara verilmeyecek bilgi grupları; firma Ayarlar'dan seçer.
alter table assistant_config add column hidden_groups varchar(300) not null default 'iletisim,adres,kimlik,banka,not';

-- Her zaman gizlenecek sözler (her satıra bir tane): soruda ve yapay zekâya giden kayıtlarda geçtiği yerde yer tutucuya çevrilir.
alter table assistant_config add column hidden_words text;
