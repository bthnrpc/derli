# Odoo 19 incelemesi

Yerel `odoo:19` imajındaki Community modülleri okunarak çıkarıldı. Kod alınmadı; yalnızca iş kuralları ve herkese açık resmî kodlar esas alındı.

## İlk sürüme alınanlar

| Odoo'daki konu | Derli'deki karşılığı | Bilinçli fark |
|---|---|---|
| Ortalama maliyet (stock_account) | `AverageCost` | Stok eksiye düşemez, Odoo izin veriyor |
| KDV'yi toplamdan yuvarlama (account) | `InvoiceTotals` | Tek yöntem, seçenek yok |
| GİB tevkifat kodları (l10n_tr) | `withholding_code` tablosu | Yalnızca hizmetle ilgili 6 kod |
| VKN / TCKN doğrulama | `TaxNumber` | |
| Garantide satış fiyatı sıfır (repair) | Servis kapsamı | Sözleşme kapsamı da eklendi, işçilik ve parça ayrı |
| Periyodik bakım (maintenance) | Cihazda bakım aralığı | Kayıt kapanınca sonraki tarih ilerler |
| Arızalar arası süre (maintenance) | `FailureStats` | İlk ve son arıza arası esas alınır |
| En az / hedef stok (orderpoint) | Sipariş önerisi | Otomatik sipariş yok |
| Vade, risk limiti (account) | Müşteri kartı, gecikmiş alacak | Limit engellemez, uyarır |
| Çek takibi (l10n_latam_check) | `cheque` | Portföy, ciro, banka, karşılıksız, iade |

Odoo'da olmayıp eklenen: **sayaçlı kopya başı sözleşme** ve aylık faturalaması.

## Sonraki sürümler için not edilenler

- Mesai kuralları (hr_attendance): günlük/haftalık eşik, tolerans, çarpan. Türkiye için 45 saat kuralı ayrıca tasarlanacak.
- İzin hak edişi (hr_holidays): kıdeme göre kademe, devir.
- Fiyat listeleri (product): müşteriye ve adede göre fiyat.
- e-Fatura UBL-TR ve e-İrsaliye (l10n_tr_nilvera): alan ve senaryo listesi referans olur, bağlantı özel entegratörle yapılır.
- Vergi dairesi listesi, taksitli vade.

## Bilerek alınmayanlar

Genel muhasebe, üretim, e-ticaret, çoklu para birimi, çoklu depo. İhtiyaç doğarsa ayrı modül olarak ele alınır.
