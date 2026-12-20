-- Satış bir sözleşmeye bağlanabilir (sözleşme kapsamında verilen toner, sarf gibi). Alan yalnızca Teknik servis modülü açıkken kullanılır.
alter table sale_order add column contract_id bigint references contract;
create index on sale_order (contract_id);
