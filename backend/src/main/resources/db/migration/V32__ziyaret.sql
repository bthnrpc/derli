-- Bir ziyarette birden fazla cihaza bakılabilir: her cihazın kendi servis kaydı olur (garanti, sözleşme, sayaç ve arıza geçmişi cihaza göre tutulur),
-- aynı ziyaretin kayıtları visit_no ile birbirine bağlanır.
alter table ticket add column visit_no varchar(40);
create index on ticket (visit_no);
