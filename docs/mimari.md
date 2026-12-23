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
| `talep` | Talep ve onay | yok | Talep açma, onay zinciri |

Kurallar:

- **Bağımlılık tek yönlüdür.** Sektör modülü (servis) çekirdek modülü (satış) çağırır; tersi olmaz. Çekirdek, sektörün kaydını yalnızca "kaynak" olarak saklar, anlamını bilmez. Geri haber olayla gelir (`InvoiceCancelled`, `RequestController.Decided`).
- **Yeni modül kataloğa ihtiyaçlarıyla yazılır.** Bağımlılık kuralı başka hiçbir yere yazılmaz. Modülün uçları aynı sınıftaki `NEEDS` listesine eklenir; kapalı modülün uçları sunucuda da çalışmaz.
- **Ürün ve hizmet listesi ayrı modül değildir** (`ANY` listesi): satış, satınalma, servis ya da stoktan biri açıksa vardır. Stok modülü yalnızca takibi açar.
- **Modüller arası alan (köprü):** bir modülün kaydı başka modülün ekranında yalnızca iki modül de açıkken görünür ve kabul edilir. Ekranda `me.modules.includes(...)`, sunucuda `modules.has(...)`. Örnekler: satışta sözleşme seçimi (servis açıksa), alış satırında proje (proje açıksa), talepte bütçe (satınalma açıksa), izin talebinin onay zinciri (talep açıksa).
- Kapatmak veri silmez; modül yeniden açılınca kaldığı yerden sürer.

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

## 8. Baştan sona bir örnek: fuar

1. Satınalma > Bütçeler'de "2027 Fuarı" açılır: 200.000 ₺, bütçe sahibi pazarlama müdürü.
2. Pazarlamadan bir çalışan Talepler'de "Fuar için stant, 40.000 ₺" ister; bütçe olarak 2027 Fuarı'nı, "nereye gidecek" olarak birimin kullanımını seçer.
3. Talep önce amirine, sonra bütçe sahibine gider. Onay formunda "bütçede 200.000 ₺ var, onaylanırsa 160.000 ₺ kalır" görünür.
4. Onaylanınca 40.000 ₺ bütçede "bekleyen" olur; ofise "alınmayı bekliyor" bildirimi gider.
5. Ofis talepten "Alış gir" der; form talepten dolar. Fatura 38.000 ₺ geldiyse harcanan 38.000 ₺ olur, bekleyen sıfırlanır, kalan 162.000 ₺ olur. Talep "alındı" olarak kapanır.
6. Aynı fuar için alınan iki dizüstü bilgisayar "demirbaş" satırıyla girilir: bütçeden düşer, iki demirbaş kaydı açılır, çalışanlara zimmetlenir. Fuarda dağıtılacak kalemler "stoğa" alınırsa stok artar.

## 9. Henüz olmayanlar

- Ücretli modüllerin hangileri olacağı (karar bekliyor).
- Bir satırı birden çok bütçeye bölmek; bütçe aşımını engelleme seçeneği.
- Masraf, avans ve fazla mesai talep türleri; talebe tanımlı alan bağlamak.
- Aynı ziyaretteki birkaç servis kaydını tek satışta ve tek faturada toplamak.
- Kiralama, bakım anlaşması gibi yeni sektör modülleri: aynı kalıpla (kataloğa ihtiyaçlarıyla yazılır, parasını satışa bırakır).
- Tek firmalı (on-prem) kurulumda sektör paketiyle başlatma; EBYS yapılmayacak.
