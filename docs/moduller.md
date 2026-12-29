# Çekirdek ERP ve sektör modülleri

Derli iki katmandır. **Çekirdek** her firmada aynıdır. **Sektör modülü** o işe özel ekranları ekler ve çekirdeği kullanır.

| Katman | Modül | İçerik | Anahtar |
|---|---|---|---|
| Çekirdek | Müşteriler | Kart, bakiye, hareketler | her pakette |
| Çekirdek | İnsan kaynakları | Çalışan, organizasyon; `personel` açıksa puantaj, mesai, izin, özlük, zimmet | her pakette + `personel` |
| Çekirdek | Stok | Ürün, hareket, sayım, sipariş önerisi | `stok` |
| Çekirdek | Satış ve alış | Fatura, alış, gider, tedarikçi, e-Fatura | `satis` (stok ister) |
| Çekirdek | Finans | Kasa, banka, nakit akışı, çek/senet, kazanç, muhasebe aktarımı | `satis` |
| Çekirdek | Projeler | Plan, iş takibi, şablonlar | `proje` |
| Sektör | Teknik servis | Yerinde ve atölyede onarım, cihaz, sayaç, sözleşme | `servis` |

| Çekirdek | Talep ve onay | Talep, onay zinciri, masraf | `talep` |
| Çekirdek | Fırsat takibi | Satışa dönmemiş işler, aşamalar, pano | `firsat` |
| Çekirdek | Abonelik | Düzenli faturalanan işler | `abonelik` (satış ister) |
| Çekirdek | Kiralama | Kiraya verilen ürünler, kira faturası | `kiralama` (abonelik ve stok ister) |
| Çekirdek | Satış noktası | Tezgâhta hızlı satış ve tahsilat | `pos` (satış ister) |
| Çekirdek | Yardım masası | Müşteri soruları, açık form | `destek` |

Varsayılan: `DERLI_MODULES=servis,stok,satis,proje,personel,talep,firsat,abonelik,kiralama,pos,destek,uretim,portal,isealim,performans`. Kapalı modül menüde görünmez **ve** sunucu isteği reddeder. Kapatmak veri silmez. Güncel katalog, bağımlılıklar ve uygulama içi ek özellikler (`fiyat-listesi`, `sevk`) için `docs/mimari.md` 1., 8. ve 9. bölümlere bakın; bu tablo özettir.

## Kural: çekirdek, sektörü bilmez

Çekirdek paketleri `service`, `device` ve `contract` paketlerini içeri alamaz; `ArchitectureTests` bunu testlerde denetler. Tek istisna, ana ekranda ikisini bir araya getiren `dashboard` paketidir.

Bilinen eksik: `customer` (verilenler listesi), `settings` (kullanılan tanımlar) ve `staff` (işe yazılan süreler) bazı SQL sorgularında servis tablolarına bakıyor. Yeni sektör modülü gelirken ayrılmalı.

## Yeni sektör modülü nasıl eklenir?

1. Kendi paketi ve kendi tabloları (`V<n>__<sektör>.sql`).
2. Anahtarı `Modules` içine, uçları `NEEDS` listesine, paketi `ArchitectureTests.SECTOR` kümesine yazılır.
3. Kaydı için `RecordAccess` uygular: yorum, dosya ve özel alan altyapısı hazır gelir (tablolardaki tür listesine de eklenir).
4. Müşteri, stok, fatura, kasa ve çalışan için çekirdeğin servislerini kullanır (`InvoiceService`, `StockService`, `MoneyService`), kendi kopyasını yazmaz.
5. Arayüzde `modules.tsx`'e `sector: true` ile eklenir.

## Önce ayar, sonra kod

Bir sektörün ihtiyacı çoğu zaman yeni modül istemez. Sırayla bakılır:

1. Tanım listeleri (iş türü, servis türü, gider türü...)
2. Özel alanlar (iş, proje, servis kaydı, cihaz, müşteri, çalışan)
3. Proje şablonu (durumlar, iş türleri, hazır işler, görevler)
4. Yetmiyorsa sektör modülü

## Aday sektörler (yapılmadı, müşterisi çıkınca)

| Sektör | Çekirdekten gelen | Yazılması gereken |
|---|---|---|
| Mimarlık, mühendislik | Proje, plan, şablon, fatura | Hakediş, çizim revizyonu |
| Üretim, fabrika | Stok, alış, İK, makine bakımı (servis) | Ürün ağacı, iş emri, üretim maliyeti |
| Sağlık | Müşteri, fatura, stok, İK | Randevu, hasta dosyası. Sağlık verisi özel niteliklidir: KVKK ve mevzuat incelemesi yapılmadan başlanmaz |

## Lisans

İmzalı lisans dosyası (firma, modüller, kullanıcı sayısı, bitiş) henüz yok; modülü kurulumu yapan belirler. Müşterinin kendi sunucusunda internet olmadan da çalışmalı. Süre bitince öneri: salt okunur kalması. Müşteri kendi verisine her zaman erişir.
