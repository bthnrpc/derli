-- İşçilik iki yoldan ücretlenir: saat ücreti x çalışılan süre, ya da doğrudan yazılan toplam işçilik ücreti (labor_fee doluysa o geçerlidir).
alter table ticket add column labor_fee numeric(15,2);
