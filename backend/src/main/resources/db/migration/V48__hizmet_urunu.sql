-- Ürün listesi ile stok takibi ayrılır (21 Aralık 2026): stoğu tutulmayan kalem hizmettir (işçilik, kurulum, danışmanlık gibi).
-- Satılır ve alınır ama miktarı izlenmez, stok hareketi yazılmaz. Stok modülü kapalı firmada hiçbir kalemin stoğu tutulmaz.
alter table product add column tracked boolean not null default true;

-- Ürün listesinde olmayan şey yalnız stoğa giremez; birimin kullanımına, demirbaşa ya da bir işe yazılabilir ("fuar standı" gibi).
alter table purchase_line drop constraint purchase_line_check;
alter table purchase_line add constraint purchase_line_check check (product_id is null or expense_type_id is null);
