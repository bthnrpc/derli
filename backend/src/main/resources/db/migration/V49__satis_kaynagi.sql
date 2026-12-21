-- Satışın kaynağı (21 Aralık 2026): para isteyen her sektör modülü işini satışa bırakır, satış onu faturalar (Odoo'daki satış siparişi mantığı).
-- source_kind kaynağın türüdür ve faturanın kaynağıyla aynı addır (SERVICE gibi); satış bu türün anlamını bilmez, yalnızca saklar ve gösterir.
-- Bir kaynağın tek satışı olur; iş yeniden faturalanırsa aynı satış canlandırılır.
alter table sale_order add column source_kind varchar(20);
alter table sale_order add column source_id bigint;
alter table sale_order add column source_no varchar(40);
create unique index sale_order_source on sale_order (source_kind, source_id) where source_kind is not null;
