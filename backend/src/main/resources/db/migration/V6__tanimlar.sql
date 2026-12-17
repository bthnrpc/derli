-- Müşterinin kendi düzenlediği listeler. behavior: yalnızca programın farklı davrandığı türlerde dolu.
create table definition (
  id bigint generated always as identity primary key,
  kind varchar(20) not null check (kind in ('PRODUCT_TYPE','UNIT','TICKET_TYPE','PAYMENT_METHOD','CUSTOMER_GROUP')),
  name varchar(80) not null,
  behavior varchar(20) check (behavior in ('REPAIR','MAINTENANCE','OTHER')),
  sort int not null default 0,
  active boolean not null default true,
  unique (kind, name)
);
insert into definition (kind, name, behavior, sort) values
  ('PRODUCT_TYPE', 'Yedek parça', null, 1), ('PRODUCT_TYPE', 'Sarf malzeme', null, 2), ('PRODUCT_TYPE', 'Cihaz', null, 3),
  ('UNIT', 'Adet', null, 1), ('UNIT', 'Kutu', null, 2), ('UNIT', 'Metre', null, 3), ('UNIT', 'Kilogram', null, 4),
  ('TICKET_TYPE', 'Arıza', 'REPAIR', 1), ('TICKET_TYPE', 'Periyodik bakım', 'MAINTENANCE', 2), ('TICKET_TYPE', 'Kurulum', 'OTHER', 3),
  ('PAYMENT_METHOD', 'Havale/EFT', null, 1), ('PAYMENT_METHOD', 'Nakit', null, 2), ('PAYMENT_METHOD', 'Kredi kartı', null, 3);

alter table product add column type_id bigint references definition;
update product p set type_id = d.id from definition d
  where d.kind = 'PRODUCT_TYPE' and d.name = case p.kind when 'PART' then 'Yedek parça' when 'CONSUMABLE' then 'Sarf malzeme' else 'Cihaz' end;
alter table product alter column type_id set not null;
alter table product drop column kind;

-- type: programın davranışı, type_id: müşterinin verdiği ad
alter table ticket drop constraint ticket_type_check;
update ticket set type = 'OTHER' where type = 'INSTALLATION';
alter table ticket add constraint ticket_type_check check (type in ('REPAIR','MAINTENANCE','OTHER'));
alter table ticket add column type_id bigint references definition;
update ticket t set type_id = d.id from definition d where d.kind = 'TICKET_TYPE' and d.behavior = t.type;
alter table ticket alter column type_id set not null;

alter table customer add column group_id bigint references definition;

-- Ödeme yöntemi adı harekete yazılır; tanım sonradan değişse de geçmiş değişmez
alter table ledger_entry drop constraint ledger_entry_type_check;
alter table ledger_entry add column method varchar(80);
update ledger_entry set method = case type when 'CASH' then 'Nakit' when 'BANK' then 'Havale/EFT' else 'Kredi kartı' end, type = 'PAYMENT'
  where type in ('CASH','BANK','CARD');
alter table ledger_entry add constraint ledger_entry_type_check check (type in ('INVOICE','INVOICE_CANCEL','PAYMENT','CHEQUE','CHEQUE_RETURN'));

-- Yeni planların başlangıç hali; boşsa yazılım şablonu
alter table app_settings add column plan_template jsonb;
