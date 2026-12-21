-- Firma başına modül seçimi: kurulumun izin verdiği modüllerden hangilerinin açık olduğu. Satırı olmayan modül açıktır
-- (eski kurulumlarda hiçbir şey değişmez). Kapatmak veri silmez.
create table module_choice (
  key varchar(30) primary key,
  open boolean not null
);

-- Ortak bulutta firmanın anlaşmasındaki ücretli modüller (virgülle) ve kayıtta seçtiği sektör paketi. Yalnızca ana veritabanında dolar.
alter table tenant add column paid_modules varchar(300) not null default '';
alter table tenant add column pack varchar(40);
