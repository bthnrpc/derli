-- Müşteri cihazı nereden: bizden satın alındı (SOLD), başka yerden alınmış (OTHER); boşsa belirtilmemiş.
-- Bizden kiralanan cihaz zaten ownership = RENTED ile tutulur.
alter table device add column origin varchar(10) check (origin in ('SOLD','OTHER'));
alter table device add column bought_from varchar(120);
alter table device add column sale_id bigint references sale_order;
