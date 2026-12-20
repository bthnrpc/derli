-- Listelerde arama: Türkçe harf ve büyük küçük harf duyarsız metin her aramada her satır için yeniden hesaplanıyordu
-- (20.000 servis kaydında tek tarama 250 ms). Aranacak metin kayıtla birlikte saklanır; kayıt değişince veritabanı kendisi günceller.
alter table ticket add column search text generated always as (tr_norm(no || ' ' || coalesce(item_name, '') || ' ' || complaint || ' ' || coalesce(shelf, ''))) stored;
alter table customer add column search text generated always as (tr_norm(title || ' ' || coalesce(phone, '') || ' ' || coalesce(tax_no, '') || ' ' || coalesce(city, ''))) stored;
alter table device add column search text generated always as (tr_norm(brand || ' ' || model || ' ' || serial_no || ' ' || coalesce(location, '') || ' ' || coalesce(bought_from, ''))) stored;
alter table invoice add column search text generated always as (tr_norm(coalesce(no, '') || ' ' || coalesce(source_ref, ''))) stored;
alter table sale_order add column search text generated always as (tr_norm(no)) stored;
alter table product add column search text generated always as (tr_norm(name || ' ' || sku)) stored;
alter table purchase add column search text generated always as (tr_norm(no || ' ' || coalesce(note, ''))) stored;
alter table supplier add column search text generated always as (tr_norm(title)) stored;
alter table cheque add column search text generated always as (tr_norm(serial_no || ' ' || coalesce(bank, '') || ' ' || coalesce(drawer, ''))) stored;
alter table firm_group add column search text generated always as (tr_norm(name)) stored;
alter table customer_site add column search text generated always as (tr_norm(name)) stored;
