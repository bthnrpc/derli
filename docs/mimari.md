# Mimari: modüller, parametrik yapı, para ve bütçe

Bu belge programın nasıl kurgulandığını anlatır: modüller birbirine nasıl bağlanır, neyin Ayarlar'dan tanımlandığı, paranın hangi yoldan aktığı, satınalınan şeyin nereye gittiği, bütçenin ve onayın nasıl işlediği. **Kurgu değişince bu belge de güncellenir**; "bu nasıl çalışıyordu" sorusunun cevabı buradadır. Ekran düzeni ve arayüz kuralları `CLAUDE.md`'dedir.

Örnek alınan yapı Odoo'dur (kullanıcı kararı, 21 Aralık 2026: "denenmiş ve kabul görmüş bir yapı; daha basit haliyle"). Kod kopyalanmaz, mantık alınır.

## 1. Modüller

**Adlandırma:** kullanıcının gördüğü ad **uygulama**dır (ana ekrandaki kutular, Mağaza, iletiler); **modül** kodda ve bu belgede kullanılan teknik addır. Odoo'da da böyledir: ekranda "Apps", kodda "module".

### Temel ilke

Kapatılamaz "çekirdek uygulama" listesi yoktur. **Her modül neye ihtiyacı olduğunu kendisi söyler**; bir modül açılınca ihtiyaç duydukları kendiliğinden açılır. Bu sayede bir yazılım şirketi yalnızca Projeler'i, bir fotokopici servis + satış + stoğu kullanır.

Her kurulumda bulunan taban küçüktür: kullanıcılar ve yetkiler, ayarlar ve tanım listeleri, müşteri kartı, çalışan listesi ve organizasyon (birimler, kim kimin amiri), her kayıttaki notlar, dosyalar ve geçmiş, bildirimler.

### Katalog (`settings/Modules.CATALOG`)

| Anahtar | Ad | İhtiyaç duyduğu | İçinde ne var |
|---|---|---|---|
| `stok` | Stok | yok | Yalnızca stok takibi: miktar, ortalama maliyet, hareket, sayım, şubeler arası transfer |
| `finans` | Finans | yok | Kasa, banka, çek ve senet, kazanç raporu, muhasebe programına aktarım |
| `satis` | Satış | `finans` | Ürün ve hizmet listesi, teklif, satış, fatura, e-Fatura |
| `satinalma` | Satınalma | `finans` | Alış faturası, tedarikçi, bütçe, demirbaş |
| `servis` | Teknik servis | `satis` | Servis kaydı, atölye, müşteri cihazı, sözleşme |
| `proje` | Projeler | yok | Plan, iş takibi, şablon, Jira |
| `personel` | İnsan kaynakları | yok | Puantaj, mesai, izin, özlük, zimmet listesi |
| `talep` | Talep ve onay | yok | Talep açma, onay zinciri, masraf |
| `firsat` | Fırsat takibi | yok | Satışa dönmemiş iş ihtimalleri, aşamalar, pano |
| `abonelik` | Abonelik | `satis` | Düzenli aralıkla faturalanan işler; her dönem bir satış üretir |
| `kiralama` | Kiralama | `abonelik`, `stok` | Stoktaki ürünü kiraya verme, geri alma; kirası abonelikle faturalanır |
| `pos` | Satış noktası | `satis` | Tezgâhta hızlı satış ve anında tahsilat, gün sonu |
| `destek` | Yardım masası | yok | Müşterinin sorusu ve isteği, herkese açık form, cevap süresi |
| `uretim` | Üretim | `stok` | Reçete ve üretim emri; malzeme stoktan düşer, ürün maliyetiyle stoğa girer |
| `portal` | Müşteri portalı | yok | Müşteriye gizli bağlantı: fatura, teklif, servis, hesap; teklifi onaylama |
| `isealim` | İşe alım | `personel` | Açık pozisyon, aday, aşamalara göre pano, herkese açık başvuru formu, adayı çalışana çevirme |
| `performans` | Performans | `personel` | Değerlendirme dönemi, hedef, ölçütlere göre puan, çalışanın kendi değerlendirmesi |

Kurallar:

- **Bağımlılık tek yönlüdür.** Sektör modülü (servis) çekirdek modülü (satış) çağırır; tersi olmaz. Çekirdek, sektörün kaydını yalnızca "kaynak" olarak saklar, anlamını bilmez. Geri haber olayla gelir (`InvoiceCancelled`, `RequestController.Decided`).
- **Yeni modül kataloğa ihtiyaçlarıyla yazılır.** Bağımlılık kuralı başka hiçbir yere yazılmaz. Modülün uçları aynı sınıftaki `NEEDS` listesine eklenir; kapalı modülün uçları sunucuda da çalışmaz.
- **Ürün ve hizmet listesi ayrı modül değildir** (`ANY` listesi): satış, satınalma, servis ya da stoktan biri açıksa vardır. Stok modülü yalnızca takibi açar.
- **Modüller arası alan (köprü):** bir modülün kaydı başka modülün ekranında yalnızca iki modül de açıkken görünür ve kabul edilir. Ekranda `me.modules.includes(...)`, sunucuda `modules.has(...)`. Örnekler: satışta sözleşme seçimi (servis açıksa), alış satırında proje (proje açıksa), talepte bütçe (satınalma açıksa), izin talebinin onay zinciri (talep açıksa).
- Kapatmak veri silmez; modül yeniden açılınca kaldığı yerden sürer.
- **Sonradan eklenen uygulama var olan firmada kapalı gelir:** satırı olmayan modül açık sayıldığı için, yeni uygulamanın Flyway dosyası `module_choice`'a kapalı satırını yazar (`on conflict do nothing`; V65 `uretim`, V68 `portal`). Yeni kaydolan firmada bunun üstüne sektör paketinin seçimi yazılır. Yeni uygulama `DERLI_MODULES` varsayılanına da eklenir (application.yml, `tools/bulut/docker-compose.yml`, README, `docs/moduller.md`).

### Üç katman: tavan, izinli, açık

1. **Tavan:** kurulumun sunduğu modüller (`DERLI_MODULES`). Tek firmalı kurulumda anlaşmanın kendisidir. Eski kurulum betikleri bozulmasın diye `satis` yazılınca satınalma ve finans da gelir; ihtiyaç duyulanlar kendiliğinden eklenir.
2. **İzinli:** tavandan, ücretli olup firmanın anlaşmasında bulunmayanlar çıkar.
3. **Açık:** izinlilerden firmanın seçtikleri (`module_choice` tablosu, firmanın kendi veritabanında). Satırı olmayan modül açıktır; ihtiyacı kapalı olan modül açık sayılmaz. İstek başına bir kez okunur.

Firma yöneticisi Mağaza > Modüller'den açıp kapatır (`/api/modules`). Açınca ihtiyaç duydukları da açılır; açık bir modülün ihtiyaç duyduğu modül kapatılamaz.

### Sektör paketi (`Modules.PACKS`)

Hazır modül listesi **ve o sektörün hazır tanımlarıdır** (gider türü, iş türü, edinme şekli, talep türü gibi). Amaç: firma tek tek modül seçmek ve listeleri sıfırdan doldurmak zorunda kalmasın; gelenleri Ayarlar'dan düzenler. Tanımlar yalnızca eklenir, aynı adlı varsa dokunulmaz. Paket ortak bulutta kayıt formunda ("Ne iş yapıyorsunuz?") ya da sonradan Mağaza'dan seçilir.

Bugünkü paketler: teknik servis firması, alım satım yapan firma, yazılım/mimarlık/danışmanlık ofisi, hepsi. Yeni sektör = yeni paket (modül listesi + tanımlar) ve gerekiyorsa yeni sektör modülü.

### Ücretli modül

Hangi modüllerin ücretli olduğu kurulum ayarıdır (`DERLI_PAID_MODULES`); firmanın anlaşmasındaki ücretli modüller ana veritabanında `tenant.paid_modules`tedir ve ana adresin yöneticisi Mağaza'daki "Firmalar" kartından işaretler. Anlaşmada olmayan ücretli modül açılamaz, anlaşmadan çıkan kendiliğinden kapanır. Altyapı hazır; **hangi modüllerin ücretli olacağı kararı ertelendi.**

## 2. Parametrik yapı

Firmadan firmaya değişebilecek her şey koda gömülmez, Ayarlar'dan tanımlanır. Dört araç vardır:

| Araç | Ne için | Nerede |
|---|---|---|
| Tanım listesi (`definition`, `Kind`) | Tür, sınıf, yöntem: servis türü, gider türü, ödeme yöntemi, edinme şekli, talep türü | Ayarlar'da ilgili bölüm |
| Tanımın davranışı (`behavior`) | Programın o tanıma nasıl davranacağı: `REPAIR`, `REFERRAL`, `PURCHASE`, `LEAVE` gibi | Tanım formunda seçilir |
| Tanımlı alan (`custom_field`) | Kayda eklenen, türe bağlanabilen ek bilgi | Ayarlar'da "eklenen alanlar" |
| Kural tabloları | Sıra ve geçiş: servis durumları ve geçişleri, onay zinciri | Ayarlar'da kendi kartı |

**Davranış neden var:** ad firmanındır, anlam programındır. Firma "Arıza" yerine "Tamir" yazabilir; program davranışına (`REPAIR`) bakar. Aynı şekilde "Satınalma talebi" adını değiştirebilir, program davranışına (`PURCHASE`) bakar.

**Hazır süzgeç ve rapor dilimleri** de parametriktir: hazır seçenek kolaylık içindir, sınırları Ayarlar'dan değişir ve yanında her zaman serbest aralık vardır (örnek: borcun yaşı; dilim sınırları `app_settings.aging_months`, yanında son hareket tarih aralığı ve en az borç).

**Sabit kalanlar:** para, stok ve izin hesabına giren şeyler parametrik değildir: tutar, miktar, KDV, sayaç, alınan şeyin nereye gittiği (dört seçenek), cihazın yeri, durum sınıfları. Parametrik olan sınıflandırma ve ek bilgidir. Sayısal eşikler `app_settings`tedir.

## 3. Para nasıl akar

Tek yön: **iş → satış → fatura → cari → kasa/banka.**

**Adlandırma:** fatura kesilmeden cariye yazılan satışın adı **cari satış**, servisin adı **cari servis**tir. Kullanıcının gördüğü hiçbir yerde "faturasız" yazmaz; bu belgede geçen "faturasız" aynı şeyin teknik adıdır.

- **Satış (`sale_order`) ticari kayıttır:** teklif (TKL) ya da satış (STS). Fatura ayrı adımdır. Faturasız tamamlanan satış müşteriye KDV'siz borç yazar.
- **Para isteyen her sektör modülü işini satışa bırakır** (`SaleService.fromSource`). Satışın `source_kind / source_id / source_no` alanları kaynağı taşır; kaynağın tek satışı olur. Fiyat, KDV ve fatura mantığını sektör modülü yazmaz.
- **Teknik servis örneği:** tamamlanan kayıtta "Fatura oluştur" denince kapsam dışı işçilik ve ücretli parçalar satışa gider, faturayı satış üretir; fatura yine "servis" kaynaklıdır ve servis numarasını taşır. Parça stoktan takıldığı anda düştüğü için bu satış stoğa dokunmaz. Kaynaklı satış Satışlar listesinde görünür ama satış ekranından yönetilmez (fatura, faturasız kapatma, iptal servis kaydından yapılır).
- **Faturasız kapatılan servis:** borcu da satış yazar (KDV'siz). Hareket satışa bağlıdır ama kaynağın adını ve numarasını taşır (tür `SERVICE`, belge servis numarası), bu yüzden müşteri hesap hareketlerinde ve ekstrede bugünkü gibi "Faturasız servis, SRV-..." görür. Servis kaydına bağlanan tahsilat o satışı kapatır; servis kaydının ve şubenin kalan borcu aynı hesaptan gelir (`Balances` kaynaklı satışın kalanını servis kaydına da yazar; ikisi birlikte toplanmaz). Bu değişiklikten önce faturasız kapatılmış, satışı olmayan eski kayıtlarda borç servis kaydının kendi hareketindedir ve öyle sayılmaya devam eder.
- **Geri alma:** fatura iptal edilince, faturasız kapatma geri alınınca ya da iş yeniden açılınca kaynaklı satış iptal olur (faturasız borç yazmışsa ters kayıtla geri alır); iş yeniden faturalanınca aynı satış canlanır. Faturaya girilmiş tahsilat işe taşınır ve yeni faturaya sayılır.
- **Cari yalnızca `LedgerService`, kasa ve banka yalnızca `MoneyService`, stok yalnızca `StockService` üzerinden değişir.** Hareket silinmez, ters kayıt atılır. Tek istisna devir hareketidir (programdan önceki defterin kopyası; yerinde düzeltilir ve silinir, değişiklik müşterinin geçmişine yazılır).
- **Gecikmiş alacak tek hesaptır** (`Balances`): müşterinin bakiyesi eksi vadesi henüz gelmemiş belgelerinin kalanı. Fatura, faturasız satış, faturasız servis ve devreden borç hepsi dahildir; faturasız iş ve devir borcu yazıldığı gün vadesi gelmiş sayılır. Müşteriler ekranı, ana ekran ve Finans aynı rakamı gösterir (Finans'ta vadesi geçmiş çek ve senet ayrıca eklenir). Yeni bir ekran gecikmiş alacak gösterecekse kendi hesabını yazmaz, bunu kullanır.
- **Gelir tek tanımdır** (`EarningsController`, müşteri özeti): kesilmiş faturalar ve faturasız tamamlanan satışlar, KDV hariç. Kalemi bilinmeyen devir borcu gelir sayılmaz (ne satıldığı bilinmiyor); bu yüzden aktarılan dönemde rapordaki gelir, cariye yazılan toplam borçtan düşük çıkabilir. Gelir (bir dönemde satılan) ile alacak (bütün yıllardan bugüne kalan borç) ayrı şeylerdir, birbirine oranlanmaz.
- **Hesap hareketleri tarih sırasıyla yürür** (aynı gün içinde yazılış sırasıyla).
- **Tahsilat belgeye bağlanır** (fatura, satış ya da servis kaydı); bağlanmayan en eski borçtan düşer. Açık borcun belgelere dağılımını `Balances.open` hesaplar ve toplamı her zaman bakiyeye eşittir.

### Eski kayıtların aktarımı

Programdan önceki dönem iki katmanda gelir:

1. **Devir hareketi:** eski defterdeki her borç ve tahsilat kendi tarihiyle cariye yazılır; kasaya, stoğa ve belgeye bağlı değildir. Ekrandan da girilir, düzeltilir ve silinir (carinin "silinmez" kuralının tek istisnası).
2. **Devrin belgeye çevrilmesi:** eski defterde o borcun kalemleri (ne verildi, kaç adet, kaça) varsa ve toplamı borçla kuruşu kuruşuna tutuyorsa, borç gerçek satışa çevrilir: KDV'siz tutuyorsa faturasız tamamlanmış satış, KDV'li tutuyorsa satış ve o tarihli kesilmiş fatura. **Borç yeniden yazılmaz; aynı cari satırı belgenin hareketine döner**, bu yüzden bakiye değişmez. Aynı satırdaki tahsilat devir olarak kalır ve en eski borçtan düşer. Geçmiş belge kendi yılının numara sırasını kullanır, stoğa dokunmaz, GİB'e gönderilmez.

Tutmayan hiçbir şey çevrilmez: yanlış bir fatura uydurmaktansa borcun devir olarak kalması tercih edilir.

## 4. Ürün, hizmet ve stok

- **Ürün ve hizmet listesi** ne sattığını ve aldığını söyler: ad, birim, fiyat, KDV.
- **Stoğu tutulan kalem** (`product.tracked`) miktarıyla izlenir. **Stoğu tutulmayan kalem hizmettir** (işçilik, kurulum, danışmanlık): satılır ve alınır ama stok hareketi yazılmaz.
- **Stok modülü kapalı firmada hiçbir kalemin stoğu tutulmaz**; liste Satış menüsünde "Ürünler ve hizmetler" olarak durur, miktar ve maliyet gösterilmez.
- Karar tek yerdedir: `StockService.tracks` (kalem izleniyor ve modül açık). Diğer kodlar stok var mı diye sormaz, `StockService`'i çağırır.

## 5. Satınalınan şey nereye gider

Her alış satırı ne için alındığını söyler (`purchase_line.use_kind`). Dört seçenek sabittir:

| Seçenek | Ne olur | Stok | Kazanç raporu |
|---|---|---|---|
| Stoğa (`STOCK`) | Sonra satılacak ya da serviste kullanılacak | Girer | Satılınca maliyet olur |
| Birimin kullanımına (`CONSUME`) | Birim kullanır ve tüketir (kırtasiye, fuar standı) | Girmez | Gider |
| Demirbaş (`ASSET`) | Yıllarca kullanılır (bilgisayar, masa) | Girmez | Gider yazılmaz; demirbaş kaydı açılır |
| Bir iş için (`JOB`) | Belli bir proje ya da servis kaydı için | Girmez | Gider (o işin maliyeti) |

- Ürün yalnızca "stoğa" için zorunludur; diğerlerinde ürün listesinde olmayan şey serbest metinle yazılır.
- Satırda ayrıca **birim** (kimin için) ve **bütçe** (hangi paradan) seçilir.
- Aynı üründen bir kısmı stoğa, bir kısmı birimin kullanımına alınabilir (iki satır).

### Demirbaş

Alışın demirbaş satırından adet kadar kayıt kendiliğinden açılır (programdan önce alınanlar elle girilir). Kimde ve hangi birimde olduğu tutulur; zimmetlenince çalışanın özlüğündeki zimmet listesinde de görünür. Kullanım dışı bırakılır, silinmez. **Amortisman hesaplanmaz**: genel muhasebe yapılmaz, muhasebe programına bırakılır.

## 6. Bütçe (analitik hesap)

Odoo'daki analitik hesabın sade halidir: **bütçe, harcamanın ne için yapıldığını söyleyen etikettir ve birimden bağımsızdır.** "Pazarlama 2027" bir birimin bütçesidir; "2027 Fuarı" hiçbir birime ait olmayan bir işin bütçesidir; ikisi de aynı yapıdır. Bütçeye isteğe bağlı birim, proje ve bütçe sahibi bağlanır.

| Kavram | Hesabı |
|---|---|
| Ayrılan | Bütçeye yazılan tutar |
| Harcanan | Bu bütçeye yazılmış alış satırlarının KDV hariç toplamı (iptal edilen alış sayılmaz) |
| Bekleyen | Onaylanmış ama henüz alınmamış taleplerin tahmini tutarı |
| İstenen | Onay bekleyen talepler (yalnızca bilgi) |
| Kalan | Ayrılan - harcanan - bekleyen |

Bir harcamanın üç boyutu vardır ve birbirinden bağımsızdır: **ne** (ürün ya da gider türü), **kimin için** (birim), **hangi paradan** (bütçe). Aşım engellenmez, onay formunda ve bütçe sayfasında gösterilir; karar onaylayanındır.

Şu an bir satır tek bütçeye yazılır. Aynı harcamayı birden çok etikete bölmek (Odoo'daki analitik dağıtım) yoktur; gerekirse eklenir.

## 7. Talep ve onay

Ortak yapı tek kez yazılmıştır (`request/RequestController`): talebi açmak, onaylayanı bulmak, sırayla onaya sunmak, bildirim, ret, geçmiş. Tür tanım listesidir; davranışı onaylanınca ne olacağını söyler.

| Davranış | Onaylanınca |
|---|---|
| `PURCHASE` (satınalma talebi) | Tutar bütçede ayrılır; ofis alışı talepten açar, alış kaydedilince talep kapanır |
| `LEAVE` (izin talebi) | İzin kesinleşir. İzin Mesaim ekranından istenir, talep kendiliğinden doğar |
| `OTHER` (genel talep) | Yalnızca onay alınmış olur |

**Onay zinciri** türe göre Ayarlar > Talep ve onay'dan tanımlanır. Her adım kimin onaylayacağını söyler:

- talep edenin amiri (organizasyondaki birim yöneticisi; kendisi yöneticiyse üst birimin yöneticisi),
- ilgili birimin yöneticisi,
- bütçe sahibi (bütçe seçilmemiş talepte atlanır),
- belirli bir kişi.

Adıma tutar sınırı konabilir ("50.000 ₺ ve üstünde genel müdür de onaylar"). Kurallar: onaylayanı bulunamayan ya da talep edenin kendisi olan adım yöneticiye düşer; aynı kişi art arda iki kez onaylamaz; kural tanımlı değilse amir onaylar (onaysız talep olmaz). Zincir talep açılırken kurulur; sonradan değişen kural açık talepleri etkilemez.

**Görünürlük:** herkes kendi talebini, onaylayan kendisine geleni, ofis ve yönetici hepsini görür. Her çalışan (teknisyen ve üye dahil) talep açabilir.

### Yeni bir modül onayı nasıl kullanır

Onay ortak yapıdır; yeni modül onay mantığı yazmaz, dört adımda bağlanır (izin böyle bağlıdır, masraf, avans ve fazla mesai aynı kalıpla eklenir):

1. **Tür ve davranış:** modül için bir talep türü davranışı tanımlanır (izinde `LEAVE`), hazır talep türü ve varsayılan onay kuralı eklenir. Firma türün adını ve onay zincirini Ayarlar'dan değiştirir.
2. **Talebi açmak:** modül kendi kaydını yazar ve `RequestController.openFor(davranış, isteyen, başlık, açıklama, kaynakTürü, kaynakNumarası, tutar, bütçe)` çağırır. Kaynak, modülün kendi kaydıdır (`request.source_kind / source_id`; izinde `LEAVE` ve izin numarası). Tutar ve bütçe verilirse tutar sınırlı adımlar ve bütçe sahibi adımı da devreye girer.
3. **Sonucu öğrenmek:** modül `RequestController.Decided` olayını dinler; kendi kaynak türü geldiğinde kaydını günceller (onaylandı, reddedildi, isteyen vazgeçti). Talep yapısı modülü bilmez.
4. **Dışarıdan karar:** kayıt talep dışından karara bağlanır ya da silinirse modül `closeLinked` ile talebi de kapatır.

Talep modülü kapalıysa ya da tür pasifse `openFor` boş döner ve modül onaysız (eski) yoluyla devam eder; yani onay her modüle dayatılmaz, firma açarsa işler. Satışın kaynağıyla aynı kalıptır: ortak yapı kaynağın türünü saklar, anlamını bilmez.

## 8. Uygulama içi ek özellikler (`settings/Features`)

Her şey ayrı uygulama değildir. Bir uygulamanın içinde, her firmanın istemeyeceği parça **ek özellik** olur (Odoo'da ayarlardaki kutucuklarla açılan parçaların karşılığı): `Features.CATALOG`'a sahibi olan uygulamayla yazılır, `feature_choice` tablosunda durur, **varsayılanı kapalıdır**, Mağaza > Uygulamalarım > "Ek özellikler"den yönetici açar. Sahibi olan uygulama kapalıysa özellik de kapalı sayılır. Ekranda `me.features.includes(...)` (`useFeature`), sunucuda `features.require(...)`. Kapalıyken ekranda hiçbir izi görünmez.

Ne zaman uygulama, ne zaman özellik, ne zaman hiçbiri:

- **Ayrı uygulama:** kendi listesi, kendi kaydı ve kendi menüsü olan iş (fırsat, abonelik, kiralama, satış noktası, yardım masası).
- **Ek özellik:** mevcut bir uygulamanın kaydına eklenen ve herkesin istemeyeceği parça (`fiyat-listesi` Satış'ın, `sevk` Stok'un).
- **Hiçbiri, doğrudan içinde:** o uygulamayı kullanan herkesin ihtiyacı olan şey (iade faturası, tedarikçiye iade, masraf, müşteri ve tedarikçi kartının bağlanması).

### İade ve fiyat farkı (`billing/ReturnController`, `purchase/PurchaseReturnController`)

- **Müşteriye iade faturası:** kesilmiş faturanın kalemlerinden kısmi ya da tam iade (`IAD-...`). Cariye alacak yazar (`INVOICE_RETURN`, faturaya bağlı), yani faturanın kalan borcunu düşürür; `Balances` bağlı tahsilat gibi sayar. İstenirse ürün çıktığı maliyetle stoğa döner. **Fiyat farkı** aynı belgenin başka halidir: ürün geri gelmez, adet × birim fark kadar alacak yazılır, iade edilebilir adedi tüketmez, stoğa dokunmaz. İadelerin toplamı faturayı aşamaz. İptali ters kayıttır (`INVOICE_RETURN_CANCEL`). Kazanç raporunda geliri düşürür. Fatura ödenmişse müşteri alacaklı kalır; parayı geri vermek ayrı işlemdir ("Para iadesi yap").
- **Tedarikçiye iade:** alışın satırlarından (`AIA-...`). Tedarikçiye borcu düşürür (`PURCHASE_RETURN`); stoğa girmiş satır stoktan çıkar (bu arada kullanılmışsa iade edilemez), diğer satırlarda yalnızca borç düşer.

### Müşteri ve tedarikçi tek firma olabilir (`purchase/PartnerController`)

Kartlar ayrı kalır (cari ayrı, kurallar ayrı), `supplier.customer_id` ile bağlanır. Müşteri sayfasından tedarikçi kartı açılır ya da tedarikçi var olan müşteriye bağlanır. **Mahsup:** karşılıklı borç, küçük olan kadar birbirinden düşülür; iki cariye de "Mahsup" yazılır, kasa ve bankaya dokunulmaz. Yalnızca Satınalma açıkken görünür.

### Fiyat listesi (özellik `fiyat-listesi`, `sale/PriceListController`)

Liste müşteriye bağlanır (`customer.price_list_id`). Kural bir ürüne, bir ürün türüne ya da bütün ürünlere uygulanır; en az adet ve tarih aralığı taşıyabilir; ya sabit fiyat ya ürünün fiyatından yüzde indirim verir. **Hangi kural geçerli:** önce ürüne özel, sonra türe, sonra genel; aynı düzeyde en büyük "en az adet"i tutan. Fiyat yalnızca **önerilir** (satış formu ve satış noktası): kullanıcı satırda değiştirir, kaydedilmiş satışın fiyatı liste değişse de değişmez. Hesap arayüzdedir (`listPrice`), sunucu bugün geçerli kuralları verir.

### Sevk irsaliyesi (özellik `sevk`, `sale/DeliveryController`)

Satışın kalemleri bir ya da birkaç irsaliyeyle teslim edilir (`IRS-...`); satır başına teslim edilen sipariş adedini aşamaz; satış "teslim edilmedi / kısmen / tamamı" olarak izlenir. **Stok kuralı değişmedi:** stok satış onaylanırken düşer; irsaliye neyin, ne zaman, kimle gittiğinin belgesidir (fiyatsız basılır, imza alanı vardır). Ürünün raf yeri (`product.shelf`) irsaliye hazırlanırken satırın yanında görünür. Çoklu depo yoktur; şube stoğu yeterlidir.

### Masraf (talep türü davranışı `EXPENSE`)

Çalışanın cebinden yaptığı harcama **talep ve onay** yapısından geçer, ayrı onay yazılmadı: tür, tutar, harcama tarihi ve gider türü yazılır; istenirse bütçe seçilir (o zaman bütçe sahibi de onaylar). Onaylanınca ofis "Öde" der: para seçilen yöntemin kasasından ya da bankasından çıkar (`MoneyService`, tür `EXPENSE`), talep kapanır. Ödenen masraf kazanç raporunda gider türüyle görünür ve bütçenin "harcanan"ına girer; onaylanıp ödenmemiş masraf "bekleyen"dir.

## 9. Yeni uygulamalar: hepsi parasını ve stoğunu çekirdeğe bırakır

Ortak kural: **yeni uygulama kendi parasını, stoğunu ve carisini tutmaz.** Kendi kaydını tutar; para satıştan (`SaleService`), stok `StockService`'ten, cari `LedgerService`'ten yürür. Böylece o uygulamadan geçen her şey Satışlar, Faturalar, müşteri carisi, kasa ve kazanç raporunda kendiliğinden görünür; raporlar ve kurallar (cari satışta KDV olmaz, tahsilat belgeye bağlanır) ikinci kez yazılmaz. Kayıtların sağ paneli (akış, geçmiş, not, bildirim) `collab/SimpleRecords` ile tek satırda bağlanır. Listelerin hepsi sayfalıdır.

### Fırsat takibi (`lead/LeadController`, `/firsatlar`)

Henüz satışa dönmemiş iş ihtimali. **Aşamalar tanım listesidir** (`LEAD_STAGE`, Ayarlar > Fırsat takibi; sırası listedeki sıradır), kaybetme nedenleri de (`LEAD_LOST_REASON`). Durum sabittir: açık, kazanıldı, kaybedildi; aşama yalnızca açık fırsatta değişir. Müşteri kartı olmadan açılır (firma ve kişi adı); "Müşteriye çevir" kartı açar. **Fırsat para tutmaz:** teklif Satış uygulamasında yazılır ve fırsata bağlanır (`lead.sale_id`), teklifin tutarı beklenen tutar olur; kazanıldı işaretini kullanıcı koyar. Beklenen gelir = tutar; olasılıkla gelir = tutar × olasılık. Liste ve aşamalara göre pano vardır.

### Abonelik (`subscription/SubscriptionController`, `/abonelikler`)

Düzenli aralıkla faturalanan iş (aylık bakım, kullanım bedeli, kira). Dönem ay cinsindendir; `next_day` sıradaki dönemin başıdır. **"Dönemi faturala" o dönem için normal bir satış açar** (stok düşmez), istenirse fatura taslağıyla; `next_day` dönem kadar ilerler; bitiş tarihi geçince abonelik kendiliğinden biter. Fatura istenmiyorsa yalnız satış açılır ve "Cari satış olarak tamamla" ile kapatılır. Dönemin satışı iptal edilirse o dönem yeniden faturalanır. "Vadesi gelenleri faturala" günü gelen hepsini bir kerede işler (kendiliğinden, zamanlanmış faturalama yoktur; düğmeyle yapılır). Aylık düzenli gelir = aktif aboneliklerin dönem tutarı / dönem ayı. Servis sözleşmesinden farkı: cihaz, sayaç ve kapsam bilmez; her firmada kullanılır.

### Kiralama (`rental/RentalController`, `/kiralamalar`)

Stoktaki ürün müşteriye verilir ama bizimdir: satılabilir stoktan çıkar (`RENTAL` hareketi), geri alınınca çıktığı maliyetle döner. **Kirası abonelikle faturalanır:** kiralama açılınca dönemi ve bedeliyle `RENTAL` türünde bir abonelik doğar (abonelik listesinde görünmez, kiralamanın sayfasından faturalanır); ürün dönünce abonelik biter. Dönüş tarihi geçen "gecikti" görünür. Depozito bilgidir, tahsilatı müşterinin carisinden girilir. Program öncesi kiralama "stoktan düş" kapatılarak girilir. Teknik servisteki "kiralık cihaz" (cihaz kartının `ownership` alanı) servis geçmişi içindir ve durur; kiralamadan "Servis için cihaz kartı aç" ile o karta geçilir, aynı ürün için ikisi birden stoktan düşülmez (cihaz formunda "stoğumuzdan" seçilmez).

### Satış noktası (`pos/PosController`, `/satis-noktasi`)

Tezgâhta tek adımda satış ve tahsilat. Ürün adıyla aranır ya da stok kodu (barkod) okutulur. **Fatura istenirse** satış onaylanır, fatura kesilir, tahsilat KDV'li tutardır ve faturaya bağlanır; **istenmezse** cari satış olur, KDV yazılmaz, tahsilat satışa bağlanır. Müşteri seçilmezse "Perakende müşteri" kartına yazılır (ilk satışta açılır, `app_settings.pos_customer_id`); o kart borçlu kalmaz, çünkü her satışın tahsilatı aynı anda girer. Müşteri seçilirse fiyat listesi uygulanır. `pos_sale` yalnızca kimin, hangi yöntemle, ne zaman sattığını saklar: gün sonu özeti oradan çıkar. İptal ve iade satışın ve faturanın kendi sayfasından yapılır. Kasa açılış kapanış sayımı (oturum) yoktur.

### Yardım masası (`help/HelpController`, `/destek`)

Müşterinin sorusu, şikâyeti, isteği: servis kaydından farkı cihaz, parça ve ücret olmaması, yazışma olmasıdır. Konu türü tanım listesidir (`HELP_TYPE`). **Durumlar sabittir**, süre hesabı onlara baktığı için: bizde bekliyor, müşteri bekleniyor, çözüldü, iptal. Cevap süresi hedefi ayardır (`help_sla_hours`); hedefi geçen "bizde bekleyen" talep gecikmiş sayılır; ofis cevap yazınca talep müşteriye geçer, müşteri yazınca yeniden bize döner ve süre baştan başlar. **Herkese açık form** (`/destek-formu`, Ayarlar > Yardım masası'ndan açılır, varsayılan kapalı): müşteri giriş yapmadan talep bırakır, verilen bağlantıdan (`/destek-takip/<anahtar>`) cevabı izler ve yazar; çalışanın adı müşteriye gösterilmez. Kötüye kullanıma karşı gizli alan ve saatlik sınır vardır. Uçlar `/api/public/help/**` altındadır ve oturum istemez; herkese açık yeni uç yazılırsa aynı önek kullanılır. Teknik servis açıksa talepten "Servis kaydı aç" ile servise geçilir. Cevap e-postayla gönderilmez (izleme sayfasından okunur).

### Zamanlanmış işler (`tenant/Background`)

İş kuralları oturumdaki kullanıcıya ve seçili firmaya bakar; gece çalışan işte ikisi de yoktur. Bu yüzden zamanlanmış iş `background.everywhere(ad, iş)` ile verilir: ana veritabanında ve her etkin firmada sırayla, o firmanın ilk yöneticisi adına çalışır; birinin hatası diğerini durdurmaz. İlk örnek aboneliğin gece faturalamasıdır (`subscription/Nightly`): yalnızca firma Ayarlar > Abonelik'ten açtıysa çalışır, fatura **taslağı** üretir (GİB'e giden belge insan onayı olmadan kesilmez) ve faturalama izni olanlara bildirim bırakır. Yeni zamanlanmış iş aynı kalıpla yazılır; kendi başına veritabanına dokunan zamanlanmış kod yalnızca ana veritabanını görür.

Satış noktasında bir satış birden çok yöntemle tahsil edilebilir (her parça kendi hesabına yazılır) ve kasiyer kasayı sayabilir: açılış + nakit satış = beklenen; sayılanla farkı yalnızca kaydedilir, kasa hesabına kendiliğinden hareket yazılmaz. Aynı ziyaretin servis kayıtları tek satışta ve tek faturada toplanabilir; satışın kaynağı ilk kayıttır, fatura hepsine bağlanır.

## 10. Yetki: rol, uygulama yetkisi, özel izin (`security/Access`)

Kullanıcı kararı (24 Aralık 2026): "her uygulama için ayrı yetki verilebilsin, uygulamanın içinde de yetkilendirme olsun; hazır yetki gelmesin, teknik servis yoksa teknisyen rolü de olmasın."

**Rol türü yoktur.** Kullanıcı ya yöneticidir (`app_user.role = ADMIN`; her şeyi yapar, ayarları, kullanıcıları, rolleri ve uygulamaları yönetir) ya da yetkisi tamamen rolünden gelir (`USER`). Rolü olmayan kullanıcı açılamaz ve hiçbir şey göremez; "varsayılan yetki" diye bir şey yoktur. Hazır tek rol "Yönetici"dir. Eski Ofis, Teknisyen ve Çalışan türleri V57'de sıradan, düzenlenebilir rollere döndü (kullanıcısı olanlar aynı yetkiyle kaldı, olmayanlar silindi).

**İki katman:**

| Katman | Ne | Nerede tanımlı | Saklandığı yer |
|---|---|---|---|
| Uygulama yetkisi | Her uygulamanın kendi bölümü: görmez, görür, düzenler, siler | `Access.AREAS`: Müşteriler ve Bilgi defteri + `Modules.CATALOG`'daki her uygulama (anahtar aynıdır; yalnız `personel` → `ik`) | `access_role_area` |
| Özel izin | Uygulamanın içindeki tek iş | `Access.PERMS` (anahtar `bölüm.ad`) | `access_role_perm` |

Düzeyler: okuma (GET) "görür", değişiklik "düzenler", kaydı silme ve iptal (`DELETE`, `/cancel`) "siler" ister. Kaydın içindeki bir satırı çıkarmak ya da çalışanın kendi isteğini geri çekmek "düzenler" ile yapılır (`Access.LINES`: servis kaydından parça ve çalışma, kendi giriş çıkışı ve izin isteği, kendi talebinden vazgeçme).

**Özel izinler** (bölümü kapalıysa izin de sayılmaz):

| İzin | Ne açar | Nasıl denetlenir |
|---|---|---|
| `musteri.cari` | Hesap hareketleri, tahsilat kaydı, ekstre; bakiye, gecikmiş borç, şubenin açık borcu (yoksa sunucu sıfır gönderir) | uç kuralı + kod |
| `musteri.tahsilat` | Tahsilat girme, düzeltme, iptal, para iadesi | uç kuralı |
| `musteri.devir` | Devir hareketi girme, düzeltme, silme | uç kuralı |
| `servis.hepsi` | Bütün servis kayıtları ve müşteri cihazları; yoksa yalnız kendine atanan ve atanmamış | kod + uç kuralı (`/api/devices`) |
| `servis.ucret` | Ücretlendirme, teklif, fatura, cari servis kapatma, sözleşmeler | kod + uç kuralı (`/api/contracts`) |
| `stok.hareket` | Stok girişi, sayım, transfer | uç kuralı |
| `stok.maliyet` | Alış maliyeti ve stok değeri (yoksa sunucu maliyeti göndermez) | kod |
| `satis.fatura` | Fatura kesme (satıştan fatura, taslağı kesinleştirme, satış noktasında "Fatura kes") | uç kuralı + kod |
| `satis.iade` | İade ve fiyat farkı faturası | uç kuralı |
| `satis.fiyat` | Fiyat listelerini değiştirme | uç kuralı |
| `satinalma.butce` | Bütçe açma ve değiştirme | uç kuralı |
| `satinalma.odeme` | Tedarikçiye ödeme, mahsup | uç kuralı |
| `finans.hareket` | Kasa, banka, çek hareketi | uç kuralı |
| `finans.rapor` | Kazanç raporu | uç kuralı |
| `finans.muhasebe` | Muhasebe programına aktarım | uç kuralı |
| `proje.hepsi` | Bütün projeler, plan, şablon, Jira; yoksa yalnız üyesi olduğu projeler | kod + uç kuralı |
| `ik.hepsi` | Bütün çalışanların puantajı, izni, özlüğü, organizasyon; yoksa yalnız kendi mesaisi | kod + uç kuralı |
| `talep.hepsi` | Bütün talepler, talebi alışa ve ödemeye çevirme; yoksa kendi talebi ve onayına gelen | kod |
| `firsat.hepsi` | Bütün fırsatlar; yoksa sorumlusu olduğu ve sahipsiz olanlar | kod |
| `abonelik.fatura` | Dönem faturalama | uç kuralı |
| `pos.gunsonu` | Gün sonu | uç kuralı |

**Denetim tek yerdedir (`Access.preHandle`):** (1) adres hangi bölümdeyse (`PATHS`; birden çok uygulamanın kullandığı uçlar `SHARED`) o düzey aranır; (2) iznin uç kuralı adresle eşleşiyorsa izin de aranır; (3) hiçbir bölüme ait olmayan genel uçlar (ayarları okuma, e-posta, arama) "paylaşılan kayıtlarla çalışan" kullanıcı ister (`Access.office()`: yalnızca kendi servis kaydını, kendi projesini, kendi mesaisini ve talebini gören bunun dışındadır); herkese açık ortak uçlar `COMMON` listesindedir. `SecurityConfig` yalnız oturumu ve yöneticiye özel uçları denetler. Yetki her istekte rolden okunur: rol değişince kullanıcının yeniden girmesi gerekmez.

**Rol şablonları (`Access.TEMPLATES`)** hazır rol değildir: "Yeni rol" formunu doldurur, kaydetmeden önce değiştirilir. Şablon yalnızca kendi uygulaması açıkken önerilir (Teknik servis yoksa "Teknisyen" ve "Servis sorumlusu", Satış noktası yoksa "Kasiyer" çıkmaz); kapalı uygulamanın bölümü ve izni şablondan düşer. Rol ekranı da yalnızca açık uygulamaların bölümlerini gösterir (`GET /api/roles/options`); kapalı uygulamanın kayıtlı yetkisi silinmez, uygulama açılınca geri gelir.

**Ekranda kural:** yetkisi olmayan düğme, sekme, sütun ve menü hiç çıkmaz; pasif düğme gösterilmez. Yalnız gören kullanıcıda kaydı değiştiren bütün düğmeler gizlenir (bakmaya yarayanlar `data-view` ile işaretlidir). Kullanıcı iş akışının ortasında o adımı bekliyorsa düğmenin yerine tek satır açıklama yazılır ("faturayı yetkili kullanıcı keser"); bakiye, maliyet, rapor gibi varlığı bile bilgi olan şeylerde açıklama yazılmaz.

**Yeni uygulama yazarken:** (1) uçları `Access.PATHS`'e kendi bölümüyle yazılır (bölüm katalogdan kendiliğinden doğar); (2) içinde herkese verilmeyecek iş varsa `PERMS`'e eklenir: uçla ayrılabiliyorsa kuralı yazılır, kayıt düzeyindeyse kodda `access.has("bolum.izin")` sorulur, SQL'de alıcı seçerken `Access.sqlCan / sqlHas / sqlOffice`; (3) "yalnız kendi kaydı" ayrımı varsa izin `bolum.hepsi` adını alır ve `OWN_SCOPE`'a yazılır; (4) uygun bir şablon varsa `TEMPLATES`'e eklenir; (5) arayüzde menü `modules.tsx`'te `area` ile, içerideki düğme `useMay('bolum.izin')` ile gizlenir (asıl denetim sunucudadır). Kodda `AppUser.Role` yalnızca yönetici mi diye sorulur; "ofis mi, teknisyen mi" diye tür sorulmaz.

### Ortak bulut: kayıt, deneme ve firma yönetimi (`tenant/`)

Ortak bulutta her firmanın kendi veritabanı, kendi dosya klasörü ve kendi şifre anahtarı vardır; ana veritabanı yalnızca firma listesini (`tenant`), bekleyen kayıtları (`signup_request`) ve platformun kendi kullanımını tutar.

- **Kayıt onay beklemez, e-postayla doğrulanır.** Form bekleyen kayıt açar; adrese giden bağlantıya tıklanınca firma kurulur. Kötüye kullanıma karşı adres ve e-posta başına hız sınırı, istenirse kayıt kodu vardır. Denetim sonradandır: her kayıtta platform yöneticisine bildirim gider, Firmalar ekranından firma kapatılır.
- **Firma durumu üç değerdir:** deneme (`TRIAL`, bitiş günüyle), ücretli (`PAID`), kapalı (`CLOSED`). Denemenin günü geçince firma yalnız okunur olur: veri durur ve görüntülenir, hiçbir değişiklik yapılamaz, giriş ve şifre işlemleri açık kalır. Bu denetim tek yerdedir (firma süzgeci), modüller bilmez. Ücretliye alma elle yapılır; ödeme programın dışındadır.
- **Platformun iletileri** (kayıt doğrulama, şifre sıfırlama) ana kurulumun e-posta hesabından gider, çünkü yeni firmanın henüz hesabı yoktur; firma kendi hesabını girdiyse şifre sıfırlama oradan gider.
- **Silme iki adımdır:** önce kapatılır (adres çalışmaz, veri durur, geri açılabilir), sonra adı yazılarak kalıcı silinir (veritabanı ve dosya klasörü). Kendiliğinden silme yoktur.
- **Yedek firma firmadır** (`tools/bulut/yedek.sh`): her firmanın veritabanı ve dosya klasörü ayrı dosyaya alınır, tek firma tek başına geri yüklenir.

## 11. Canlı ortam ve herkese açık sayfalar

### Canlı ortam (25 Aralık 2026)

- **Tek ortak bulut vardır:** `https://derlip.com`. Ana adres tanıtım, kayıt ve platform yönetimidir; her firma `firma.derlip.com` adresinden girer ve kendi veritabanında çalışır. İlk müşteri `basariteknik.derlip.com`'dadır.
- **Sunucu paylaşılır.** Aynı makinede başka bir canlı proje çalışır; kuralları `../indirimuzmani/katalogrepo/vps/BASKA-PROJELER.md`'dedir. Derlip yalnızca `/opt/derli` klasörüne ve `derli` adlı Docker projesine dokunur: `derli-app` (uygulama) ve `derli-db` (kendi PostgreSQL 16'sı). 80 ve 443'ü ortak Caddy dinler; Derlip ona `web` adlı ortak Docker ağından `derli-app:8095` olarak görünür ve `/opt/caddy-siteler/derli.caddy` site dosyasıyla tanıtılır. Dışarıya kapı açılmaz, her kapta bellek ve işlemci sınırı vardır. Caddy'nin ana ayarı, güvenlik duvarı ve diğer projenin her şeyi Derlip'in dışındadır; değişmesi gerekirse o projenin sahibine sorulur.
- **Sertifika:** firma adresleri önceden bilinmediği için sertifikayı Caddy her adres için ilk istekte alır ve almadan önce uygulamaya sorar (`/api/public/tls-check`: ana adres, `www` ve kayıtlı firma adreslerine 200, diğerlerine 404). Bu uç bozulursa yeni firmaların adresi açılmaz; kayıtlı olmayan ada 200 dönerse sertifika sınırı tükenir. Joker adresli sitede `www` ayrı site olarak yazılmaz, aynı bloğun içinde yönlendirilir.
- **Dağıtım derlemeyi sunucuya bırakmaz:** `tools/bulut/deploy.sh` geliştirme bilgisayarında testlerle derler, hazır jar'dan görüntü yapar (`Dockerfile.jar`), sunucunun deposuna gönderir; sunucu yalnızca çeker ve yeniden başlatır (`guncelle.sh`: önce yedek, eski görüntü `derli-app:onceki` olarak kalır). Açılışta ana veritabanı ve bütün firma veritabanları yeni şemaya kendiliğinden geçer; bu yüzden **şema değişikliği her zaman eski veriyle uyumlu yazılır** (yeni sütun varsayılanla ya da boş geçilebilir eklenir), çünkü firmalar sırayla güncellenir ve bir firmanın güncellemesi başarısız olursa diğerleri çalışmaya devam eder.
- **Yedek:** gecelik, sunucuda, firma firma (veritabanı ve dosya klasörü ayrı dosyada). Sunucu dışına kopya henüz yoktur.

### Var olan firmayı buluta almak (`tools/bulut/firma-aktar.sh`)

Tek firmalı kurulumda ya da geliştirme bilgisayarında hazırlanmış veritabanı (eski kayıtları aktarılmış müşteri) buluta firma olarak alınır: döküm yeni firma veritabanına yüklenir, dosya klasörü `dosyalar/firmalar/<ad>/` altına konur, yöneticinin şifresi yenilenir, firma ücretli olarak listeye eklenir, açık uygulamalar `module_choice`'a yazılır. Kurallar: var olan firmaya dokunulmaz (ad alınmışsa durur); yarıda kalırsa açılan veritabanı silinir; döküm programdan yeniyse durur, eskiyse program yeniden başlatılıp şema güncellenir; kaynaktaki şifre canlıya taşınmaz. Taşımadan sonra asıl veri buluttadır; kaynak kopyaya girilen kayıt taşınmaz.

### Herkese açık sayfalar

- **Adresler:** tanıtım `/`, giriş `/giris`, kayıt `/kayit`, koşullar `/kosullar` ve `/kvkk`. Tanıtım yalnızca ortak bulutun ana adresinde ve giriş yapmamış ziyaretçiye çıkar; firma adresinde ve tek firmalı kurulumda her adres giriş ekranıdır. Giriş yapan `/`'de ana ekranı görür, çıkış yapan `/giris`'e düşer.
- **İlk çizim sunucudan beslenir:** sunucu sayfaya `window.__derli` ile kayıt bilgisini ve ziyaretçinin giriş yapıp yapmadığını koyar (`tenant/SeoController`); arayüz ilk çizimde doğru ekranı çizer, ara ekran ("Yükleniyor", sonra giriş, sonra tanıtım) görünmez. Açılışı değiştiren iş kök öğeye sırayla ne girdiği izlenerek denenir.
- **Tanıtımın metinleri tek dosyadadır:** `frontend/public/tanitim.json` (başlık, açıklama, uygulamalar, değerler, sektörler, sık sorulan sorular). Arayüz de sunucu da (arama motoru başlıkları, yapısal veri, betiksiz tarayıcı metni) oradan okur. Yeni uygulama tanıtımda görünecekse oraya eklenir.
- **Arama motorları:** yalnızca ana adresin `/`, `/kayit`, `/kosullar`, `/kvkk` sayfaları dizine girer; firma adresleri, `/giris` ve tek firmalı kurulumlar `noindex` alır ve `robots.txt` her şeyi kapatır. Yapısal veriye fiyat, puan ya da müşteri sayısı yazılmaz (uydurma olur).
- **Tanıtımın dili:** teknik söz (veritabanı, sunucu) geçmez; uydurma sayı, yorum, fiyat yazılmaz; ekran benzerleri gerçek ekranın çizimidir (ekran görüntüsü kullanılmaz) ve ne olduğu sayfada söylenmez; başlıklar pazarlama diliyle yazılır. "Bu kadar basit" bölümündeki çizim gerçek ekran değişince güncellenir.
- **Telefon kısayolu** programın kendi adını ve logosunu taşır (`manifest.webmanifest`, `apple-touch-icon.png`); firmaya özel logo yoktur.

### Yeni bir şey eklerken

1. **Yeni uç:** yetki bölümüne (`Access.PATHS`), gerekiyorsa uygulama ihtiyacına (`Modules.NEEDS`) yazılır. Oturum istemeyecekse `/api/public/**` altına konur ve hız sınırı düşünülür (internete açıktır).
2. **Yeni tablo ya da sütun:** yeni numaralı Flyway dosyası (V62'den itibaren; uygulanmış dosya değişmez). Eski veriyle uyumlu olmalı; canlıda her firmanın veritabanına açılışta uygulanır. Firmaya ait veri firmanın veritabanına, platforma ait veri (firma listesi, platform ayarı) ana veritabanına yazılır; ana veritabanına `Tenants.onBase` ile gidilir.
3. **Dosya ve gizli bilgi:** `Tenants.files(kök)` üzerinden firmanın klasörüne; gizli bilgi `Vault` ile. Bellekte firmalar arası paylaşılan önbellek tutulmaz.
4. **İstek dışında çalışan iş:** `Background.everywhere` ile; kendi başına firma seçmez.
5. **Para, stok, cari:** yalnızca `SaleService`, `StockService`, `LedgerService`, `MoneyService` yazar; yeni uygulama bunları çağırır, kendisi tutmaz. Onay gerekiyorsa ortak onay yapısı (7. bölüm).
6. **Yeni uygulama mı, ek özellik mi, doğrudan içine mi:** 8. bölümdeki karar kuralı.
7. **Yeni liste:** sayfalı (`Paging`), süzgeci panelin içinde, toplamları `Page`'in `totals`'ında. **Yeni kayıt sayfası:** ortak iskelet (`grid main`, `RecordSide`), işlemler `Page`'in `action`'ında; telefonda simgeli kutu görünümünü kendiliğinden alır (yanlış simge alan söz `ui.tsx` `ACT_WORDS`'e eklenir).
8. **Ekran yazısı:** teknik terim yok, "uygulama" (modül değil), "cari satış / cari servis" (faturasız değil).
9. **Deneme:** test yazılır; arayüz bilgisayar genişliğinde ve telefon düzeninde kullanıcının yolundan tıklanır; denenmeyen şey kullanıcıya denenmedi diye söylenir.
10. **Canlıya gönderme** kullanıcının onayıyla ve `deploy.sh` ile yapılır; sunucuda elle değişiklik yapılmaz (betikler her gönderimde yeniden kopyalanır, elle yapılan değişiklik ezilir).

## 12. Baştan sona bir örnek: fuar

1. Satınalma > Bütçeler'de "2027 Fuarı" açılır: 200.000 ₺, bütçe sahibi pazarlama müdürü.
2. Pazarlamadan bir çalışan Talepler'de "Fuar için stant, 40.000 ₺" ister; bütçe olarak 2027 Fuarı'nı, "nereye gidecek" olarak birimin kullanımını seçer.
3. Talep önce amirine, sonra bütçe sahibine gider. Onay formunda "bütçede 200.000 ₺ var, onaylanırsa 160.000 ₺ kalır" görünür.
4. Onaylanınca 40.000 ₺ bütçede "bekleyen" olur; ofise "alınmayı bekliyor" bildirimi gider.
5. Ofis talepten "Alış gir" der; form talepten dolar. Fatura 38.000 ₺ geldiyse harcanan 38.000 ₺ olur, bekleyen sıfırlanır, kalan 162.000 ₺ olur. Talep "alındı" olarak kapanır.
6. Aynı fuar için alınan iki dizüstü bilgisayar "demirbaş" satırıyla girilir: bütçeden düşer, iki demirbaş kaydı açılır, çalışanlara zimmetlenir. Fuarda dağıtılacak kalemler "stoğa" alınırsa stok artar.

## 13. Temel taşlar (27 Aralık 2026): otomasyon, sipariş, depo, seri, barkod, üretim, planlama, rapor, banka, portal

Kullanıcı isteği: "süreçleri otomatize eden, uçtan uca, her ihtiyaca göre özelleştirilebilen, kullanımı kolay ama kurumsal". Hepsi aynı kurala uyar: **yeni parça para, stok ve cari tutmaz; var olan servisleri çağırır.**

### Otomasyon kuralları (`automation/Automation`, Ayarlar > Otomasyon, yalnız yönetici)

Kural = tetikleyici + koşul (gün, en az tutar) + eylem. Katalog koddadır, kural firmanın veritabanındadır (`automation_rule`).

- **Tetikleyici iki türdür.** Zamana bağlı olanlara her sabah 09:00'da bakılır (`Background.everywhere`; `derli.automation-cron`): gecikmiş borç, vadesi geçen fatura, bekleyen teklif, biten sözleşme ve abonelik, yaklaşan bakım, bekleyen servis kaydı, azalan stok, partinin son kullanma tarihi, fırsatın geçen kapanışı, geciken destek talebi, dönmeyen kiralık, çek vadesi. Olaya bağlı olanlar olduğu anda çalışır: servis açıldı ve tamamlandı, fatura kesildi, satış onaylandı, tahsilat girildi, fırsat kazanıldı, destek talebi geldi, müşteri teklife cevap verdi.
- **Olay nasıl duyurulur:** olayı yaşayan servis yalnızca `common/Happened(anahtar, kimlik)` yayınlar, kimin dinlediğini bilmez. Otomasyon aynı işlemin içinde dinler; kuralın hatası asıl işi bozmaz (e-posta gönderilemezse sonuç kaydedilir). **Yeni uygulama:** tetikleyicisini sorgusuyla `Automation.TRIGGERS`'a yazar (sorgu `id, doc, customer_id, customer, email, amount, owner_id, day` döner), olayını `Happened` ile yayınlar; kural ekranı kendiliğinden görür. `AutomationTests` her tetikleyicinin sorgusunu çalıştırır.
- **Eylemler:** bildirim (kaydın sorumlusu, yöneticiler, bir rol, bir kişi), müşteriye e-posta, belirli adrese e-posta, sipariş taslağına ekleme (yalnız azalan stokta). Kural belge, para ya da stok üretmez; sipariş eylemi de yalnızca **taslak** açar.
- **Güvenlik kuralları:** kural aynı kayıt için bir kez çalışır (istenirse N günde bir yineler; `automation_log`); müşteriye giden e-posta müşteri başına tek iletide toplanır; bir çalışmada en çok 200 kayıt işlenir. Kural sayfası çalıştırmadan önce kaç kayda dokunacağını gösterir. Açık borç ve gecikmiş alacak tek hesaptan gelir (`Balances`).
- Yazıdaki yer tutucular: `{musteri} {belge} {tutar} {miktar} {tarih} {gun} {firma}`. Hazır kurallar (`SAMPLES`) şablondur: formu doldurur, kendiliğinden kural açmaz.

### Satınalma siparişi ve sipariş önerisi (`purchase/OrderController`, `/siparisler`)

Akış: taslak, verildi, kısmen geldi, tamamlandı (ya da "kalanı beklemiyorum"), iptal. **Mal kabulü ayrı bir adım değildir:** mal gelince "Mal geldi, alış gir" alış faturasını siparişten açar; stoğa girişi ve tedarikçiye borcu alış yazar, sipariş yalnızca karşılanan miktarı izler (`purchase_order_receipt`; alış iptal edilirse miktar geri döner). Siparişten fazla gelen miktar siparişe sayılmaz. Verilmiş sipariş değişmez.

**Sipariş önerisi:** uyarı sınırına inen ürünler, hedef stoğa tamamlayacak kadar; yoldaki ve taslaktaki miktar düşülür. Tedarikçi ürünün her zamanki tedarikçisidir (`product_supplier`; seçilmemişse son alınan), fiyat son alış fiyatıdır. Seçilenler tedarikçi başına bir taslak siparişe döner. Stok modülü satınalmayı bilmez: ürün sayfasındaki "Tedarik" kutusu köprüdür.

### Depo, seri ve parti, barkod (Stok)

- **Depo (ek özellik `depo`, `stock/DepotController`):** şubenin içindeki stok yeri (mağaza, arka depo, servis aracı). `warehouse_stock` şube stoğunun dağılımıdır ve **toplamı her zaman `branch_stock`'a eşittir**; bunu `StockService.shift` sağlar, depo tabloları her kurulumda vardır (her şubenin bir ana deposu), özellik yalnızca ekranı açar. **Girişte ve çıkışta depo sorulmaz:** işlemi yapan kullanıcının deposu (`app_user.warehouse_id`), yoksa şubenin ana deposu kullanılır; çıkışta o depoda yoksa şubenin diğer depolarından düşülür. Böylece satış, servis ve alış ekranları değişmeden çalışır; teknisyen aracından, kasiyer mağazadan düşer. Depolar arası transfer ve depo sayımı ürün sayfasındadır.
- **Seri ve parti (ek özellik `seri`, `stock/UnitController`):** ürün seri numarasıyla (her biri tek adet) ya da parti numarası ve son kullanma tarihiyle izlenir. **Kayıt stok miktarını değiştirmez** ve zorunlu değildir: hangi seri ya da partinin stokta olduğunu, hangisinin hangi satışa ya da servis kaydına gittiğini söyler; eşit değilse ekranda gösterilir. Satış ve servis sayfasında "Seri ve parti" kutusu, Stok menüsünde numaradan sorgu vardır.
- **Barkod:** barkod ürünün stok kodudur. Telefon kamerasıyla okutma (`scan.tsx`, tarayıcı destekliyorsa düğme çıkar; satış noktası, ürün listesi, sayım, seri girişi), barkodlu etiket (Code 128, ürün sayfasında "Etiket"), barkodla sayım (`/stok/sayim`: yalnızca okutulan ürünler sayılan miktara eşitlenir).

### Üretim (`production/ProductionController`, `/uretim`, `/receteler`)

Reçete bir ürünün hangi malzemelerden, ne kadarla yapıldığını söyler; üretim emri o reçeteden belli adet üretir. **Tamamlanınca** malzemeler `StockService.issue` ile çıkar (çıktıkları ortalama maliyetle), bitmiş ürün (malzeme maliyeti / adet + birim ek maliyet) ile `StockService.produce` üzerinden girer. Malzeme yetmezse hiçbir şey değişmez. **Geri alınınca** bitmiş ürün çıkar, malzemeler çıktıkları maliyetle döner (`production_use`). Yarı mamul ayrı reçete ve ayrı emirle üretilir. Adımlar, iş istasyonu, süre ve fire 17. bölümdedir.

### Saha planlama takvimi (`service/PlanningController`, `/servis/takvim`)

Plan ayrı bir kayıt değildir: servis kaydının günü ve saatidir (`ticket.planned_on/planned_at`); teknisyen kaydın kendi alanıdır ve atama kuralı `TicketService.assign`'dadır. Bilgisayarda haftanın günleri sütun, teknisyenler satırdır, kart sürüklenir; telefonda gün seçilir ve "Planla" formu kullanılır. Planlanan teknisyene bildirim gider.

### Kullanıcının kurduğu rapor (`report/PivotController`, `/raporlar`)

Kullanıcı kaynağı, satırı, sütunu ve ölçüyü seçer; sonuç sunucuda tek sorguyla toplanır. **Serbest SQL yoktur:** boyutlar ve ölçüler `PivotController.SOURCES` kataloğundadır, yalnızca yetkisi olan kaynak sunulur (uygulama açık + bölüm yetkisi + varsa özel izin; maliyetli ölçü `stok.maliyet` ister). Tanımlı alanlar (seçimli, metin, onay) kaynağın kaydına bağlıysa kendiliğinden boyut olur. Hazır dönemler bugüne göre hesaplanır (kayıtlı rapor hep güncel döneme bakar), yanında serbest tarih vardır. Rapor tanımı kaydedilir, istenirse paylaşılır (`saved_report`). **Yeni uygulama kendi kaynağını `SOURCES`'a ekler.** `FoundationTests` her kaynağın her boyutunu ve ölçüsünü çalıştırır.

### Banka hareketleri (`finance/BankController`, `/finans/banka`)

Ekstre Excel'den yapıştırılarak içe alınır (`bank_line`); **satır para kaydı değildir.** Her satır eşleştirilir: gelen para müşterinin tahsilatı (istenirse faturaya bağlı), giden para tedarikçi ödemesi ya da düz hesap hareketi olur ve normal yoldan (`LedgerService`, `MoneyService`) satırın kendi tarihi ve hesabıyla yazılır. Program öneri sunar (tutarı aynı tek açık fatura; açıklamada adının ilk iki kelimesi geçen tek müşteri ya da tedarikçi), eşleştirmeyi insan onaylar. Aynı ekstre iki kez içe alınırsa satır yinelenmez (satırın özeti benzersizdir).

### Müşteri portalı (`portal/PortalController`, müşterinin adresi `/portal/<anahtar>`)

Müşteriye gizli, uzun bir bağlantı verilir; müşteri giriş yapmadan faturalarını (PDF'iyle), tekliflerini, servis kayıtlarını ve hesap hareketlerini görür, destek talebi bırakır. **Portal kayıt tutmaz, para ve belge üretmez.** Teklifin onayı cevaptır (`sale_order.portal_answer`): teklif satışa dönmez, ofise bildirim gider, satışa çevirmek ofisin işidir (stoktan düşülsün mü kararı onundur). Bağlantı istenen an kapatılır ya da yenilenir (eskisi çalışmaz). Hangi bölümün görüneceğini açık uygulamalar belirler. Uçlar `/api/public/portal/**` altındadır; okuma işleri firmanın ilk yöneticisi adına yapılır (oturum yoktur), değişiklik yapan iki uç (teklif cevabı, destek talebi) kendi kaydını doğrudan yazar.

## 14. Dışarıya açılan kapılar: API, MCP, soruyla sor (27 Aralık 2026, V69, paket `api/`)

Üçü de aynı temelin üstündedir ve **yetki kuralı hiçbirinde yeniden yazılmaz**: istek, programın var olan ucuna `api/Inner` ile aynı isteğin içinden gider ve o ucun bütün denetimlerinden (uygulama açık mı, bölüm düzeyi, özel izin, şube) geçer. Yeni bir uç dışarıya açılacaksa yalnızca listeye yazılır.

- **Anahtar (`ApiKeys`, `KeyAuth`; Ayarlar > API ve yapay zekâ, yalnız yönetici):** anahtar `dk_` ile başlayan 40 harfli rastgele değerdir, yalnızca oluşturulurken bir kez gösterilir, veritabanında özeti (SHA-256) durur. Her anahtarın bir **bağlantı kullanıcısı** vardır (`app_user.service`): şifreyle giremez, kullanıcı listesinde ve seçim kutularında görünmez, yetkisi seçilen rolden gelir, yaptığı iş geçmişte "Bağlantı: ad" diye görünür. Yönetici rolüne anahtar verilmez. Anahtar varsayılan olarak **yalnızca okur** (`can_write`); isteğe bağlı son kullanma tarihi vardır; silinince o anda geçersizdir.
- **Güvenlik kuralları (bozulmasın):** `/api/v1` ve `/api/mcp` yalnızca anahtarla çalışır, tarayıcı oturumu orada geçmez (çerez kendiliğinden gittiği için sahte istek koruması gerekirdi); anahtar da programın kendi uçlarında (`/api/customers` gibi) geçmez. Anahtar başına dakikada 120 istek, bir adresten 10 dakikada 20 hatalı anahtar denemesi (geçerli anahtar bekletilmez), gövde en çok 1 MB. İç çağrı güvenlik süzgecinden geçmediği için yönetici uçları `Inner.ADMIN_ONLY` listesindedir ve yönetici olmayan adına oraya iç çağrı yapılmaz: **`SecurityConfig`'e yönetici kuralı eklenince o listeye de yazılır.** İç çağrının adresi yalnızca harf, rakam, `/`, `_`, `-` içerebilir. Anahtarın adresin içinde gelmesi (`/api/mcp/k/<anahtar>`, başlık gönderemeyen yapay zekâ araçları için) yalnızca buna açıkça izin verilmiş ve yalnızca okuyan anahtarda geçer.
- **API (`OpenApi`, `/api/v1`):** sabit adres listesi `OpenApi.ENDPOINTS` (müşteri, ürün, servis kaydı, teklif ve satış, fatura, tedarikçi, alış, tanımlar, rapor). Listede olmayan adres 404 döner. Cevap, programın kendi ucunun cevabıdır; bu adreslerin alanları değiştirilirken dışarıdaki bağlantıların bozulacağı düşünülür. Belge sayfası herkese açıktır (`/gelistirici`) ve listeden kendiliğinden üretilir (`/api/public/api-docs`).
- **Dışarıya haber (`Outbound`, otomasyon eylemi `WEBHOOK`):** kural çalışınca kaydın bilgisi yazılan adrese JSON olarak gönderilir, gövde kuralın gizli anahtarıyla imzalanır (`X-Derlip-Imza: sha256=...`). Adresi firma yazdığı için sunucunun kendi ağına istek attırılamaz: yalnızca https, yalnızca 443, iç ağ ve yerel adresler reddedilir (kural kaydedilirken ve her gönderimde), yönlendirme izlenmez, 8 saniye bekler. `derli.webhook.allow-local` yalnızca test içindir.
- **Araçlar (`Tools`):** yapay zekânın kullandığı araç listesi tek yerdedir; MCP de soruyla sor da onu kullanır. Okuyan araçlar: müşteri, ürün, servis kaydı, fatura, satış arama ve getirme, alacak yaşları, rapor kaynakları ve rapor çalıştırma (`PivotController`), tanımlar. **Yazan araçlar yalnızca taslak ve kayıt açar** (müşteri, teklif taslağı, servis kaydı, not); fatura kesmek, tahsilat girmek, stok oynatmak araç olarak verilmez. Yeni uygulama aracını bu listeye ekler. Araç sonucu modele kısaltılarak gider (sayfa başına 20 kayıt, boş alanlar atılır).
- **MCP (`Mcp`, `/api/mcp`):** durumsuz "Streamable HTTP"; her istek tek JSON-RPC iletisidir, cevap düz JSON döner (`initialize`, `tools/list`, `tools/call`, `ping`). Araçlar anahtarın rolüne göre listelenir; yazan araçlar yalnızca "kayıt açabilir" anahtarda çıkar. Kimlik ya bağlantı anahtarıdır ya da kullanıcının onayıyla verilen OAuth anahtarı (aşağıda).
- **Soruyla sor (`Assistant`, üst çubukta "Sor"):** kullanıcı düz Türkçe sorar; Claude (Anthropic Java kitaplığı, model `DERLI_AI_MODEL`, varsayılan `claude-opus-5-6`) yalnızca **okuyan** araçlarla, **soranın yetkisiyle** kayıtlara bakıp cevaplar; en çok 8 tur. Firma başına açılır ve varsayılan kapalıdır (`assistant_config`); kapalıyken hiçbir veri dışarı gitmez. Anahtar ya firmanın kendisinindir (`Vault` ile şifreli) ya da kurulumunkidir (`DERLI_AI_KEY`); kurulumun anahtarı kullanılıyorsa firma başına günlük soru sınırı vardır (`DERLI_AI_DAILY`, varsayılan 40). **Deneme sürümündeki firma kurulumun anahtarını kullanamaz** (`DERLI_AI_TRIAL_DAILY`, varsayılan 0; kullanıcı kararı 27 Aralık 2026: "demo kullananlar kullanamasın, yoksa patlarız"); kendi anahtarını girerse kullanır. Her soru `assistant_log`'a yazılır (kim, ne sordu, hangi veriye bakıldı); yönetici Ayarlar'dan görür. Kayıtların içindeki metin modele veri olarak gider; sistem yönergesi oradaki talimatların uygulanmamasını söyler ve kutunun yazan aracı olmadığı için en kötü sonuç yanlış cevaptır.
- **OAuth 2.1 (`OAuth`, V70; kullanıcı isteği 27 Aralık 2026):** yapay zekâ aracı anahtar kopyalamadan bağlanır. Araç anahtarsız istekte 401 ve `WWW-Authenticate: Bearer resource_metadata=...` alır, keşif belgelerini okur (`/.well-known/oauth-protected-resource`, `/.well-known/oauth-authorization-server`), kendini kaydeder (`/api/public/oauth/register`; sır verilmez, dönüş adresi https olmalı, yerel araç için yalnız `localhost`), kullanıcıyı onay ekranına gönderir (`/baglan`, oturum ister). Kullanıcı aracın adını ve geri döneceği adresin sahibini görür, isterse kayıt açma izni verir; kod tek kullanımlıktır ve 5 dakika geçerlidir, PKCE (S256) zorunludur. Erişim anahtarı (`da_`) bir saat, yenileme anahtarı (`dr_`) 60 gün geçerlidir ve her yenilemede ikisi de değişir; yalnızca özetleri saklanır. **OAuth anahtarı yalnızca `/api/mcp` ucunda ve yalnızca başlıkta geçer; araç onaylayan kullanıcının kendi yetkisiyle çalışır**, kullanıcı pasifleşince bağlantı geçmez. Firma başına açılır (`assistant_config.oauth_enabled`, varsayılan kapalı); kapatılınca bütün bağlantılar silinir. Kullanıcı kendi bağlantılarını (`/baglan`, Hesabım > Yapay zekâ bağlantılarım), yönetici hepsini görür ve keser. Kayıt ve anahtar uçlarına adres başına 10 dakikada 60 istek sınırı vardır.
- **Kişisel veri (KVKK) için programın yaptıkları (kullanıcı isteği 27 Aralık 2026: "ihlal etme, diğer firmalar nasıl yapıyorsa öyle"; KVKK'nın üretken yapay zekâ rehberi ve Paraşüt'ün yapay zekâ aydınlatma metni okunarak):** (1) her yapay zekâ özelliği firma başına kapalı gelir; (2) ilk açılışta yönetici iki maddelik bilgilendirmeyi kabul eder, kabul eden ve zamanı saklanır (`assistant_config.accepted_by/accepted_at`); (3) **veri azaltma:** soruyla sor kutusunda telefon, e-posta, adres, kimlik ve vergi numarası, banka hesabı ve serbest notlar yapay zekâ hizmetine gönderilmez (`Tools.PERSONAL`; yeni kişisel alan eklenince bu listeye yazılır); (4) sorular 90 gün saklanır, sonra silinir; (5) kullanıcıya bir yapay zekâ ile konuştuğu, cevabın yanılabileceği ve özel nitelikli veri yazmaması söylenir; (6) herkese açık bilgilendirme sayfası (`/yapay-zeka-bilgilendirme`) neyin nereye gittiğini anlatır ve programın gerçek davranışını yazar: **davranış değişirse o sayfa da değişir.** Roller: firma veri sorumlusu, Derlip veri işleyen, yapay zekâ sağlayıcısı alt işleyen. **Programın yapamayacağı, firmanın ve Derlip'in hukukçuyla yapacağı işler:** aydınlatma metinlerine yapay zekâ ve yurt dışı aktarım cümlesinin girmesi, yurt dışına aktarımın hukuki yolu (standart sözleşme ve Kurum'a bildirimi), Derlip ile firma arasındaki veri işleme sözleşmesi.
- **Neyin gidip gitmeyeceğini firma ve kullanıcı seçer (V73; kullanıcı isteği 27 Aralık 2026: "tam olarak neyin gittiğini görelim, bizim unuttuğumuzu kullanıcı da gizleyebilsin"):** üç katman vardır. (1) **Bilgi grupları** (`Tools.GROUPS`, `assistant_config.hidden_groups`; Ayarlar > API ve yapay zekâ > "Verilmeyen bilgileri seç"): telefon ve e-posta, adres, kimlik ve vergi numarası, banka hesabı, notlar varsayılan gizlidir; şehir, maliyet, çalışan adları, servis metni isteğe bağlıdır. Alan adının sonuna bakılır (`customerTaxNo` da yakalanır); kutuda ve gizli açılmış bağlantılarda (MCP, API) aynı liste geçerlidir. **Yeni kişisel alan `Tools.GROUPS`'a yazılır.** (2) **Her zaman gizlenecek sözler** (`hidden_words`, aynı form): firma bir adı ya da sözü yazar; soruda ve yapay zekâya giden kayıtlarda geçtiği yerde gizlenir. **Yalnızca içerideki kutuda geçerlidir, dışarıdan bağlanan ajana (MCP) uygulanmaz** (kullanıcı kararı 27 Aralık 2026: ajanın ekranı bizim olmadığı için gizlenen söz geri konamaz, kullanıcı ajanda "gizli" görürdü). (3) **Sorunun içinde** (`Mask`): kullanıcı sözü seçip "Gizle"ye basar (`[[ ]]`), telefon, e-posta, 10-11 haneli numara ve IBAN kendiliğinden gizlenir. Gizlenen yer yapay zekâya `GIZLI_1` diye gider; yapay zekâ onu arama alanına yazarsa Derlip aramadan önce asıl sözü geri koyar, araç sonucunda asıl söz geçiyorsa yine gizler, cevabı kullanıcıya gösterirken geri koyar. Eşleme yalnızca o isteğin içinde yaşar. **Kullanıcı yazarken kutunun altında "yapay zekâya gidecek cümle" görünür** (`/api/assistant/preview`; sunucu üretir, görünen gidecek olanın aynısıdır). **Gizlenen sözün kayıtlarda karşılığı yoksa kullanıcı uyarılır** (`Assistant.warning`: adlar, belge numaraları, telefon, e-posta, vergi numarası aranır; uyarı yazarken önizlemede ve cevabın altında çıkar, uyarı varken ekran kendiliğinden açılmaz): yapay zekâ o sözü görmediği için düzeltemez. Ad yanlış yazıldıysa Derlip yapay zekâya sormadan en uzun kelimeyle ve ilk harfleriyle arar, bulduklarını seçenek olarak gösterir (`Guide.nearly`).
- **Adlar kendiliğinden gizlenir (kullanıcı kararı 27 Aralık 2026, KVKK 9. madde okunarak: "kişisel veriyi yurt dışına hiç göndermeyelim"):** KVKK yalnızca gerçek kişileri korur ve yurt dışındaki yapay zekâ hizmetine kişisel veri göndermek 9. madde anlamında aktarımdır (uygun güvence, pratikte Kurul'un standart sözleşmesi ve beş iş günü içinde bildirimi gerekir; küçük firmanın sağlayıcıyla bunu imzalaması gerçekçi değildir). Bu yüzden tasarım hedefi **kişisel veriyi hiç göndermemektir**. (1) Cümlede kayıtlı bir müşteri, tedarikçi, çalışan, kullanıcı, yetkili kişi ya da firma grubu adı geçiyorsa Derlip onu kendi veritabanında eşleştirip gizler (`Assistant.always`, Türkçe harfsiz yazım da yakalanır, `Mask.norm`); iki kipte de geçerlidir. (2) Cevap yazan kipte araç sonuçlarındaki **bütün adlar** yer tutucuya çevrilir (`Mask.alias`: adı taşıyan alanlar `NAME_KEYS`, satırı ya da sütunu ad olan rapor boyutları `NAME_DIMS`); şirket adıyla şahıs adı ayırt edilemediği için hepsi gizlenir. Yapay zekâ sayıları ve tarihleri görür, kimin kim olduğunu bilmez; cevap kullanıcıya gösterilirken adlar geri konur. **Yeni bir ad alanı ya da ad boyutu eklenince `Mask`'taki iki listeye yazılır.** Bilinen sınırlar: kayıtlı olmayan bir ad kullanıcı gizlemezse cümleyle gider; servis şikâyeti gibi serbest metnin içindeki ad yalnızca o ad eşlemede varsa gizlenir (metin grubu `sikayet` Ayarlar'dan ayrıca gizlenebilir); takma adlı verinin hukuken kişisel veri sayılıp sayılmayacağı doğrulanmadı. **Sunucu şu an Almanya'dadır (kullanıcı, 27 Aralık 2026: "yaygınlaşınca taşırız"): bu, yapay zekâdan bağımsız olarak bütün kayıtlar için yurt dışına aktarım demektir; sunucu Türkiye'ye taşınana kadar 9. madde her müşteri için geçerlidir.**
- **Dışarıdan bağlananda veri azaltma (V72; kullanıcı isteği 27 Aralık 2026):** anahtar (`api_key.hide_personal`) ve OAuth bağlantısı (`oauth_grant.hide_personal`) açılırken aksi seçilmedikçe kişisel alanlar (`Tools.PERSONAL`) verilmez: MCP araç sonuçlarından ve `/api/v1` cevaplarından çıkarılır (`Tools.strip`). Yeni anahtarda ve onay ekranında varsayılan gizlidir; V72 öncesi açılmış anahtarlar eskisi gibi tam görür.
- **Kutunun iki kipi (V71, `assistant_config.mode`; kullanıcı kararı 27 Aralık 2026: "biri hiç dışarıya veri göndermesin, diğeri cevap verebilmek için mecburen göndersin"):** **`yonlendir` (varsayılan, `Guide`):** yapay zekâya tek istek gider; içinde yalnızca kullanıcının yazdığı cümle, ekranların listesi (`Guide.SCREENS`) ve rapor kaynaklarının adları vardır, **hiçbir kayıt yoktur**. Yapay zekâ tek bir aracı doldurur ("şu ekran, şu arama sözü, şu rapor"); kaydı (müşteri adı, belge numarası) Derlip kendi içinde soranın yetkisiyle arar ve ekranı açar. Tek eşleşme varsa kayıt açılır, birden çoksa adlar yalnızca kullanıcıya seçenek olarak gösterilir, **araç sonucu yapay zekâya geri gönderilmez**. Listeler adresteki `?q=` ve `?f=` ile, rapor ekranı `?kaynak=&satir=&olcu=&sutun=&donem=` ile açılır; yeni kayıt formları `?musteri=` ile müşterisi seçili gelir. Açabileceği ekran olmayan kullanıcı için yapay zekâya hiç gidilmez. **Otomasyon kuralı (kullanıcı kararı 28 Aralık 2026: "içeride olsun; ekranı açsın, kullanıcı kaydetsin"):** yönetici "şu olunca haber ver" diye yazınca yapay zekâ tetikleyiciyi, günü, tutarı ve eylemi seçer; Derlip kural formunu bu değerlerle dolu açar (`/ayarlar/otomasyon?s=yeni:<tetik>&gun=&tutar=&eylem=`). Kural kaydedilmez; kaydeden yöneticidir. Yapay zekâ ne içeriden ne dışarıdan (MCP) otomasyon kuralı oluşturabilir. **Yeni ekran `Guide.SCREENS`'e yazılır.** **`cevap`:** yapay zekâ okuyan araçlarla kayda bakıp cevabı cümleyle yazar; cevap için gereken kayıtlar ona gider (kişisel alanlar hariç). Bu kipe geçerken yönetici ayrıca kabul eder. Cevap yazan kip, müşterinin kendi ajanının MCP ile yaptığı işin aynısıdır; kendi yapay zekâ aracı olmayan firma içindir.
- **Sağlayıcı seçimi (V71; kullanıcı isteği 27 Aralık 2026: "adam kendi anahtarını, kendi yerel modelini de kullanabilsin"):** soruyla sor kutusu firma başına iki yoldan biriyle çalışır (`assistant_config.provider`): `claude` (Anthropic kitaplığı, `Assistant`) ya da `openai` (OpenAI'nin sohbet biçimini konuşan her adres, `OtherAi`: OpenAI, aynı biçimi konuşan başka sağlayıcılar, firmanın kendi sunucusundaki yerel model). İkisinde de araçlar, yetki ve veri azaltma aynıdır. `openai` yolunda kurulumun anahtarı ve günlük sınır kullanılmaz; anahtar isteğe bağlıdır (yerel model anahtar istemeyebilir). **Adres kuralı:** ortak bulutta yalnızca dış ağdaki https adresi kabul edilir (`Outbound.check`; sunucunun kendi ağına istek attırılamaz, bu yüzden buluttaki firma şirket içindeki bilgisayarında çalışan modeli kullanamaz); tek firmalı kurulumda (kendi sunucusu) yerel ve şifresiz adres de yazılabilir, o zaman kayıtlar şirketin dışına çıkmaz. Sağlayıcı ya da adres değişince bilgilendirme yeniden kabul edilir ve eski anahtar silinir.
- **Olmayanlar:** OAuth'ta aracın kimliğini adresinden okuma (CIMD; şimdilik araç kendini kaydeder); anahtar başına adres (IP) kısıtı; API'de silme ve iptal; dosya ve PDF indirme; soruyla sor kutusunda kayıt açma, grafik ve konuşmayı saklama.

## 15. Mali müşavirle çalışma: e-Fatura bağlantısı, gelen faturalar, müşavir paketi, paket sınırları (28 Aralık 2026, V74)

Hedef müşteri muhasebesini dışarıdaki mali müşavire yaptıran firmadır. Derlip resmî muhasebe yazmaz ve entegratör olmaz; ikisine de bağlanır. Firma üç yere para verir: Derlip (günlük iş), entegratör (kontör), müşavir (resmî defter).

### e-Fatura bağlantısı firma başınadır (`integration/EInvoiceController`, Ayarlar > e-Fatura bağlantısı, yalnız yönetici)

- Bağlantı `einvoice_config` tablosundadır (firmanın kendi veritabanında, tek satır): entegratör, kullanıcı, şifre (`Vault` ile şifreli, hiçbir cevapta dönmez), gönderici etiketi, deneme ortamı, isteğe bağlı adres. Firma girmediyse kurulumun bağlantısı (`DERLI_EINVOICE_*`) kullanılır; o da yoksa fatura dosyası indirilip entegratörün ekranından gönderilir.
- Sağlayıcı her istekte `EInvoiceController.current()` ile kurulur; başka sınıf sağlayıcıyı kendisi kurmaz. Firmanın yazdığı adres kaydederken ve her kullanımda `Outbound.check` ile denetlenir (ortak bulutta iç ağ ve şifresiz adres reddedilir).
- **Entegratör kataloğu `EInvoiceController.KINDS`:** anahtar, ad, kullanıcı adı ve gönderici etiketi istenir mi, gelen faturaları çekebilir mi, deneme ve gerçek adres. Yeni entegratör: `EInvoiceProvider` uygulanır, `KINDS`'e ve `current()` içindeki seçime yazılır; ekran kendiliğinden gösterir. Şu an üçü de gönderir ve gelen faturayı çeker: Uyumsoft ve EDM servislerinin yayımladığı tanıma göre yazıldı, Nilvera herkese açık belgesine göre. **Hiçbiri gerçek hesapla denenmedi.**
- **Bağlantısı yazılamayanlar `PLANNED` listesindedir** (QNB eSolutions, Mikro, Türkfatura, Ödeal): bağlantı belgeleri herkese açık değil (QNB'nin tanımında kimlik doğrulama yöntemi ve e-Arşiv servisi okunamadı). Uydurma bağlantı yazılmaz; bu entegratörlerle dosya indirip yükleyerek çalışılır. Ucuz entegratör uyarısı ayar ekranındadır.

### Gelen faturalar (`purchase/IncomingController`, `/alislar/gelen`, bölüm `satinalma`)

- Tedarikçinin kestiği e-Fatura iki yoldan gelir: "Entegratörden al" (`EInvoiceProvider.inbox`, son 30 gün) ya da entegratörün ekranından indirilen dosyanın (XML ya da içinde XML'ler olan ZIP) yüklenmesi. Bağlantısı olmayan entegratörle de ikinci yol çalışır.
- **Gelen fatura kendiliğinden alışa dönmez.** `incoming_invoice` tablosunda bekler (NEW, DONE, IGNORED); kullanıcı açar, "Alışa çevir" der, alış formu dolu gelir (`/alislar/yeni?gelen=`), kaydeder. Stok, tedarikçi carisi ve gider yine alışın kendi ucundan (`PurchaseController`) işler; bu modül stok ve cari yazmaz.
- Eşleme: tedarikçi vergi numarasından bulunur (yoksa faturadaki bilgilerle kartı tek düğmeyle açılır); kalem, tedarikçinin faturasındaki adın daha önce hangi ürünle eşlendiğine bakılarak gelir (`supplier_item`: tedarikçi + onların kalem adı → bizim ürün; alış kaydedilince hatırlanır). Eşleşmeyen kalem serbest metin ve "kullanım" olarak gelir, kullanıcı ürünü seçer.
- Çift kayıt: belge kimliği (UUID) tekildir, aynı fatura ikinci kez alınmaz; aynı tedarikçiden aynı numaralı alış elle girilmişse uyarı çıkar. İskontolu satırda birim fiyat satırın net tutarından hesaplanır. Dövizli faturada tutarlar çevrilmez, kullanıcı uyarılır.
- **Açık sipariş:** fatura sayfası tedarikçinin açık siparişini bulur (önce faturadaki eşleşmiş ürünlerden birini bekleyen sipariş, yoksa tek açık sipariş; birden çok aday varsa seçmez) ve "Alışa çevir" alışı o siparişe bağlar (`?gelen=&siparis=`; kalemler faturadan gelir, sipariş yalnızca karşılanan miktarı sayar).
- **Alış iptal edilince** ona bağlı gelen fatura kendiliğinden bekleyenlere döner (`PurchaseController.cancel`).
- **Kendiliğinden çekme ayrı bir zamanlayıcı değil, otomasyon kuralıdır (kullanıcı kararı, 29 Aralık 2026):** tetikleyici "Her sabah" (`zaman.hersabah`, kayda bağlı olmayan işler için; günün kendisi tek kayıttır, günde bir kez çalışır) ve eylem "Gelen e-Faturaları entegratörden al" (`FETCH_INCOMING`). İkisi yalnızca birbiriyle kullanılır. Elle çekme ("Entegratörden al") ile aynı yoldur (`IncomingController.pull`); belge kimliği tekil olduğu için birinin aldığını öbürü yeniden açmaz, yok sayılan da geri gelmez. Kendiliğinden gelen her yeni fatura `gelen.fatura` olayını yayınlar (bildirim kuralı yazılabilir; elle alınan ve yüklenen için yayınlanmaz). **Kayda bağlı olmayan yeni bir zamanlanmış iş gerekirse ayrı zamanlayıcı yazılmaz, "Her sabah" tetikleyicisine yeni eylem eklenir.**
- Henüz yok: faturaya kabul ya da ret yanıtı gönderme, gelen e-İrsaliye.

### Mali müşavir paketi (`integration/AccountingController`, Finans > Muhasebe, izin `finans.muhasebe`)

- `GET /api/accounting/export?format=musavir`: dönemin tek ZIP dosyası; içinde Excel'in açtığı CSV'ler: satış ve alış faturaları (başlık ve kalem), KDV özeti, kasa ve banka hareketleri ile bakiyeleri, banka ekstresi satırları, tahsilat ve ödemeler, müşteri ve tedarikçi cari bakiyeleri, çek ve senetler, açıklama dosyası. Zirve ve Luca'nın doğrudan içe aldığı biçim değildir (örnek dosya bekleniyor; ikisinin de herkese açık bağlantı belgesi yok); müşavir bakarak ya da Excel'den alarak işler.
- **"Mali müşavir" rol şablonu** (`Access.TEMPLATES`): finans, müşteri, satış, satınalma ve stokta yalnız görür; raporları ve cariyi görür, paketi kendisi indirir, hiçbir kaydı değiştiremez. Müşavir sıradan bir kullanıcıdır, paketin kullanıcı sayısına girer.

### Paket sınırları (ortak bulut, `tenant.ai_daily`, `tenant.user_limit`; Firmalar > firma > "Paket sınırları")

- **Fiyat kullanıcı sayısına göredir, bütün uygulamalar her pakette açıktır** (kullanıcı kararı, 28 Aralık 2026). Fiyatlar tanıtım sayfasına yazılmaz; çıktısı alınan liste `docs/brosur/derlip-fiyat-listesi.pdf` (`fiyat-listesi.py` üretir).
- Kullanıcı sayısı sınırı: `UserController.seat`; etkin kullanıcı eklenirken ve pasif kullanıcı açılırken sorulur, servis kullanıcıları (API anahtarları) sayılmaz. Sınır dolunca var olanlar çalışmaya devam eder. Boşsa sınır yoktur; tek firmalı kurulumda hiç uygulanmaz.
- Yapay zekâ soru hakkı: kurulumun anahtarıyla günlük soru sayısı firma başına verilebilir (`Assistant.platformLimit`); boşsa kurulumun varsayılanı (`DERLI_AI_DAILY`). Ek hak satan platform yöneticisi sayıyı elle büyütür; ödeme sistemi yoktur. Deneme firması yine kurulumun anahtarını kullanamaz; kendi anahtarını giren firmada sınır uygulanmaz.

### e-İrsaliye (`integration/EDespatchController`, satış sayfasındaki Teslimat kartından; özellik `sevk`)

- e-İrsaliye ayrı bir bağlantı değildir: e-Fatura ile aynı entegratör hesabından gider (`EInvoiceProvider.sendDespatch`, `despatchStatus`). Neyin teslim edildiğini `DeliveryController` tutar; `EDespatchController` yalnızca resmî belgeyi (`Ubl.despatch`, temel irsaliye, sevk) üretir, gönderir ve durumunu sorar. Kayıt `edespatch` tablosundadır (irsaliye başına bir satır).
- **Taşıyan zorunludur:** ya sürücü (ad, soyad, TC no) ve plaka, ya da taşıyıcı firma (unvan, vergi no). Numara taşıyan ilk kaydedildiğinde verilir (`IRS` + yıl + 9 hane) ve değişmez. Gönderilmiş belge değiştirilmez; cevapsız kalan gönderim "gönderiliyor" kalır, "Durumu sorgula" ile netleşir.
- Doğrudan gönderim: Uyumsoft (ayrı servis `DespatchIntegration`, aynı kullanıcı) ve Nilvera. EDM'nin e-İrsaliye servis tanımı bulunamadı; EDM'de ve bağlantısı olmayan entegratörlerde belge dosya olarak indirilir. **Belge Gelir İdaresi'nin şemasına karşı doğrulanmadı, hiçbir entegratörde gerçek hesapla denenmedi.** Gelen e-İrsaliye ve irsaliye yanıtı yok.

### Satış kanalları: pazaryeri ve e-ticaret (`channel/ChannelController`, Ayarlar > Satış kanalları, `/satislar/kanal`, bölüm `satis`)

- Kanal para, stok ve cari tutmaz: siparişi okur, satışı `SaleService.create` açar. Bağlantı `sales_channel` tablosundadır (gizli anahtar `Vault` ile şifreli, cevapta dönmez; bağlantıyı yalnız yönetici değiştirir). Kanal kataloğu `ChannelController.KINDS`; yeni kanal oraya ve `read()` içindeki seçime yazılır, kendi siparişini ortak `Order` biçimine çevirir (tutar KDV dahil birim fiyat).
- Şu an sekiz kanal: Trendyol, N11, Amazon (yeni sipariş arayüzü, 2026-01-01; eskisi Mart 2027'de kapanıyor), idefix, ikas, Shopify (resmî belgelerine göre), WooCommerce (REST v3) ve Hepsiburada (**resmî belgesi okunamadı, erişim kapalı; açık kaynak istemcilerden alınan adres ve alan adlarıyla yazıldı**). `PLANNED`: Pazarama (belgesi satıcı girişinin arkasında, açık değil), Ticimax (resmî PDF'inde alan adları var, servis sözleşmesinin ad alanları yok; bir Ticimax mağazasının servis adresiyle yazılır) ve IdeaSoft (belgesi okunamadı). **Hiçbiri gerçek hesapla denenmedi.** Belgede açık olmayan varsayımlar her kanalın yönteminin üstünde yazılıdır (N11 ve ikas'ta fiyatın KDV dahil olduğu, ikas'ta sayfalama biçimi, Trendyol'da sipariş tarihi alanı). Deneme için kanal adresleri ayardan değişir (`derli.trendyol-url`, `derli.n11-url`, `derli.hepsiburada-url`, `derli.ikas-url`).
- **Akış:** sipariş `channel_order`'a düşer (kanal + sipariş kimliği tekil; ikinci kez alınmaz). Bütün kalemleri ürünle eşleşiyorsa satış kendiliğinden açılır; eşleşmeyen bekler, kullanıcı ürünü bir kez seçer (`channel_item`), sonrası hatırlanır. Eşleşme: önce seçilmiş eşleme, sonra stok kodu kanalın ürün koduna ya da barkoduna eşit olan ürün. Kendiliğinden çevirmede hata (stok yetersiz gibi) siparişi bekletir, diğerlerini durdurmaz.
- **Müşteri:** kanal ayarı. `ONE` kanalın tek müşteri kartı (pazaryerinde parayı pazaryeri öder, alacak tek kartta doğru görünür; alıcının adı satışın notundadır), `EACH` alıcı başına kart (vergi numarası ya da e-postası aynı olan yeniden kullanılır).
- Kendiliğinden alma otomasyon kuralıdır: "Her sabah" + "Pazaryeri ve e-ticaret siparişlerini al" (`FETCH_ORDERS`); elle alma `/satislar/kanal`'daki düğmedir, ikisi aynı yoldur (`fetch`). Kayda bağlı olmayan işler `Automation.DAILY_ACTIONS` kümesindedir.
- Henüz yok: stok ve fiyatın kanala gönderilmesi, kanalda sonradan iptal edilen siparişin yansıması, kargo ve fatura bilgisinin kanala geri yazılması, günde birden sık alma, komisyon ve hakediş mutabakatı.

### Google İşletme Profili (`google/GoogleProfile`, Ayarlar > Google İşletme Profili, yalnız yönetici; V76)

- **İki katman.** (1) Yorum bağlantısı (`google_profile.review_url`): Google'a bağlanmadan çalışır; otomasyon iletilerindeki `{yorum}` yer tutucusu bununla dolar, hazır kurallar "Servis tamamlanınca / Fatura kesilince Google yorumu iste". Bağlantı girilmeden `{yorum}` geçen kural kaydedilmez. (2) Google hesabı bağlantısı (OAuth): yorumları alma ve cevaplama, gönderi (duyuru) atma ve silme, son 30 günün istatistiği ve arama sözleri, işletme bilgilerini görme (site ve açıklama güncellenir; telefon, adres ve saatler bilerek Google'ın kendi ekranına bırakıldı).
- **Kurulumda Google'ın onayladığı bir OAuth uygulaması gerekir** (`DERLI_GOOGLE_CLIENT_ID`, `DERLI_GOOGLE_CLIENT_SECRET`); yoksa bağlanma düğmesi çıkmaz. Başvuru adımları `docs/google-isletme-profili.md`. Onay kuruluma bir kez verilir; her firma kendi Google hesabıyla izin verir, firma başına tek profil seçilir. Anahtarlar `Vault` ile şifreli durur.
- **Dönüş adresi tektir:** Google'a yalnızca ana adres kaydedilir (`<ana adres>/api/public/google/callback`). O uç herkese açıktır ve yalnızca yönlendirir: `state` içindeki firma adından firmanın adresini kurar (ad yalnızca harf, rakam, tire; hedef her zaman kurulumun alan adı). Kodun anahtara çevrilmesi firmanın adresinde, oturumdaki `state` ile doğrulanarak yapılır.
- Yorumlar `google_review`'da durur (yorum kimliği tekil; yeniden alınca puan, metin ve cevap güncellenir). Kendiliğinden alma otomasyon kuralıdır ("Her sabah" + "Google yorumlarını al", `FETCH_REVIEWS`); kendiliğinden gelen her yeni yorum `yorum.geldi` olayını yayınlar (bildirim kuralı).
- Resmî belgelerine göre yazıldı, taklit sunucuyla sınandı; **Google onayı olmadan gerçek hesapla denenemez.** Henüz yok: fotoğraf yükleme, etkinlik ve kampanya türü gönderi, zamanlanmış gönderi, birden çok şube, anlık bildirim (Google bunu yalnızca Pub/Sub ile veriyor), soru-cevap.

### Derlip'e yaz: firmanın bize ulaşması (`tenant/SupportController`, `/yardim`, ana adreste `/firmalar/destek`; V77)

- Programı kullanan her kullanıcı hesap menüsünden "Derlip'e yaz" ile hata bildirir, soru sorar, istekte bulunur; bulunduğu sayfa ve tarayıcısı kendiliğinden eklenir. Bu, firmanın kendi müşterileri için olan Yardım masası uygulamasından ayrıdır.
- Kayıtlar **ana veritabanındadır** (`support_ticket`, `support_reply`): bütün firmaların talepleri ana adresin yöneticisine tek listede görünür (Firmalar > Destek talepleri), bildirim düşer, iletişim e-postası girilmişse e-posta gider. Cevap yazılınca yazana kendi firmasında bildirim (`tenants.inFirm`) ve e-postası varsa e-posta gider; firma yeniden yazarsa talep yeniden açılır.
- Görünürlük: kullanıcı yalnızca kendi yazdığını, firmanın yöneticisi firmasının bütün taleplerini görür; başka firmanın talebi 404'tür. Saatte 20 talep sınırı vardır. Tek firmalı kurulumda talepler aynı kurulumun yöneticisine düşer.
- Henüz yok: ekran görüntüsü ekleme, hatanın kendiliğinden yakalanıp gönderilmesi, yardım yazıları (sık sorulanlar) ve cevap süresi takibi.

### Banka bağlantısı neden yok

Hesap hareketlerini bankadan kendiliğinden almak herkese açık değildir: açık bankacılık (hesap bilgisi hizmeti) Merkez Bankası'ndan izin almış ödeme kuruluşlarına açıktır; bankaların kurumsal servisleri ise banka banka sözleşmeyle verilir. Derlip bunu kendisi yapamaz; yolu, izinli bir aracı kuruluşla anlaşıp onun servisine bağlanmaktır (karar ve sözleşme kullanıcıda). O zamana kadar ekstre yapıştırılır.

## 16. Kurumsal güvence: iki adımlı giriş, denetim kaydı, veri dışa aktarımı, durum sayfası, sözleşme metinleri (29 Aralık 2026, V78)

Kurumsal alıcının sorduğu soruların programdaki karşılığıdır. Sunumda kullanılan belge `docs/brosur/derlip-guvenlik-ve-guvence.pdf` (`guvence.py` üretir); bu bölümde bir şey değişince o belge de güncellenir. Belgede yalnızca programda gerçekten olan "Var" yazılır.

### İki adımlı giriş (`security/TwoFactor`, hesap menüsü > İki adımlı giriş; Ayarlar > Güvenlik ve veriler)

- Yöntem: telefondaki doğrulama uygulamasının ürettiği altı haneli kod (herkese açık standart; 30 saniyelik adım). SMS ve e-posta kullanılmaz, bu yüzden firmanın e-posta hesabı olmasa da çalışır ve dışarıya hiçbir şey gitmez.
- Kullanıcı kendi hesabında açar: kare kod okutulur, uygulamanın ilk kodu yazılınca açılır, on yedek kod bir kez gösterilir. Anahtar `Vault` ile şifreli, yedek kodların özeti saklanır. Kabul edilen kod bir daha geçmez (`totp_step`).
- Giriş: şifre doğruysa ve hesapta açıksa sunucu 428 döner, giriş formu aynı ekranda kodu sorar. Hatalı kod hatalı şifre gibi sayılır (deneme sınırı) ve denetim kaydına yazılır.
- Firma herkes için zorunlu tutabilir (`app_settings.two_factor_required`; zorunlu tutan yönetici önce kendisi açmış olmalıdır). Kurmamış kullanıcı girişten sonra oturumdaki işaretle (`TwoFactor.PENDING`) yalnızca `/api/auth/**` uçlarına erişir, ekranda yalnızca kurulum çıkar. İşaret girişte konur: zorunluluk açıldığı anda açık olan oturumlar bir sonraki girişe kadar etkilenmez.
- Telefonunu kaybeden yedek kodla girer; yoksa yönetici Ayarlar > Kullanıcılar'da sıfırlar.
- **Anahtarla çalışan dış bağlantılar (API, MCP) bu adımdan geçmez**; onların güvenliği anahtarın kendisi ve yetkisidir. Yapay zekâ aracının OAuth onayı oturumla yapıldığı için iki adımdan geçer.

### Denetim kaydı (`security/Audit`, Ayarlar > Güvenlik ve veriler > Denetim kaydı, yalnız yönetici)

- `audit_event`: giriş, hatalı giriş, çıkış, şifre ve iki adımlı giriş değişiklikleri, veri indirme (`Audit.log` ile elle) ve **yöneticiye özel uçlardaki her değişiklik** (istek bitince kendiliğinden; `Audit.AREAS` adres listesi). Bağlantı adresi (IP) de yazılır.
- **Kural: yeni bir yönetim bölümü (yalnız yöneticinin değiştirdiği ayar ucu) yazılınca adresi `Audit.AREAS`'a eklenir.** Var olan bir adresin altına eklenen uç ayrıca kod istemez. Güvenlikle ilgili yeni bir adım (yeni bir giriş yolu, anahtar üretme) `audit.log` çağırır.
- İkinci sekme kayıtların kendi geçmişidir (`activity`, `ticket_event`, `task_event` tek listede). Yeni kayıt türünün adı `Audit.NAMES`'e eklenir; eklenmezse "Kayıt" diye görünür.
- Kayıt ekrandan silinmez ve değiştirilmez; listeler Excel'e aktarılır. Saklama süresi yok (silme işi yazılmadı).

### Veri dışa aktarımı (`settings/DataExport`, Ayarlar > Güvenlik ve veriler > Verilerimi indir, yalnız yönetici)

- Tek ZIP: `tablolar/` altında her tablo bir çizelge dosyası (noktalı virgülle ayrılmış, UTF-8), `dosyalar/` altında eklenen dosyalar, `OKUBENI.txt`.
- **KURAL (kullanıcı, 29 Aralık 2026: "her yeni geliştirmede kontrol edilmeli, eksik bir dışa aktarım söz konusu olmamalı"): tablo listesi koddan değil veritabanının kendisinden okunur.** Yeni tablo ve sütun hiçbir şey yazmadan dosyaya girer. Dışarıda kalanlar yalnızca `DataExport.SKIPPED` (firmanın verisi olmayan teknik tablolar) ve `DataExport.secret` (şifre, anahtar, bağlantı sırrı; `bytea` olan her sütun) ile belirlenir.
- **Test bunu korur (`SecurityExtrasTests.butunVeriTekDosyadaIner`):** veritabanındaki her tablonun dosyada olduğunu ve dışarıda bırakılanların beklenen listeyle birebir aynı olduğunu denetler. Yeni bir sütun kendiliğinden gizli sayılırsa test kırılır: gerçekten sırsa listeye eklenir, değilse sütunun adı değiştirilir.
- **Yeni bir özellik veriyi firmanın veritabanı dışında tutuyorsa (dosya, ana veritabanı, başka bir hizmet) dışa aktarıma elle eklenir** (`DataExport.outside`; şu an: firmanın "Derlip'e yaz" talepleri). Her yeni işte sorulacak soru budur.
- Deneme süresi bitmiş (yalnız okunur) firma da indirebilir. İndirme denetim kaydına yazılır.

### Durum sayfası (`tenant/StatusController`, herkese açık `/durum`; duyurular Firmalar > Durum duyuruları)

- Dakikada bir işaret (`uptime_day` sayacı, ana veritabanı): program ya da veritabanı çalışmıyorsa işaret atılamaz. Günlük oran = atılan işaret / beklenen dakika; son 90 gün gösterilir. Ölçüm ilk işaretle başlar, öncesi "kayıt yok"tur.
- Duyurular (`status_notice`: kesinti, planlı bakım, duyuru) ana adresin yöneticisince yazılır; süren kesinti "Giderildi" ile kapatılır.
- **Sınır:** sayfa programın içindedir; program tümüyle kapalıyken sayfa da açılmaz. Kesinti anında haber veren şey sunucudaki izleme uyarılarıdır. Dışarıda barınan ayrı bir durum sayfası yoktur.

### Sözleşme metinleri (`docs/hukuki/`, Firmalar > Tanıtım sayfası bilgileri)

- Dört metin: kullanım koşulları (`/kosullar`), aydınlatma metni (`/kvkk`), veri işleme sözleşmesi (`/veri-isleme`), hizmet taahhüdü (`/hizmet-taahhudu`). Taslakları `docs/hukuki/`'dedir; ana veritabanındaki alan (`app_settings.terms_text, privacy_text, dpa_text, sla_text`) boşken sayfa yayımlanmaz.
- **Taslaklar hukukçu görmeden yayımlanmaz.** Hizmet taahhüdündeki rakamlar öneridir; arkasında durulamayan söz (sunucu dışı yedek, denenmiş geri yükleme) yayımlanmaz. Ayrıntı `docs/hukuki/OKUBENI.md`.

## 17. İnsan kaynakları ekleri, bağlantısız satış noktası, üretim adımları, depo işleri (29 Aralık 2026, V79)

Kullanıcı isteği: "bordro değil de bordro için ihtiyaç duyulanları yaz, muhasebeci için; çalışma planı (kim ofiste, kim uzaktan), işe alım, performans, çevrimdışı satış noktası, üretim ve depo ekranlarını da yap". Hepsi önceki kurala uyar: yeni parça para, stok ve cari tutmaz.

### Bordro verileri (`staff/PayrollController`, `/bordro`, izin `ik.bordro`)

**Program bordro yapmaz** (ücret, SGK primi, vergi hesaplanmaz; bordroyu mali müşavir kendi programında yapar). Program müşavirin her ay sorduğunu hazır verir: çalışan başına SGK gün önerisi, gelmediği gün, ücretsiz izin, izinler (türüne göre), dört ayrı fazla çalışma saati, fazla mesainin karşılığı (ücret mi izin mi), o ayın ek ödemesi ve kesintisi, ücret ve kimlik bilgisi. **Gün ve saat ikinci kez hesaplanmaz:** hepsi puantajdan (`StaffController.month`) gelir; izin günleri onaylı izinlerden İş Kanunu sayımıyla (pazar ve resmî tatil sayılmaz) o aya düşen kısım olarak çıkar.
- **Çalışanın bordro bilgisi** çalışan formunda değil ayrı formdadır (kimlik numarası, SGK sicil, IBAN, ücret net ya da brüt; `person.national_id, sgk_no, iban, salary, salary_kind`): ücreti yalnızca `ik.bordro` izni olan görür ve yazar. Değişiklik denetim kaydına yazılır.
- **Ek ödeme ve kesinti** (`payroll_item`): o ay için prim, yardım, avans, kesinti. Türü tanım listesidir (`PAY_ITEM`, davranış `EARN` ek ödeme, `CUT` kesinti). **Bir hesaba yazılmaz**, kasa ve cariye dokunmaz; yalnızca müşavire giden dosyada yer alır. Avansın parası Finans'tan ayrıca çıkar.
- **Dosya** (`GET /api/staff/payroll/{ay}/file`): dört liste ve okuma notu tek arşivde (özet, izinler, ek ödeme ve kesintiler, gün gün puantaj). İndirme denetim kaydına yazılır. Eksikler (çıkışı yapılmamış gün, kapatılmamış ay, yazılmamış kimlik numarası ve ücret) ekranda ve dosyada satırın yanında görünür; indirmeyi engellemez.
- Yapay zekâ aracı ve dış API olarak **açılmadı** (ücret ve kimlik bilgisi); yalnızca ekranı kip 1'e tanıtıldı.

### Çalışma planı (`staff/PlaceController`, `/calisma-plani`)

Kim hangi gün nerede çalışıyor. Yerler tanım listesidir (`WORK_PLACE`; hazır: Ofis, Uzaktan, Sahada). Çalışanın **haftalık düzeni** vardır (`person_place_default`); belli bir gün için yazılan kayıt (`work_place_plan`) düzeni ezer, silinince düzene dönülür. Çalışılmayan gün (hafta sonu, resmî tatil) ve onaylı izin planda kendiliğinden görünür, o güne düzen uygulanmaz. **Herkes herkesi görür** (amaç kimin nerede olduğunun bilinmesidir); çalışan yalnızca kendi gününü, `ik.hepsi` izni olan herkesinkini değiştirir. Plan bilgidir: puantajı, izni, mesaiyi etkilemez. Ana ekranda ve Mesaim sayfasında "Bugün kim nerede" kutusu vardır.

### İşe alım (`recruit/RecruitController`, uygulama `isealim`, `/ise-alim`)

Pozisyon (`job_opening`) ve aday (`candidate`). **Aşamalar tanım listesidir** (`RECRUIT_STAGE`); durum sabittir: açık, işe alındı, elendi. "İşe al" adaydan çalışan kartı açar (ad, telefon, e-posta, görev, bölüm, giriş günü); ücret ve özlük kartta tamamlanır, işe alım geri alınmaz. **Herkese açık başvuru formu** pozisyon başına açılır (`/basvuru/<anahtar>`, uçlar `/api/public/recruit/**`): aday giriş yapmadan başvurur, onay kutusunu işaretlemeden form gönderilmez ve onayın zamanı saklanır (`consent_at`); gizli alan, saatlik sınır ve aynı e-postayla 30 günde tek başvuru kuralı vardır. Formda gösterilen bilgilendirme yazısını firma yazar (`app_settings.recruit_notice`, Ayarlar > İşe alım); o yazı firmanın kendi metnidir. Pozisyon kapanınca form da kapanır. Elenen adayın kaydı kendiliğinden silinmez; "Adayı sil" kaydı, notları, dosyaları ve geçmişi siler. Adaya dosya (özgeçmiş) eklenir.

### Performans (`review/ReviewController`, uygulama `performans`, `/performans`)

Dönem (`review_cycle`) açılınca her etkin çalışana bir değerlendirme (`review`) doğar; **değerlendiren çalışanın amiridir** (bölüm yöneticisi; kendisiyse üst bölümün yöneticisi), yoksa dönemi açan. Değerlendiren hedef yazar (ağırlıklı), dönem sonunda hedeflere ve ölçütlere (tanım listesi `PERF_CRITERION`) 1-5 puan verir; çalışan hedeflerinin sonucunu ve kendi değerlendirmesini yazar, puan veremez. "Tamamla ve paylaş" puanı hesaplar: hedef puanı (ağırlıklı ortalama) x hedef payı + ölçüt puanı (ortalama) x kalan; biri yoksa diğeri. **Kim ne görür:** `performans.hepsi` izni olan hepsini; değerlendiren kendi değerlendirdiklerini; çalışan yalnızca kendisininkini ve **puanı ancak paylaşılınca** (izni olsa da kendi paylaşılmamış puanını görmez). Değerlendirmenin not paneli değerlendirenindir, çalışan görmez. Puan ücrete, izne ya da başka bir kayda bağlanmaz. Araç ve dış API olarak açılmadı.

### Bağlantısız satış noktası (`pages/posOffline.ts`, `public/sw.js`)

Satış noktası internet kesilince de satar. Üç parça:
- **Listeler cihazda saklanır:** ürün, müşteri, tanım (ödeme yöntemi) ve perakende müşteri bilgisi her başarılı açılışta tarayıcıda saklanır, bağlantı yokken oradan okunur. Fiyat listesi saklanmaz; bağlantısız satışta ürünün kendi fiyatı gelir.
- **Bekleyen satış:** istek sunucuya ulaşmazsa satış cihazda bekler (kuyruk), bağlantı gelince, sayfa açılınca ve yarım dakikada bir gönderilir. Her satışın cihazda üretilmiş anahtarı vardır (`pos_sale.client_key`, tekil): **aynı satış iki kez gelse de bir kez yazılır**, ikincisine ilkinin sonucu döner. Satış cihazda yapıldığı güne yazılır (`soldAt`; 30 günden eski ya da ileri saat bugüne). Sunucunun reddettiği bekleyen satış (stok yok gibi) nedeniyle listede kalır; kullanıcı düzeltir ya da siler.
- **Bağlantı yokken fatura kesilmez** (fatura numarasını sunucu verir): bekleyen satış cari satıştır, faturası sonra satışın sayfasından kesilir. Kasa sayımı bağlantı yokken görünmez.
- **Programın açılması:** servis çalışanı (`sw.js`) sayfayı her zaman önce ağdan ister; ağ yoksa son açılan sayfayı verir. Derlenen dosyalar ve simgeler bir kez indirilir; `/api` istekleri oradan geçmez. Son giren kullanıcının bilgisi (şifre ya da oturum anahtarı değil) cihazda saklanır ki bağlantısız açılışta giriş ekranı yerine program gelsin; oturum düşmüşse (401) silinir. Bağlantısızken yalnızca satış noktası çalışır, diğer ekranlar "sunucuya ulaşılamadı" der.
- **Güvenlik notu:** cihazda duran ürün ve müşteri adı listesi ile bekleyen satışlar o tarayıcıyı kullanan herkese açıktır; ortak cihazda bilinmelidir. Tarayıcı verisi silinirse bekleyen satış kaybolur (ekranda uyarısı yazar).

### Üretim: adım, iş istasyonu, süre, fire (`production/ProductionController`)

- **İş istasyonu** (`work_center`): adımın yapıldığı yer; saat ücreti isteğe bağlıdır. **Reçetenin adımları** (`bom_step`: ad, istasyon, reçetenin çıktısı için dakika) isteğe bağlıdır; emir açılınca adımlar emre kopyalanır (`production_step`, planlanan süre adetle çarpılır). Adımsız reçeteyle de üretim yapılır.
- **Atölye ekranı** (`/uretim/atolye`): açık emirlerin bitmemiş adımları, istasyona göre. "Başla" saati çalıştırır, "Duraklat" durdurur, "Bitir" kapatır; ilk adım başlayınca emir üretime girer. Önceki adımı bitmemiş adım "sırası gelmedi" görünür ama engellenmez. Emir tamamlanınca açık adımlar da kapanır.
- **İşçilik bilgidir:** süre x istasyonun saat ücreti emrin sayfasında gösterilir, **stok maliyetine girmez** (maliyete girmesi istenen genel gider reçetedeki birim ek maliyete yazılır; iki kez saymamak için).
- **Fire ve gerçek tüketim:** tamamlarken sağlam adet, fire (bozuk çıkan) ve istenirse malzeme malzeme gerçekte kullanılan miktar yazılır. Fire kadar malzeme de harcanmış sayılır ve **maliyeti sağlam ürünlere dağılır** (birim maliyet = harcanan malzeme / sağlam adet + ek maliyet). Fire stoğa girmez.
- **Pano** (`/uretim?g=pano`): bekleyen, üretimde, son yedi günde tamamlanan; kartta malzemenin hazır olup olmadığı ve adımların ilerlemesi. **Eksik malzemeler** (`/uretim/eksik`): açık emirlerin toplam ihtiyacı stokla karşılaştırılır, verilmiş siparişteki (yoldaki) miktar ayrıca gösterilir. Reçetede "eldeki malzemeyle kaç adet üretilebilir" yazar.

### Depo işleri (`stock/WarehouseController`, `/depo`)

Depocunun güne bakacağı ekran. **Kendi kaydı yoktur, stok yazmaz;** mal kabulünde stoğa girişi alış faturası, sevkte teslimi irsaliye yazar (kurgu değişmedi).
- **Bekleyen mal kabulü:** verilmiş ve kısmen gelmiş satınalma siparişleri (Satınalma açıksa ve kullanıcı görebiliyorsa). **Barkodla mal kabulü** (`/depo/kabul/<sipariş>`): okutulan her kod o ürünün sayısını bir artırır, siparişle fark ekranda görünür; "Alış faturasını aç" sayılan miktarlarla dolu alış formunu açar (`/alislar/yeni?siparis=..&sayilan=satır:miktar,...`).
- **Sevk bekleyen satışlar** (yalnızca `sevk` ek özelliği açıkken): son 90 günün onaylı ve tamamlanmış satışlarında, stoğu tutulan ürünün irsaliyeyle teslim edilmemiş kalanı. Satış noktası satışı (elden teslim) ve başka bir uygulamanın açtığı satış (servis, abonelik, kiralama) sevk beklemez. **Toplama listesi** (`/depo/toplama?ids=`): seçilen satışların ürünleri raf sırasıyla tek listede; okutulan ya da dokunulan ürün "toplandı" olur, hepsi toplanınca her satış için irsaliye kesilir. İrsaliye kesmek Satış bölümünde "düzenler" yetkisi ister (depocunun rolünde açılır).
- **Hareketsiz stok** (`/depo/hareketsiz`): stokta duran ama seçilen süredir (varsayılan 90 gün) hiç çıkışı olmayan ürünler, değeri büyük olan önce; bu sürede ilk kez giren ürün sayılmaz.

## 18. Henüz olmayanlar

- Üretimde çok seviyeli reçetenin tek emirde açılması; iş istasyonunun kapasitesi ve takvimi (adım sırası vardır, saat planı yoktur). Depoda çıkışın depo seçilerek yapılması (kullanıcının deposu kuralı var). Seri numarasının satışta zorunlu tutulması. Portalda çevrim içi ödeme. Otomasyonda bir kurala birden çok eylem ve koşul birleştirme. Banka hesabına doğrudan bağlanma (ekstre yapıştırılır). Kayıtlı raporu ana ekrana kutu olarak koyma.

- Ücretli modüllerin hangileri olacağı (karar bekliyor).
- Bir satırı birden çok bütçeye bölmek; bütçe aşımını engelleme seçeneği.
- Avans ve fazla mesai talep türleri; talebe tanımlı alan bağlamak.
- Aynı ziyaretteki birkaç servis kaydını tek satışta ve tek faturada toplamak.
- Yardım masasında e-postadan talep açma; fırsatta takvimli hatırlatma; kiralamada aynı kayıtta birden çok ürün.
- Kayıt düzeyinde daha ince yetki (yalnız kendi şubesinin müşterisi, yalnız kendi açtığı satış gibi) yoktur. Alan düzeyinde gizleme yalnızca bakiye (`musteri.cari`) ve maliyet (`stok.maliyet`) içindir.
- Tek firmalı (on-prem) kurulumda sektör paketiyle başlatma; EBYS yapılmayacak.
- Kurumsal güvencede eksikler: yedeğin sunucu dışına kopyası ve geri yüklemenin denenmesi; verinin Türkiye'de barınması (sunucu Almanya'da); denetim kaydında saklama süresi; dışarıda barınan durum sayfası; uygulama içinde planlı bakım şeridi; iki adımlı girişte güvenilen cihaz ("bu cihazda 30 gün sorma"); tek oturum açma (SSO).
- İnsan kaynaklarında: bordronun kendisi (ücret, SGK primi, vergi hesabı; kullanıcı kararı 29 Aralık 2026: bordro değil, bordro için gereken bilgi verilir). İşe alımda görüşme takvimi ve adaya e-posta; performansta 360 derece değerlendirme ve puanın ücrete bağlanması; çalışma planında masa ve oda ayırma.
- Satış noktasında bağlantı yokken fatura kesme ve kasa sayımı; bekleyen satışın başka cihazdan görülmesi. Depoda raf adresinin göz düzeyinde (koridor, raf, göz) tutulması, toplamada kısmi miktar, mal kabulünde seri ve parti okutma.
- Firmaya özel logo; deneme bitmeden hatırlatma e-postası; kartla ödeme; kayıt formunda hız sınırından öte robot koruması; alış faturasını fotoğraftan okuma.
