-- Çek ve senet de tahsilat gibi bir faturaya, satışa ya da servis kaydına bağlanabilir. Çek karşılıksız çıkar ya da iade edilirse
-- aynı bağlantıyla borç geri yazılır, böylece o belgenin borcu yeniden açılır.
alter table cheque add column link_kind varchar(10) check (link_kind in ('INVOICE','SALE','TICKET'));
alter table cheque add column link_id bigint;
