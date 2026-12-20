-- Kiraya verilen cihaz: stoktaki ürün müşteriye kiralanınca satılabilir stoktan çıkar, cihaz kartı olur ve "bizim, kirada" diye izlenir.
-- Mülkiyet bizde kalır; geri dönünce stoğa aynı maliyetle girer.
alter table device add column ownership varchar(20) not null default 'CUSTOMER' check (ownership in ('CUSTOMER','RENTED','RETURNED'));
alter table device add column product_id bigint references product;
alter table device add column rent_cost numeric(15,4);
create index on device (product_id);
alter table stock_move drop constraint stock_move_type_check;
alter table stock_move add constraint stock_move_type_check check (type in ('PURCHASE','SALE','SERVICE','RETURN','COUNT','TRANSFER','RENTAL'));
