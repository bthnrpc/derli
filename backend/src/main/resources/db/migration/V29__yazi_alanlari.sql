-- Bilgi defteri yazısının alanları türüne göre Ayarlar'dan tanımlanır (özel alan altyapısı).
alter table custom_field drop constraint custom_field_entity_check;
alter table custom_field add constraint custom_field_entity_check check (entity in ('TASK','PROJECT','TICKET','CUSTOMER','DEVICE','PERSON','CONTRACT','ARTICLE'));
