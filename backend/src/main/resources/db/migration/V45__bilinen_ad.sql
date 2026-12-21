-- Bilinen ad: firmanın müşteriyi günlük işte tanıdığı ad. Faturadaki resmî unvan farklı olabilir
-- ("Türkiye Diyanet Vakfı Keçiören Şubesi" unvanlı müşteri "İrfaniye Kuran Kursu" diye bilinir); aynı unvanlı iki müşteriyi de ayırır.
alter table customer add column alias varchar(120);
alter table customer drop column search;
alter table customer add column search text generated always as (tr_norm(title || ' ' || coalesce(alias, '') || ' ' || coalesce(phone, '') || ' ' || coalesce(tax_no, '') || ' ' || coalesce(city, ''))) stored;
