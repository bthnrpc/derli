# CLAUDE.md

Derli: teknik servis + stok + ön muhasebe + (sırada) proje yönetimi. Jira ve Odoo'nun sade, modüler, telefondan rahat kullanılan alternatifi. Çalıştırma ve ayarlar README.md'de.

**Her oturumun sonunda "Şu an neredeyiz" bölümünü güncelle.** Yeni oturum buradan devam eder.

## Şu an neredeyiz (17 Aralık 2026)

Çalışan modüller: **Servis** (kayıt, pano, cihaz, sayaç, sözleşme), **Projeler** (kaba plan, detaylı plan, kişiler/ekipler), **Müşteriler**, **Stok**, **Satış** (fatura, ödeme durumu, çek/senet), **Ayarlar** (modül modül değerler ve tanım listeleri).

- Arayüz kullanıcı isteğiyle baştan yapıldı: ana ekranda modül kartları, sol menü yok, tam genişlik, formlar ayrı sayfa (popup yok), grafikler ve filtreler. Bu kararlardan geri dönme.
- Yerel deneme: `admin`, `ofis`, `mehmet`, `ayse`; şifre `derli-demo`. Örnek veri: `tools/demo.py`, `tools/demo_proje.py`.
- Müşteri sunumu: https://claude.ai/artifact/7vJbRL24YV4BqNHK7Ehtgq. **Ekran görüntüleri eski arayüze ait, yenilenmeli.**
- Gerçek telefonda ve gerçek müşteri verisiyle henüz denenmedi. Henüz commit yok.

**Sıradaki iş:** Jira karşılığı iş takibi (`docs/proje-modulu.md`) ve detaylı planı göreve dökme. Sonra: servis/iş için fotoğraf ve dosya eki, tedarikçi ve alış faturası, yöneticiye PDF/Excel raporu, maliyet, imzalı lisans dosyası.

Kullanıcıdan beklenenler: pilot firmanın muhasebe programı ve e-Fatura entegratörü.

## Ürün kararları

- İlk müşteri: fotokopi/yazıcı satış ve teknik servis firması. Proje modülünün ilk kullanıcı profili: mimarlık/mühendislik ofisi.
- Üç satış şekli, tek kod: müşterinin sunucusu, müşteriye özel bulut, ortak bulut (henüz yok). Her müşterinin veritabanı ayrıdır. Müşteriye özel kod dalı açılmaz; fark ayar veya modülle çözülür.
- Modüller müşteriyle anlaşmaya göre `DERLI_MODULES` ile açılır (`settings/Modules`); kapalı modülün sunucu uçları da çalışmaz. Yeni uç eklenince `NEEDS` listesine yazılır.
- **Sabit liste ve eşik koda gömülmez:** müşterinin değiştirebileceği her tür, birim, yöntem `definition` tablosunda; her sayısal eşik `app_settings`'te durur ve ilgili modülün ayar sayfasından yönetilir.
- Planlama, görev takibinden ayrı ve önceki bir aşamadır: adam-gün, sonradan katılan kişiler, birbirini bloklayan işler.
- Jira'dan aktarım kesin istek: kurumlara Jira'nın kendi sunucusunda çalışan sürümünün alternatifi olarak da satılacak.
- Genel muhasebe ve bordro yapılmaz; Logo/Mikro gibi programlara aktarılır. e-Fatura özel entegratörle yapılır.
- "Kovan" adı kullanılmaz (HAVELSAN'ın projesi var). Derli için marka sorgusu henüz yapılmadı.

## Yapı

`backend/src/main/java/com/derli/<modül>`: `customer` (cari dahil), `stock`, `device` (sayaç), `contract`, `service`, `billing`, `cheque`, `plan`, `settings`, `dashboard`, `security`, `common`.
`frontend/src`: `api.ts` (istek + tipler), `ui.tsx` (ortak bileşenler), `format.ts` (sayı/tarih/etiket), `pages/`.

## Bozulmaması gereken kurallar

- Stok miktarı ve maliyeti yalnızca `StockService`, cari yalnızca `LedgerService` üzerinden değişir. Hareketler silinmez, ters kayıt atılır.
- Para `BigDecimal` / `numeric`; KDV oran bazında toplam matrahtan bir kez yuvarlanır (`InvoiceTotals`).
- Servis parçası eklendiği anda stoktan düşer, faturada ikinci kez düşmez (`movesStock=false`).
- `billing` modülü `service` ve `contract`'ı bilmez; iptal `InvoiceCancelled` olayıyla duyurulur.
- Teknisyen cari, fatura ve maliyet görmez. `/api` altında yeni uç varsayılan olarak ofis/yönetici ister (`SecurityConfig`).
- `work_log` ortak zaman kaydıdır: servis, proje ve puantaj aynı tabloyu kullanır.
- Uygulanmış Flyway dosyası değiştirilmez, yeni `V2__...sql` eklenir.

## Arayüz

- Önce telefon: dokunma alanı en az 44px, input yazısı 16px, ana eylem altta (`dock`), form `FormPage` ile ayrı sayfada açılır. Alt sayfa `useSub` ile adrese yazılır, geri tuşu çalışır. Küçük pencere yalnızca `ConfirmButton` onayında kullanılır.
- Müşteri/ürün/cihaz seçimi `Picker` ile aranabilir olur.
- Masaüstünde tam genişlik ve `Table`; liste ekranında arama, filtre ve anlamlıysa `Chart` bulunur. Grafik renkleri sabit sıradadır (`seriesColor`).
- Kullanıcıya teknik terim gösterilmez.
- Arayüz değişince telefon genişliğinde (375px) gerçekten açılıp denenir; derlenmesi yeterli değildir.

## Odoo

Referans olarak incelenir (`docs/odoo-inceleme.md`), **kodu kopyalanmaz veya Java'ya çevrilmez** (LGPL-3). İş kuralı anlaşılır, testle birlikte sıfırdan yazılır. Yerel kurulum: `erp-odoo-odoo-1` container'ı, modüller `/usr/lib/python3/dist-packages/odoo/addons`.

## Bu bilgisayarda dikkat

- Varsayılan `java` 1.8'dir. Gradle için `JAVA_HOME="C:\Program Files\Java\jdk-21.0.3"` verilmeli. Node 18 kurulu, bu yüzden Vite 6'da kalındı.
- Docker'da başka canlı uygulamalar çalışıyor: yalnızca `derli-db-1` bizimdir. Toplu temizlik (`prune`) veya toplu durdurma yapma.
- C: diski sık doluyor; büyük indirmeden önce boş alana bak.

Kod içi açıklamalar ve mesajlar Türkçe, sınıf/metot adları İngilizce. Lombok ve constructor injection kullanılır.
