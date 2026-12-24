-- Fiyat farkı: iade satırı ürün geri gelmeden yalnızca birim fiyattan düşülen tutarı taşıyabilir; iade edilebilir adedi tüketmez, stoğa dokunmaz.
alter table invoice_return_line add column price_diff boolean not null default false;
