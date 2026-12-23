-- Fatura kesilmeden cariye yazılan işin adı "cari satış" ve "cari servis"tir (kullanıcı kararı, 24 Aralık 2026); "faturasız" kelimesi ekranda,
-- ekstrede ve geçmişte kullanılmaz. Eski kayıtların açıklamaları ve geçmiş satırları yeni ada çevrilir; tutarlar ve türler değişmez.
update ledger_entry set note = replace(replace(note, 'Faturasız satış', 'Cari satış'), 'Faturasız servis', 'Cari servis') where note like 'Faturasız s%';
update ledger_entry set note = 'Cari satışta KDV kaldırıldı' where note = 'Faturasız işte KDV kaldırıldı';
update activity set message = replace(replace(replace(replace(replace(message, 'Faturasız tamamlandı', 'Cari satış olarak tamamlandı'), 'faturasız kapatıldı', 'cari servis olarak kapatıldı'),
  ', faturasız', ', cari satış'), 'Faturasız satış', 'Cari satış'), 'Faturasız servis', 'Cari servis') where message ilike '%faturasız%';
update ticket_event set message = replace(replace(message, 'Faturasız kapatıldı', 'Cari servis olarak kapatıldı'), 'Faturasız kapatma geri alındı', 'Cari servis kapatması geri alındı') where message like 'Faturasız%';
