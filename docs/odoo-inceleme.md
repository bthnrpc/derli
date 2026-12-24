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

## 24 Aralık 2026'da alınanlar

Odoo'daki modül incelenip iş kuralı sadeleştirilerek sıfırdan yazıldı (kod alınmadı). Ayrıntı `docs/mimari.md` 8. ve 9. bölümde.

| Odoo | Derlip'te | Sadeleştirme |
|---|---|---|
| `crm` (crm.lead, crm.stage, kaybetme nedeni) | Fırsat takibi | Aday ile fırsat ayrımı yok; ekip, puanlama, e-posta yok. Aşama tanım listesi; kazanıldı ayrı aşama değil durum |
| `product` fiyat listesi (pricelist.item) | Fiyat listeleri (ek özellik) | Kural: ürün, tür ya da hepsi; en az adet; tarih; sabit fiyat ya da yüzde. Formül, başka listeye dayanma, para birimi yok |
| `hr_expense` | Masraf (talep türü) | Ayrı masraf raporu yok; ortak onay zincirinden geçer, onaylanınca ödenir. Şirket kartıyla ödeme, yeniden faturalama yok |
| `account` iade faturası (credit note) | İade ve fiyat farkı | Yalnızca kesilmiş faturanın kalemlerinden; serbest alacak dekontu yok |
| `stock` teslimat (stock.picking) | Sevk irsaliyesi (ek özellik) | Stok satışta düşer, irsaliye belgedir; rota, paket, çoklu depo ve konum yok, yalnızca üründe raf yeri |
| `point_of_sale` | Satış noktası | Oturum ve kasa sayımı, çevrimdışı çalışma, parçalı ödeme yok; satış ve tahsilat normal kayıtlardır |
| `sale_subscription` (Enterprise, yerel kurulumda yok; belgelerinden) | Abonelik | Plan şablonu, otomatik ödeme, yükseltme yok; dönem düğmeyle faturalanır |
| `sale_renting` (Enterprise, belgelerinden) | Kiralama | Saatlik ve günlük fiyat, takvim yok; kira dönemliktir ve abonelikle faturalanır |
| `helpdesk` (Enterprise, belgelerinden) | Yardım masası | Ekip, SLA politikaları, e-postadan talep yok; tek süre hedefi, açık form ve izleme sayfası var |
| Ortak (res.partner müşteri ve tedarikçi) | Kartların bağlanması ve mahsup | Kartlar birleştirilmedi; bağlandı |

## Sonraki sürümler için not edilenler

- Mesai kuralları (hr_attendance): günlük/haftalık eşik, tolerans, çarpan. Türkiye için 45 saat kuralı ayrıca tasarlanacak.
- İzin hak edişi (hr_holidays): kıdeme göre kademe, devir.
- e-Fatura UBL-TR ve e-İrsaliye (l10n_tr_nilvera): alan ve senaryo listesi referans olur, bağlantı özel entegratörle yapılır.
- Vergi dairesi listesi, taksitli vade.

## Bilerek alınmayanlar

Genel muhasebe, üretim, e-ticaret, çoklu para birimi, çoklu depo. İhtiyaç doğarsa ayrı modül olarak ele alınır.
