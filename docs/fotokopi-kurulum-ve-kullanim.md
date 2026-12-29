# Derlip: kurulum ve kullanım kılavuzu

Bu kılavuz Derlip'i kullanan firmalar içindir. Üç bölümdür:

- **1. Kurulum:** yalnızca programı kendi bilgisayarına kuran firmalar içindir. Derlip'i internetten, size verilen adresten (örneğin `firmaniz.derlip.com`) kullanıyorsanız bu bölümü atlayın; kurulum, yedek ve güncelleme bizim işimizdir.
- **2. İlk ayarlar:** yöneticinin bir kez yapacakları.
- **3. Günlük kullanım:** uygulama uygulama, ne nerede yapılır.

Örnekler fotokopi ve yazıcı servisi yapan bir firmadan verilmiştir; ticaret, üretim ya da proje işi yapan firmada adımlar aynıdır, yalnızca açık uygulamalar değişir. Kılavuzda anlatılan bir uygulama sizde görünmüyorsa ya açık değildir (yönetici **Mağaza**'dan açar) ya da rolünüzde yetkisi yoktur.

---

## 1. Kurulum (yalnızca kendi bilgisayarına kuranlar için)

Paket boş gelir: içinde örnek müşteri, ürün ya da kayıt yoktur. İlk çalıştırmada yalnızca bir yönetici hesabı oluşur.

### 1.1 Gerekenler

| Gereken | Neden |
|---|---|
| Windows 10 ya da 11 yüklü, gün boyu açık kalan bir bilgisayar | Program bu bilgisayarda çalışır, diğerleri tarayıcıdan bağlanır |
| Java 21 | Programı çalıştırır. Ücretsiz: adoptium.net adresinden "Temurin 21" |
| Docker Desktop | Veritabanını çalıştırır. Kurulduktan sonra açık olmalı |
| En az 4 GB boş bellek, 10 GB boş disk | |

### 1.2 Paketin içindekiler

| Dosya | Ne işe yarar |
|---|---|
| `derli.jar` | Programın kendisi |
| `ayarlar.bat` | Kurulum ayarları. Bir kez düzenlenir |
| `baslat.bat` | Programı başlatır |
| `yedekle.bat` | Yedek alır |
| `docker-compose.yml` | Veritabanı tanımı. Dokunmayın |

### 1.3 Adımlar

1. Klasörü kalıcı bir yere kopyalayın, örneğin `C:\Derlip`. Masaüstünde ya da İndirilenler'de bırakmayın.
2. `ayarlar.bat` dosyasına sağ tıklayıp **Düzenle** deyin. `DERLI_DB_PASSWORD=BURAYA-SIFRE-YAZIN` satırındaki yazıyı kendi belirlediğiniz bir şifreyle değiştirin: en az 12 harf ve rakam, boşluk ve özel işaret olmasın. Kaydedin. **Bu şifreyi ilk çalıştırmadan sonra değiştirmeyin.**
3. Docker Desktop'ı açın, alttaki simge yeşil olana kadar bekleyin.
4. `baslat.bat` dosyasına çift tıklayın. İlk seferde veritabanı indirileceği için birkaç dakika sürebilir. Açılan siyah pencere **kapatılmamalı**: pencere açık kaldığı sürece program çalışır.
5. Tarayıcıda `http://localhost:8095` adresini açın.

### 1.4 İlk giriş

1. Klasördeki `derli.log` dosyasını Not Defteri ile açın. `İlk yönetici oluşturuldu` yazan satırı bulun; kullanıcı adı `admin`, şifre o satırda yazar.
2. Bu bilgilerle girin.
3. Hemen sağ üstteki baş harflere tıklayıp **Şifre değiştir** deyin ve kendi şifrenizi belirleyin. Sonra `derli.log` dosyasındaki o satırın bir anlamı kalmaz.

### 1.5 Diğer bilgisayar ve telefonlardan bağlanma

Program yalnızca kurulduğu bilgisayarda çalışır; diğerleri aynı ağdan tarayıcıyla bağlanır.

1. Kurulum bilgisayarında Başlat menüsüne `cmd` yazıp açın, `ipconfig` yazın. "IPv4 Adresi" satırındaki sayıyı not edin, örneğin `192.168.1.40`.
2. Diğer bilgisayarda ya da telefonda tarayıcıya `http://192.168.1.40:8095` yazın.
3. Bağlanmıyorsa Windows Güvenlik Duvarı Java'yı engelliyor olabilir; ilk çalıştırmada çıkan soruda **Erişime izin ver** denmelidir.

Bu bağlantı yalnızca firmanın kendi ağında (aynı modem) çalışır. Dışarıdan, örneğin sahadaki teknisyenin mobil internetinden bağlanmak ayrı bir kurulum ister (alan adı ve HTTPS). Onu yapmadan programı internete açmayın.

### 1.6 Bilgisayar yeniden başlayınca

Docker Desktop'ı açın, sonra `baslat.bat` dosyasına çift tıklayın. Veriler yerinde durur.

### 1.7 Yedekleme

`yedekle.bat` dosyasına çift tıklayın. `yedek` klasöründe o günün tarihini taşıyan bir veritabanı dosyası ve yüklenen dosyaların kopyası oluşur. Bu klasörü haftada en az bir kez başka bir diske ya da buluta kopyalayın. Aynı bilgisayarda duran yedek, disk bozulursa işe yaramaz.

Ayrıca klasördeki `veri\dosyalar\.jira-anahtar` dosyası e-posta şifresini çözen anahtardır; yedekle birlikte saklanır, başkasına verilmez.

---

## 2. İlk ayarlar

Sol üstteki kutucuğa tıklayınca ana ekran açılır. Ayarlar ve Mağaza yalnızca yöneticiye görünür. Aşağıdakileri sırayla yapın.

**Önce Mağaza: hangi uygulamaları kullanacaksınız?** Ana ekrandaki **Mağaza**'da üç sekme vardır:

- **Uygulamalarım:** uygulamaları açıp kapatırsınız. Bir uygulamayı açınca ihtiyaç duyduğu uygulama da açılır (örneğin Teknik servis, Satış'ı ister). Kapatmak veriyi silmez; yeniden açınca kayıtlar yerindedir. Aynı sekmenin altındaki **Ek özellikler** küçük eklerdir: Fiyat listeleri, Sevk irsaliyesi, Depolar, Seri ve parti takibi.
- **Bütün uygulamalar:** neyin ne işe yaradığını anlatan katalog.
- **Sektör paketleri:** işinize uygun uygulamaları ve hazır listeleri (iş türleri, gider türleri gibi) tek seferde getirir. Var olan tanımlarınıza dokunmaz.

Sonrakilerin hepsi **Ayarlar** uygulamasındadır.

1. **Genel:** firma adı, adres, vergi dairesi ve numarası, telefon. Bu bilgiler fişlerin ve faturaların üstüne basılır.
2. **Roller ve yetkiler:** kullanıcı açmadan önce rolleri hazırlayın. Hazır gelen tek rol **Yönetici**dir (her şeyi görür, ayarları ve kullanıcıları yönetir). Diğer herkes için rol siz açarsınız:
   - **Yeni rol**'de bir **şablon** seçin (Ofis çalışanı, Teknisyen, Satış temsilcisi, Kasiyer, Depo sorumlusu, Ön muhasebe, Mali müşavir gibi; yalnızca açık uygulamalarınıza uyanlar çıkar). Şablon formu doldurur, siz düzeltirsiniz.
   - Her uygulama için düzey seçilir: **Görmez, Görür, Düzenler, Siler**.
   - Uygulamanın altında **özel izinler** açılır: tahsilat girer, fatura keser, müşterinin borcunu görür, ürünün maliyetini görür, bütün servis kayıtlarını görür (kapalıysa yalnız kendine atananı), ücretleri ve bordro verilerini görür gibi.
   - Yetkisi olmayan kişi o düğmeyi, sütunu ya da menüyü hiç görmez.
3. **Kullanıcılar:** her çalışan için bir kullanıcı açın ve rolünü seçin; rolsüz kullanıcı açılmaz. E-posta adresini de yazın: "Şifremi unuttum" bağlantısı o adrese gider.
4. **Teknik servis, Stok, Satış ve finans, Müşteriler ve diğer uygulamaların ayarları:** servis türleri, ürün türleri, ödeme yöntemleri, müşteri türleri, müşteri edinme şekilleri, izin türleri, çalışma yerleri gibi listeler. **Hazır gelenler yalnızca başlangıçtır:** hepsine yenisini ekler, adını değiştirir, sırasını belirler, kullanmadığınızı pasife alırsınız. Açık olan her uygulamanın kendi ayar bölümü vardır; uygulamanın üst menüsündeki son madde de oraya götürür.
   - **Ek bilgi alanları:** servis kaydına, sözleşmeye, müşteriye, işe kendi alanlarınızı ekleyebilirsiniz (örneğin "Bakım sıklığı"). Alan, kaydın sayfasındaki "Ek bilgiler" kutusunda doldurulur; listede sütun ve süzgeç olarak da kullanılır.
   - **Satış ve finans → Geçerli KDV oranları:** ürün ve satış formlarında KDV oranı bu listeden seçilir (hazır gelen: 0, 1, 10, 20). Örneğin kâğıt %10, diğer ürünler %20 ise oran ürün kartında seçilir; satış satırında gerekirse değiştirilir.
   - **Satış ve finans → KDV tevkifat kodları:** GİB'in kodları hazır gelir. Yeni kod ekleyebilir, oranı güncelleyebilir, kullanmadığınızı pasife alabilirsiniz. Oran değişikliği kesilmiş faturaları etkilemez.
5. **E-posta:** faturayı ve teklifi müşteriye programdan göndermek için giden sunucu bilgileri. Bilgileri e-posta sağlayıcınız verir. Gmail ve Outlook'ta normal şifre değil "uygulama şifresi" gerekir. Kaydettikten sonra **Dene** ile kendinize deneme iletisi gönderin.
6. **Excel'den aktarım:** elinizdeki müşteri, ürün ve cihaz listelerini toplu ekleyin. Sıra önemlidir: **önce müşteriler, sonra ürünler, en son cihazlar** (cihaz müşteriye bağlanır).
   - Excel'de başlık satırıyla birlikte hücreleri seçin, kopyalayın, ekrandaki kutuya yapıştırın.
   - Tanınan başlıklar ekranda yazar. Sütun sırası önemli değildir.
   - Hatalı satır atlanır, nedeni satır numarasıyla gösterilir; düzeltip yalnızca o satırları yeniden yapıştırabilirsiniz.
   - Müşteri listesinde "Firma grubu" sütunu varsa aynı adı taşıyan firmalar bir grupta toplanır. Cihaz listesinde "Nereden" sütununa "bizden satın aldı", "kiralık" ya da "başka yerden" yazılabilir; "Müşteri şubesi" sütunu için şubenin önce müşteri kartında tanımlı olması gerekir.

---

## 3. Günlük kullanım

### 3.1 Servis kaydı

**Teknik servis → Kayıtlar → Yeni servis kaydı.** Müşteriyi ve cihazı seçin, şikâyeti yazın. "Nerede yapılacak?" sorusunun üç cevabı vardır:

| Seçim | Ne zaman |
|---|---|
| Yerinde | Teknisyen müşterinin adresine gider |
| Müşteri getirdi | Müşteri cihazı dükkâna bırakır. Cihaz listede yoksa adını elle yazarsınız |
| Biz alacağız | Cihaz adresten alınıp atölyede yapılır |

Kayıt açıldıktan sonra kaydın sayfasında:

- **Teknisyen** atanır.
- **Parça ekle:** kullanılan parça seçilir; stoktan kendiliğinden düşer.
- **Süre ekle:** harcanan işçilik süresi yazılır.
- **Sayaç oku:** cihazın sayacı girilir (sözleşmeli cihazlarda faturaya esas olur).
- **Kaydı tamamla:** iş bitince yapılanlar yazılıp kayıt kapatılır.

### 3.2 Atölye

**Teknik servis → Atölye** iki görünümlüdür. "Cihaz nerede" bizdeki ve yoldaki bütün cihazları gösterir: gelecek, sırada, teklif onayı bekleyen, onarımda, dış serviste, teslime hazır. "Aşamaya göre" atölyedeki açık işleri firmanın kendi aşamalarına göre dizer; kartı sürükleyip başka aşamaya bırakırsınız. Aşamaları **Ayarlar → Teknik servis → Atölye aşamaları** listesinden tanımlarsınız.

### 3.3 Fiş ve müşteri imzası

Servis kaydının sayfasından açılır: yerinde yapılan işte **Servis formu**, dükkâna bırakılan cihazda **Kabul fişi**, teslim edilirken **Teslim fişi**. **Yazdır** ile basılır.

**İmza al** düğmesiyle müşteri telefonda ya da tablette parmağıyla imza atar. Adı soyadı yazılır, imza kayda eklenir ve fişin altına basılır.

### 3.4 Servisin faturası ve cari servis olarak kapatma

Tamamlanan ücretli servis **Kayıtlar** ekranında "Fatura bekliyor" süzgecinde görünür. Kaydın başlığında iki seçenek vardır:

- **Fatura oluştur:** işçiliği ve parçaları taslak faturaya çevirir. Garanti ya da sözleşme kapsamındaki işlerde kapsam dışı kalan kalemler faturaya girer.
- **Cari servis olarak kapat:** fatura kesilmeyecekse. İşçilik ve parça tutarı müşteriye **KDV'siz** borç yazılır (cari satışta ve cari serviste KDV olmaz) ve kayıt fatura bekleyenlerden çıkar. Tutar yoksa (garanti, sözleşme) borç yazılmaz. Sonra başlıktaki **Tahsilat gir** ile ödeme alınır.

Cari servis olarak kapatılan kayda sonradan fatura kesmek için sayfanın altındaki **Cari servis kapatmasını geri al** kullanılır: yazılan borç geri alınır, kayıt yeniden faturalanabilir.

### 3.5 Satış: teklif, satış, fatura

Yazıcı, toner ya da başka ürün satarken **Satış → Satışlar**.

1. **Yeni teklif:** müşteriye fiyat verirken. Stok ve müşterinin borcu değişmez.
2. Müşteri kabul edince teklifin sayfasında **Onayla**: teklif satışa döner, ürünler stoktan düşer.
3. Teklifsiz doğrudan satış için **Yeni satış**.
4. Satışın sayfasında **Fatura oluştur**: taslak fatura açılır. Fatura ayrı bir adımdır; basmazsanız oluşmaz.
5. Taslak faturada **Kesinleştir** denince fatura numara alır ve müşterinin borcuna yazılır.

**Fatura kesilmeyecek satış:** Yeni satış ekranında "Fatura kesilmeyecek" kutusunu işaretleyin ya da satışın sayfasında **Cari satış olarak tamamla** deyin. Satış "Tamamlandı" olur, fatura bekleyenler listesine girmez ve müşteriye **KDV'siz** tutar borç yazılır; ekranda ve çıktıda da KDV görünmez. Sonradan **Yeniden aç** ile fatura kesilebilir; o zaman KDV eklenir.

**Fatura iptali:** kesilmiş fatura iptal edilince müşterinin borcu ters kayıtla silinir. Faturaya tahsilat girilmişse para iade edilmez, müşterinin alacağı olarak kalır; fatura bir satıştan ya da servis kaydından geldiyse tahsilat o işe bağlanır ve yeniden faturalanınca yeni faturaya sayılır. Parayı geri verdiyseniz müşteri sayfasının altındaki **Para iadesi yap** ile kaydedin. "Ürünleri stoktan düş" kutusu bundan bağımsızdır: ürün stoktan zaten çıkmışsa kapatırsınız.

### 3.6 Belgeyi yazdırma ve e-postayla gönderme

Teklif, satış ve faturada **Yazdır / PDF** düğmesi bir pencere açar.

- Üstten görünüm seçilir: Sade, Kutulu, Kalın, Çizgili, Şerit.
- **Yazdır** yazıcıya gönderir.
- **PDF indir** belgeyi dosya olarak verir.
- **E-postayla gönder** belgeyi PDF ekiyle müşteriye yollar. Müşteri kartında e-posta adresi varsa kendiliğinden gelir.

**Cari hesap ekstresi:** müşterinin sayfasındaki **Hesap ekstresi** düğmesi borç ve alacak hareketlerini gösterir. Dönem seçilir (bu yıl, bu ay, geçen ay, tüm hareketler ya da iki tarih arası); dönemden önceki hareketler "Devreden bakiye" olarak tek satırda toplanır. "Ödenmemiş belgeleri de ekle" işaretliyse açık faturalar, vadeleri ve gecikenler de listelenir. **Yazdır / PDF / E-posta** ile aynı pencereden basılır, indirilir ya da müşteriye gönderilir. Müşterinin şubesi varsa ekstre tek şube için de alınır; şube ekstresinde şubenin belgeleri ve o belgelere bağlı tahsilatlar yer alır (belge seçilmeden girilen tahsilat görünmez). Firma grubunun sayfasındaki **Grup ekstresi** bütün firmaların ekstresini firma firma ayrılmış tek belgede verir.

### 3.7 Tahsilat

Müşterinin sayfasında, faturada, satışın ya da cari servis olarak kapatılan servis kaydının sayfasında **Tahsilat gir**. Tutar, tarih, açıklama ve ödeme yöntemi yazılır. Para bankaya geldiyse **Gönderen hesap / IBAN** alanı çıkar: bir kez yazılır, o müşterinin sonraki tahsilatlarında listeden seçilir. "Hangi fatura ya da iş için?" alanında müşterinin açık faturası, satışı ya da servis kaydı seçilebilir; faturadan ya da satıştan açılırsa kendiliğinden seçili gelir.

- Seçilirse tahsilat o faturanın ya da işin borcunu kapatır.
- Henüz faturalanmamış bir satış ya da servis işi seçilirse ön ödeme olur; fatura kesilince ona sayılır.
- Seçilmezse en eski borçtan düşülür.
- Çek ya da senet aldıysanız aynı ekrandaki bağlantıdan çek girişine geçin; çek de aynı faturaya ya da işe bağlanır. Çek karşılıksız çıkarsa o borç yeniden açılır.

Tahsilat ödeme yöntemine bağlı kasaya ya da bankaya işlenir. Cari satış olarak tamamlanan satış ve cari servis olarak kapatılan servis de müşteriye borç yazar; tahsilatı girilince kapanır.

**Tahsilatın sayfası:** müşterinin **Hesap hareketleri** sekmesinde tahsilata tıklayınca kendi sayfası açılır. Açıklama ve gönderen hesap düzeltilebilir, dekont dosya olarak eklenir, not düşülür. Tutar ve tarih değiştirilemez: yanlış girilen tahsilat **Tahsilatı iptal et** ile iptal edilir (borç ve kasa ters kayıtla düzelir), doğrusu yeniden girilir.

### 3.8 Müşteri kartı: firma grubu, şubeler, yetkili kişiler

- **Firma grubu:** aynı kişinin ayrı vergi numaralı birkaç firması varsa her biri ayrı müşteridir. Müşteri formundaki "Firma grubu" kutusuna grubun adını yazıp ekleyin; diğer firmada aynı grubu seçin. Grubun adına tıklayınca firmalar, toplam bakiye, cihazlar ve servis kayıtları tek sayfada görünür. Fatura ve tahsilat yine tek tek firmaya yazılır.
- **Şubeler:** aynı firmanın başka adresteki yerleri (aynı vergi numarası) ayrı müşteri olarak açılmaz. Müşteri sayfasındaki **Şubeler** kutusundan eklenir. Cihaz bir şubeye bağlanır; o cihaza açılan servis kaydında teknisyen şubenin adresini görür. Satışta da şube seçilebilir. Her şubenin açık borcu kutuda görünür; firmanın hesabı tektir. Şube borcunun doğru görünmesi için tahsilat girerken faturayı ya da işi seçin.
- **Yetkili kişiler:** firmada aradığınız, imza atan kişiler; ad, görev, telefon, e-posta ve isterseniz şubesi.
- **Edinme şekli:** müşteriyi nasıl kazandığınız (Referans, Konum, Saha satışı, Telefonla arama). Referans seçilince referans eden (müşterinizse listeden, değilse adını yazarak), saha satışı ve telefonda müşteriyi kazandıran personel sorulur. Listeyi ve her şeklin ne soracağını **Ayarlar → Müşteriler**den değiştirirsiniz. Müşteri listesi bunlara göre süzülür ve gruplanır.

### 3.9 Müşteri cihazları

**Teknik servis → Müşteri cihazları** müşterilerde duran cihazlardır (kendi mallarınız Stok'tadır). Cihaz formundaki "Cihaz nereden?" sorusunun cevabı: *Bizden satın aldı* (isterseniz satış kaydı seçilir), *Bizden kiraladı* (cihaz bizimdir; stoktan şimdi veriliyorsa ürün seçilir ve stoktan düşer), *Başka yerden almış* (isterseniz satıcının adı yazılır). Liste buna göre süzülür ve gruplanır.

### 3.10 Bakım ve kopya başı sözleşmeleri

**Teknik servis → Sözleşmeler → Yeni sözleşme.** Önce sözleşme türü seçilir: Kopya başı, Bakım, Kiralama hazır gelir; kendi türlerinizi ve her türe özel bilgi alanlarını (örneğin "Bakım sıklığı") **Ayarlar → Teknik servis** bölümünden tanımlarsınız. Türe özel alanlar sözleşmeyi kaydettikten sonra sayfasındaki "Ek bilgiler" kartından doldurulur. Sonra cihaz, başlangıç ve bitiş tarihi, aylık sabit ücret, ücrete dahil siyah-beyaz ve renkli kopya sayısı, aşan kopyanın fiyatı girilir; servis işçiliğinin, parça ve tonerin dahil olup olmadığı işaretlenir. Yalnızca bakım sözleşmesi yapıyorsanız kopya sayılarını ve aşım fiyatını sıfır bırakıp aylık ücreti yazmanız yeter.

Her ay sayaç okunur, program dahil sayfayı düşer, aşımı hesaplar ve o ayın faturasını çıkarır. Ana ekranda "bu ay faturalanacak sözleşme" sayısı görünür. Sözleşmeli cihaza açılan servis kaydı "sözleşme kapsamında" olarak açılır.

### 3.11 Stok

- **Stok → Ürünler:** stok kodu, ürün adı, satış fiyatı, KDV oranı, uyarı sınırı. "Stoğu tutulur" kutusu kapalı olan kalem hizmettir: satılır ve alınır ama stok sayısı tutulmaz.
- Ürünün sayfasında **Stok girişi** (gelen mal), **Sayım** (raftaki gerçek sayı), **Etiket** (barkodlu etiket basar) ve **Tedarik** (hangi tedarikçiden, kaça alındığı).
- Stok uyarı sınırına inen ürün ana ekranda "Azalan stok" kutusunda görünür.
- **Barkodla sayım:** Stok menüsündedir. Ürünleri barkod okuyucuyla ya da telefonun kamerasıyla okutarak sayarsınız.
- **Depolar** (ek özellik): birden fazla deponuz varsa Mağaza'dan açın. Ürün sayfasında depolara dağılım görünür, depolar arası **aktarım** yapılır.
- **Seri ve parti takibi** (ek özellik): ürünü seri numarasıyla ya da son kullanma tarihli partiyle izlersiniz; satışta hangi serinin gittiği seçilir, seri numarasından ürünün geçmişi sorgulanır.
- **Depo işleri:** depocunun günlük ekranı, 3.29'da anlatılır.

### 3.12 Satınalma

**Satınalma → Alışlar → Yeni alış.** Tedarikçinin faturası girilir, tutar tedarikçiye borç yazılır. Tedarikçiler aynı uygulamadadır.

- **Alınan şey nereye gidiyor?** Her satırda seçilir: **Stoğa** (stok artar), **Birimin kullanımına** (sarf malzemesi; gider yazılır), **Demirbaş** (adet kadar demirbaş kaydı açılır), **Bir iş için** (bir projenin ya da servis kaydının maliyeti olur). Yalnızca "Stoğa" seçilen satır stoğu değiştirir.
- **Siparişler:** tedarikçiye verdiğiniz siparişler. **Sipariş önerisi** uyarı sınırının altına inen ürünler için taslak hazırlar. Mal gelince siparişten alış açılır; bir kısmı geldiyse sipariş "kısmen geldi" olur.
- **Tedarikçiye iade:** alışın sayfasından yapılır; stok ve borç geri alınır.
- **Bütçeler:** harcamayı izlemek için ("Pazarlama 2027", "Fuar" gibi). Alış satırında bütçe seçilir; bütçe sayfası ayrılanı, harcananı, onaylanıp bekleyeni ve kalanı gösterir. Aşım engellenmez, uyarı olarak gösterilir.
- **Demirbaşlar:** alıştan kendiliğinden açılır ya da elle girilir; çalışana zimmetlenir, geri alınır, kullanım dışı bırakılır.
- Tedarikçiniz aynı zamanda müşterinizse iki kart bağlanır ve borç ile alacak **mahsup** edilir (müşteri ya da tedarikçi sayfasından).

### 3.13 Finans

- **Kasa ve banka:** hesaplar, hareketler, önümüzdeki haftaların nakit akışı. Aynı sayfadaki **Alacakların yaşı** kutusu borçlu müşterileri son hareketlerine göre dilimler; dilimlerin sınırlarını Ayarlar → Müşteriler'den siz belirlersiniz.
- **Banka hareketleri:** internet bankacılığından aldığınız hesap dökümünü yapıştırırsınız. Program her satır için kimin ödemesi olduğunu önerir; onaylayınca tahsilat ya da tedarikçi ödemesi olarak işlenir.
- **Çek ve senet:** alınan çekler ve vadeleri.
- **Kazanç:** aylık gelir, maliyet ve kazanç.
- **Muhasebe:** mali müşaviriniz için ay sonu paketi (3.18).

### 3.14 Ana ekran

Her kullanıcı kendi ana ekranını düzenler: sağ üstteki **Ana ekranı düzenle** ile kutu eklenir, çıkarılır, sıralanır. Kutular başlığındaki okla küçültülür.

### 3.15 Telefonda

Aynı adres telefonda da açılır. Sol üstteki üç çizgi menüyü, sağ üstteki büyüteç aramayı, zil bildirimleri açar. Teknisyen kendi işlerini görür, parça ve süre ekler, müşteriye imza attırır.

---

### 3.16 e-Fatura bağlantısı

e-Fatura hizmetini aldığınız firmaya **entegratör** denir; kontörü oradan alırsınız. Derlip faturayı onların üzerinden gönderir.

1. **Ayarlar > e-Fatura bağlantısı > Bağlan**.
2. Entegratörünüzü seçin, entegratörün verdiği **bağlantı kullanıcısını ve şifresini** yazın. Bu, entegratörün sitesine girdiğiniz kullanıcıdan farklı olabilir; bilmiyorsanız entegratörünüzden "web servis kullanıcısı" isteyin. Şifre şifreli saklanır, bir daha gösterilmez.
3. **Deneme ortamı** işaretliyken faturalar Gelir İdaresi'ne gitmez. İlk faturanızı böyle deneyin, sonra işareti kaldırın.
4. **Bağlantıyı dene** ile bilgilerin doğru olduğunu görün.

Entegratörünüz listede yoksa ("bağlantısı hazırlananlar") yine çalışırsınız: kestiğiniz faturanın dosyasını fatura sayfasından indirip entegratörünüzün ekranından gönderirsiniz, gelen faturaları da aşağıdaki gibi dosya olarak yüklersiniz.

### 3.17 Gelen faturalar: tedarikçinin faturasını elle yazmadan alışa çevirme

**Satınalma > Alışlar > Gelen faturalar.**

- **Entegratörden al**: son 30 günde size kesilen e-Faturaları çeker. Daha önce aldığınız fatura ikinci kez gelmez.
- **Dosya yükle**: entegratörünüzün ekranından indirdiğiniz faturayı (XML ya da ZIP) yüklersiniz. Bağlantısı olmayan entegratörde de bu yol çalışır.

Gelen fatura kendiliğinden alışa dönmez, **Bekleyenler**'de durur. Faturayı açın:

1. Tedarikçi kayıtlı değilse **Faturadaki bilgilerle tedarikçi kartı aç** deyin.
2. **Alışa çevir**: alış formu tedarikçi, fatura numarası, tarih ve kalemlerle dolu açılır.
3. Kalemin ne olduğunu bir kez seçin (**Değiştir** ile ürününüzü bulun; stoğa girmeyecekse "Birimin kullanımına" kalsın). Derlip bunu hatırlar: aynı tedarikçinin sonraki faturasında o kalem ürününüzle eşleşmiş gelir.
4. **Kaydet**. Stok, tedarikçiye borcunuz ve gider o anda işlenir; fatura "Alışa çevrilenler"e geçer.

Bilmeniz gerekenler:

- O tedarikçide açık bir **siparişiniz** varsa fatura sayfasında yazar; alış kaydedilince gelen mal o siparişe sayılır.
- Aynı numaralı alışı daha önce elle girdiyseniz uyarı çıkar; ikinci kez girmemek için **Yok say** deyin.
- Alışı iptal ederseniz fatura kendiliğinden Bekleyenler'e döner, doğrusunu yeniden girersiniz.
- Dövizli faturada tutarlar çevrilmez; alışı Türk lirası olarak siz yazarsınız.

**Faturalar her sabah kendiliğinden gelsin isterseniz:** Ayarlar > Otomasyon > Yeni kural > hazır kurallardan **"Gelen e-Faturaları her sabah al"**. İsterseniz **"Yeni gelen faturayı haber ver"** kuralını da açın; sabah gelen her fatura için bildirim düşer. Elle almaya devam edebilirsiniz; elle aldığınız fatura sabah yeniden gelmez.

### 3.18 Mali müşavirinizle çalışma

Derlip resmî defteri tutmaz; onu mali müşaviriniz kendi programında tutar. Ay sonunda ona gereken her şeyi iki yoldan verirsiniz:

- **Tek dosya:** Finans > Muhasebe'de dönemi seçip **Paketi indir** deyin. İnen dosyanın içinde satış ve alış faturaları, KDV özeti, kasa ve banka hareketleri, tahsilat ve ödemeler, müşteri ve tedarikçi bakiyeleri, çek ve senetler vardır; hepsi Excel ile açılır. Dosyayı müşavirinize gönderin.
- **Kendisi baksın:** Ayarlar > Roller ve yetkiler'de "Mali müşavir" şablonundan bir rol açın, Ayarlar > Kullanıcılar'dan müşavirinize bu rolde kullanıcı verin. Her şeyi görür, paketi kendisi indirir, hiçbir kaydı değiştiremez.

### 3.19 e-İrsaliye

e-İrsaliye, e-Fatura ile aynı entegratör hesabından gider; ayrıca bağlantı girmezsiniz. Önce Mağaza > Uygulamalarım > Ek özellikler'den **Sevk irsaliyesi**ni açın.

1. Satışın sayfasında **Teslimat > İrsaliye kes** ile irsaliyeyi kesin (hangi kalemden kaç adet gittiğini seçersiniz).
2. Kesilen irsaliyenin yanındaki **e-İrsaliye**'ye basın.
3. **Taşıyan**'ı yazın: kendi aracınızla gidiyorsa sürücünün adı, soyadı, TC kimlik numarası ve plaka; kargo ya da nakliye firmasıyla gidiyorsa firmanın unvanı ve vergi numarası. Bu bilgi e-İrsaliyede zorunludur.
4. **Gönder**. Durumu aynı sayfada görürsünüz; "Durumu sorgula" entegratöre yeniden sorar.

Entegratörünüzde doğrudan gönderim yoksa **Dosyayı indir** ile belgeyi alıp entegratörünüzün ekranından yüklersiniz. Gönderilen e-İrsaliye değiştirilemez. İlk e-İrsaliyenizi deneme ortamında gönderin.

### 3.20 Pazaryeri ve e-ticaret siparişleri

Trendyol, Hepsiburada, N11, Amazon ve idefix mağazanızdaki ya da kendi sitenizdeki (WooCommerce, ikas, Shopify) siparişler Derlip'e gelir, satışa döner.

**Bir kez:** Ayarlar > Satış kanalları > **Kanal ekle**. Kanalı seçin, kanalın verdiği anahtarı ve gizli anahtarı yazın (nereden alınacağı her kanalın altında yazar; örneğin Trendyol'da satıcı panelinde Hesap Bilgilerim > Entegrasyon Bilgileri). **Dene** ile bağlantıyı kontrol edin.

- "Satış hangi müşteriye yazılsın?": pazaryerinde **kanalın tek müşteri kartı** önerilir (parayı size pazaryeri öder; alıcının adı satışın notunda yazar). Kendi sitenizde **her alıcıya ayrı kart** daha uygundur.

**Her gün:** Satış > Kanal siparişleri > **Siparişleri al**. Kendiliğinden gelsin isterseniz Ayarlar > Otomasyon'dan "Pazaryeri siparişlerini her sabah al" kuralını açın.

- Ürününüzün **stok kodu** kanaldaki ürün koduyla ya da barkoduyla aynıysa sipariş kendiliğinden satışa döner, stoktan düşer.
- Kod tutmuyorsa sipariş **Bekleyenler**'de durur: açın, kalemin ürününü seçin, **Satışa çevir** deyin. Seçiminiz hatırlanır; aynı ürünün sonraki siparişi kendiliğinden döner.
- Aynı sipariş ikinci kez gelmez. Kanalda sonradan iptal edilen sipariş Derlip'e yansımaz; satışı siz iptal edersiniz.
- Stok ve fiyat şimdilik kanala gönderilmez; kanaldaki stoğu kanalın ekranından güncellersiniz.

### 3.21 Google yorumları ve işletme profili

**Müşteriden yorum isteme (hemen kullanılır):**

1. Google'daki işletme profilinizde "Yorumları oku" > "Daha fazla yorum al" > paylaş simgesinden **yorum bağlantınızı** kopyalayın.
2. Ayarlar > Google İşletme Profili > **Bağlantıyı gir**, yapıştırın.
3. Ayarlar > Otomasyon > Yeni kural: **"Servis tamamlanınca Google yorumu iste"** ya da **"Fatura kesilince Google yorumu iste"**. İşi biten müşteriye yorum bağlantınız e-postayla kendiliğinden gider. (E-posta hesabı girilmiş ve müşterinin e-postası kayıtlı olmalı.)

**Profili Derlip'ten yönetme** (kurulumda açıldıysa "Google ile bağlan" düğmesi görünür): profilin sahibi olan Google hesabıyla bağlanın, profili seçin. Sonra aynı sayfada:

- **Yorumlar:** "Yorumları al", cevaplayın; cevabınız Google'da herkese açık görünür. Her sabah kendiliğinden gelsin ve yeni yorum bildirim düşsün isterseniz Otomasyon'da "Google yorumlarını her sabah al" ve "Yeni Google yorumunu haber ver" kurallarını açın.
- **Gönderiler:** kampanya ve duyurularınızı profilinizde yayınlayın.
- **İstatistik:** son 30 günde kaç kez görüldünüz, kaç kişi aradı, yol tarifi istedi, sitenize tıkladı; sizi hangi sözlerle buldular.
- **İşletme bilgileri:** Google'da görünen bilgileriniz; site adresi ve açıklama buradan güncellenir.

### 3.22 Güvenlik: iki adımlı giriş, denetim kaydı, verilerinizi indirme

**İki adımlı giriş.** Şifreniz ele geçse bile hesabınıza girilemesin diye girişte ikinci bir kod sorulur. Kod telefonunuzdaki doğrulama uygulamasında üretilir (Google Authenticator, Microsoft Authenticator ya da benzeri); mesaj ya da e-posta beklemezsiniz.

1. Sağ üstteki hesap menüsü > **İki adımlı giriş** > **Kurulumu başlat**.
2. Telefonunuzdaki uygulamada "hesap ekle" deyip ekrandaki kare kodu okutun.
3. Uygulamanın gösterdiği altı haneli kodu yazın, **Doğrula ve aç** deyin.
4. Ekrana gelen on **yedek kodu** yazdırın ya da not edin. Telefonunuz yanınızda değilken girişte kod yerine bunlardan birini yazarsınız; her biri bir kez kullanılır. Liste bir daha gösterilmez.

Bundan sonra girişte şifreden sonra kod sorulur. Yönetici, **Ayarlar > Güvenlik ve veriler**'den iki adımlı girişi herkes için zorunlu tutabilir; o zaman henüz açmamış kullanıcı bir sonraki girişinde önce kurulumu yapar. Telefonunu kaybeden ve yedek kodu da olmayan kullanıcı için yönetici **Ayarlar > Kullanıcılar**'da kullanıcıyı açıp **İki adımlı girişi sıfırla** der.

**Denetim kaydı** (yalnız yönetici; Ayarlar > Güvenlik ve veriler > Denetim kaydını aç). İki sekmesi vardır:
- **Girişler ve yönetim:** kim ne zaman girdi, hatalı giriş denemeleri, şifre değişiklikleri, kullanıcı, rol ve ayar değişiklikleri, veri indirmeler.
- **Kayıt değişiklikleri:** fatura, satış, servis kaydı gibi kayıtlarda kimin ne yaptığı.

Kişiye, işleme ve tarihe göre süzülür, Excel'e aktarılır. Kayıtlar silinemez.

**Verilerimi indir** (yalnız yönetici; aynı sayfa). **Bütün veriyi indir** düğmesi firmanızın bütün kayıtlarını ve eklediğiniz dosyaları tek bir arşiv dosyası olarak indirir. İçinde her kayıt türü için Excel'de açılan bir dosya ve neyin ne olduğunu anlatan bir açıklama vardır. Şifreler ve bağlantı anahtarları arşive konmaz. Arşiv bütün müşteri ve çalışan bilgilerinizi içerir; güvenli bir yerde saklayın.

### 3.23 Çalışma planı: kim ofiste, kim uzaktan

**İnsan kaynakları > Çalışma planı** (çalışan için: Mesaim > Çalışma planı). Haftanın her günü kimin nerede çalıştığı tek tabloda görünür.

- **Kendi gününüz:** üstteki "Benim haftam" kutusunda güne dokunup yeri seçin (Ofis, Uzaktan, Sahada). "Bütün hafta uzaktan" gibi düğmeler haftayı tek dokunuşla doldurur.
- **Her hafta böyle olsun:** o haftanın düzenini sonraki haftalara da uygular. Sonra yalnızca değişen günü yazarsınız.
- İzinli olduğunuz gün ve resmî tatil kendiliğinden görünür.
- Yönetici herkesin gününü tablodan değiştirebilir. Yerlerin listesi **Ayarlar > İnsan kaynakları > Çalışma yerleri**'nden değişir.
- Ana ekrandaki **Bugün kim nerede** kutusu o günü özetler.

Plan bilgidir; puantajı ve mesaiyi değiştirmez.

### 3.24 Bordro verileri: mali müşavirinize ay sonu dosyası

Program bordro yapmaz: ücret, SGK primi ve vergi hesaplamaz. Bordroyu hazırlayan mali müşavirinizin her ay sorduğu bilgiyi tek dosyada verir.

**İnsan kaynakları > Bordro verileri** (rolde "Ücretleri ve bordro verilerini görür" izni gerekir).

1. Ayı seçin. Her çalışan için SGK gün önerisi, gelmediği gün, izinleri ve fazla çalışma saatleri puantajdan gelir.
2. Çalışanın satırına dokunup **bordro bilgisini** bir kez yazın: kimlik numarası, SGK sicil numarası, ücret (net ya da brüt), IBAN.
3. O aya özel prim, yardım, avans ya da kesinti varsa **Ek ödeme ya da kesinti** ile ekleyin.
4. Kırmızı yazan eksikleri düzeltin (çıkışı yapılmamış gün, kapatılmamış ay).
5. **Dosyayı indir**: içinde Excel'de açılan dört liste ve bir açıklama vardır. Dosyayı mali müşavirinize gönderin.

"SGK günü" programın önerisidir; rapor gibi özel durumları mali müşaviriniz değerlendirir. Ek ödeme ve kesinti yalnızca dosyada yer alır; kasaya ya da bir hesaba yazılmaz.

### 3.25 İşe alım

Mağaza'dan **İşe alım** uygulamasını açın.

1. **Pozisyonlar > Yeni pozisyon:** aranan görevi, bölümü ve iş tanımını yazın.
2. İsterseniz **Başvuru formu açık** kutusunu işaretleyin. Pozisyonun sayfasında bir bağlantı çıkar; bağlantıyı ilan sitesine, sosyal medyaya ya da sitenize koyun. Adaylar giriş yapmadan başvurur, başvuru sorumluya bildirim olarak düşer.
3. **Adaylar:** başvuranlar listede ve aşamalara göre panoda görünür. Adayı bir sonraki aşamaya panodaki oktan ya da sayfasındaki aşama kutusundan geçirin. Özgeçmişini ve görüşme notunu adayın sayfasına ekleyin.
4. **İşe al:** giriş gününü yazın; çalışan kartı kendiliğinden açılır. **Ele:** nedenini yazıp kapatın.

Başvuru formunda adaya gösterilen bilgilendirme yazısını siz yazarsınız: **Ayarlar > İşe alım**. Elenen adayın bilgisini saklamak istemiyorsanız adayın sayfasının altındaki **Adayı sil** ile silin.

### 3.26 Performans değerlendirmesi

Mağaza'dan **Performans** uygulamasını açın.

1. **Yeni dönem:** adını ve tarihlerini yazın (örneğin "2027 ilk yarı"). Her çalışana bir değerlendirme açılır; değerlendiren bölüm yöneticisidir.
2. **Dönem başında** değerlendiren, çalışanın hedeflerini yazar.
3. **Dönem sonunda** çalışan hedeflerinin sonucunu ve kendi değerlendirmesini yazar. Değerlendiren hedeflere ve ölçütlere 1'den 5'e puan verir, yorumunu yazar.
4. **Tamamla ve paylaş:** puan hesaplanır ve çalışan görür. Ondan önce çalışan puanı ve yorumu göremez.

Ölçütler **Ayarlar > Performans**'tan değişir. Çalışanın değerlendirmesini görebilmesi için rolünde Performans bölümü "düzenler" açık olmalıdır.

### 3.27 Satış noktası: internet kesilince

İnternet kesilse de satış noktasında satışa devam edersiniz.

- Satış o cihazda bekler; ekranda "Gönderilmeyi bekleyen satış" kutusu çıkar.
- İnternet gelince bekleyen satışlar kendiliğinden gönderilir. Beklemeden **Şimdi gönder** de diyebilirsiniz.
- Bağlantı yokken fatura kesilmez: satışı "Fatura kes" kutusu kapalıyken tamamlayın, faturayı sonra satışın sayfasından kesin.
- Bekleyen satış varken **o tarayıcının verilerini silmeyin**; satışlar gönderilene kadar yalnızca o cihazda durur.
- İnternet yokken yalnızca satış noktası çalışır. Bunun için satış noktasını o cihazda en az bir kez internet varken açmış olmanız gerekir.

### 3.28 Üretimde adımlar ve atölye ekranı

- **Reçeteler > reçete > Adımlar:** üretimin adımlarını (kesim, montaj, boya gibi), yapıldığı iş istasyonunu ve süresini yazın. İş istasyonları Reçeteler menüsündedir.
- **Atölye:** tezgâhtaki tablet ya da telefon içindir. Sıradaki adımlar büyük düğmelerle gelir: **Başla**, **Duraklat**, **Bitir**. Süre kendiliğinden tutulur.
- **Üretim > Pano görünümü:** bekleyen, üretimde ve tamamlanan emirler; hangisinin malzemesi hazır, hangisi kaç adımda.
- **Eksik malzemeler:** açık emirler için stokta yetmeyen malzemeler ve yoldaki siparişler.
- **Tamamlarken** sağlam çıkan adedi ve fireyi yazın; fire stoğa girmez, maliyeti sağlam ürünlere dağılır. Reçeteden farklı miktarda malzeme kullandıysanız onu da yazabilirsiniz.

### 3.29 Depo işleri

**Stok > Depo işleri** depocunun güne bakacağı ekrandır.

- **Bekleyen mal kabulü:** verdiğiniz siparişler. Siparişe dokunun, gelen kolileri barkod okuyucuyla ya da telefonun kamerasıyla okutun; her okutma bir adet sayar, eksik ve fazla hemen görünür. **Alış faturasını aç** sayılan miktarlarla dolu alış formunu getirir; kaydedince mal stoğa girer.
- **Sevk bekleyen satışlar** ("Sevk irsaliyesi" ek özelliği açıkken): birlikte toplayacaklarınızı işaretleyip **topla** deyin. Ürünler raf sırasıyla listelenir; okuttukça ya da dokundukça "toplandı" olur. Hepsi toplanınca **İrsaliyeleri kes**.
- **Hareketsiz stok:** rafta duran ama uzun süredir satılmayan ürünler ve bağladıkları para. Süreyi hazır seçeneklerden seçer (30 gün, 60 gün, 90 gün, 6 ay, 1 yıl) ya da yanındaki kutuya gün sayısını kendiniz yazarsınız.

### 3.30 Talep ve onay

**Talepler** uygulamasında her çalışan talep açar: satınalma talebi, masraf, izin ya da yalnızca onay isteyen başka bir şey.

- Talebin kimden onay alacağı türüne göre **Ayarlar → Talep ve onay**'dan belirlenir: talep edenin amiri, birim yöneticisi, bütçe sahibi ya da belirli bir kişi; adım başına tutar sınırı konabilir.
- Onaylayana bildirim gider; talebin sayfasında **Onayla** ya da **Reddet** der.
- **Satınalma talebi** onaylanınca bütçesinde ayrılır; ofis talebin sayfasındaki **Alış gir** ile alışı açar, alış kaydedilince talep kapanır.
- **Masraf** onaylanınca talebin sayfasında **Öde** çıkar.
- **İzin:** çalışan izni Mesaim ekranından ister; aynı onay zincirinden geçer, onaylanınca izin kesinleşir.

### 3.31 İnsan kaynakları ve Mesaim

- **Çalışanlar:** çalışan kartı, organizasyon (birimler ve yöneticileri), özlük belgeleri ve bitiş tarihleri, zimmet.
- **Mesaim** (her çalışan): **Giriş yap** ve **Çıkış yap** ile gününü kaydeder, iznini ister, kendi puantajını görür.
- **Puantaj:** ay sonunda ay **kapatılır**; kapatılan ayın giriş çıkışı değişmez. Fazla çalışmanın ücret mi izin mi olacağı seçilir; mesai izni ay kapanınca kazanılır.
- Çalışma planı 3.23'te, bordro verileri 3.24'te anlatılır.

### 3.32 Projeler

Proje açılır, ekip eklenir, işler listede ya da panoda izlenir; işin durumu başlıktaki kutudan değişir, harcanan süre işe yazılır. **Plan** görünümünde kimin hangi işe kaç gün ayrıldığı görülür. İş türleri, durumlar ve proje şablonları **Ayarlar → Projeler**'dendir. Jira kullanıyorsanız **Jira** uygulaması projelerinizi Jira'nın üzerinde gösterir; isterseniz bir projeyi Derlip'e aktarırsınız.

### 3.33 Fırsat takibi

**Fırsatlar:** henüz müşteri olmamış ya da yeni bir iş konuştuğunuz kişiler. Fırsat açılır, panoda aşamadan aşamaya sürüklenir, teklif bağlanır; kazanılınca **müşteriye çevrilir**, kaybedilince nedeni yazılır. Aşamalar ve kaybetme nedenleri **Ayarlar → Fırsat takibi**'ndendir.

### 3.34 Abonelik ve kiralama

- **Abonelikler:** her ay ya da her yıl aynı tutarı faturaladığınız işler (bakım, yazılım, kira). Abonelik açılır; dönemi gelince **Dönemi faturala** ile satış ve fatura taslağı oluşur. **Ayarlar → Abonelik**'ten kendiliğinden faturalamayı açarsanız taslaklar her gece hazırlanır; taslağı yine siz kesersiniz.
- **Kiralama:** stoktaki ürünü belirli süreyle kiraya verirsiniz; ürün stoktan çıkar, dönünce **geri alınır**. Dönüşü geciken kiralamalar ana ekrandaki kutuda görünür.

### 3.35 Satış noktası

Tezgâhta hızlı satış içindir. Ürünü arayıp Enter'a basın ya da barkodunu okutun; sepete eklenir. Ödeme tek yöntemle ya da **parçalı** alınır (bir kısmı nakit, bir kısmı kart). Gün başında **kasa açılır**, gün sonunda sayılıp kapatılır; beklenen ile sayılan arasındaki fark kaydedilir. **Gün sonu** ödeme yöntemlerine göre toplamları gösterir. İnternet kesilince ne olacağı 3.27'dedir.

### 3.36 Yardım masası

Müşterilerinizin size yazdığı destek talepleri. Talep elle açılır ya da müşteri **herkese açık formdan** yazar (formun bağlantısı Ayarlar → Yardım masası'ndadır; sitenize koyarsınız). Cevabınız müşterinin izleme sayfasında görünür; aynı ayardan e-postayla da gitmesini açabilirsiniz.

### 3.37 Müşteri portalı

Müşteriniz kendi sayfasından faturalarını, hesap hareketlerini ve tekliflerini görür, teklifi onaylar, destek talebi açar. Müşterinin sayfasındaki **Portal bağlantısı ver** ile ona özel bağlantıyı alıp gönderirsiniz; verdiğiniz bağlantılar Müşteri portalı uygulamasında listelenir. Müşteri şifre kullanmaz, bağlantıyı bilen girer; yalnızca ilgili kişiye gönderin.

### 3.38 Üretim: reçete ve üretim emri

- **Reçeteler:** bir ürünün hangi malzemeden kaç adetle yapıldığı.
- **Üretim → Yeni emir:** ürün ve adet seçilir. **Tamamla** denince malzemeler stoktan düşer, ürün stoğa girer; ürünün maliyeti kullanılan malzemeden hesaplanır.
- Adımlar, iş istasyonları, atölye ekranı ve fire 3.28'dedir.

### 3.39 Otomasyon

**Ayarlar → Otomasyon**: "şu olunca şunu yap" kuralları. **Yeni kural**'da hazır kurallardan seçin ya da kendiniz kurun: tetikleyici (servis kaydı açıldı, faturanın vadesi geçti, teklif cevap bekliyor, sözleşme bitiyor, cihazın bakımı yaklaştı, stok azaldı, her sabah gibi), koşul ve eylem (bildirim gönder, müşteriye ya da belirli bir adrese e-posta gönder, sipariş taslağına ekle, başka bir programa haber ver). Kaydetmeden önce **önizleme** kuralın bugün hangi kayıtlara uyacağını gösterir. Hiçbir kural kendiliğinden açık gelmez; kuralın yaptıkları kendi sayfasında listelenir.

### 3.40 Raporlar

**Raporlar** uygulamasında kendi özet tablonuzu kurarsınız: kaynağı seçin (satışlar, faturalar, servis kayıtları gibi), satıra ve sütuna neyi koyacağınızı (müşteri, ay, ürün türü, teknisyen), neyin toplanacağını seçin. Raporu kaydedip sonra yeniden açabilir, Excel'e aktarabilirsiniz. Her liste ekranı da sağ üstteki düğmeyle Excel'e aktarılır.

### 3.41 Fiyat listeleri, iade ve fiyat farkı

- **Fiyat listeleri** (ek özellik): bayi ya da özel müşteri fiyatları için. Liste oluşturulur, müşterinin kartında seçilir; o müşteriye satışta ve satış noktasında fiyat listeden gelir.
- **İade faturası ve fiyat farkı:** kesilmiş faturanın sayfasındaki **İade ve fiyat farkı**'ndan. Ürün iadesinde ürün stoğa döner.

### 3.42 Saha takvimi

**Teknik servis → Takvim**: teknisyenlerin günleri yan yana görünür. Planlanmamış servis kaydını sürükleyip teknisyenin gününe bırakırsınız.

### 3.43 Sor kutusu ve yapay zekâ bağlantıları

Yönetici **Ayarlar → API ve yapay zekâ**'dan açarsa üst çubukta **Sor** düğmesi çıkar. Ne istediğinizi yazarsınız: "gecikmiş alacaklarımı göster", "Ahmet Bey'e yeni teklif hazırla".

- Varsayılan çalışma şeklinde program yalnızca **ilgili ekranı açar**; yapay zekâya yalnızca yazdığınız cümle gider, kayıtlarınız gitmez.
- İsteyen firma "cevabı kendisi yazsın" şekline geçer; o zaman sorunun cevabı için gereken kayıtlar da gider. Açmadan önce ekrandaki bilgilendirmeyi okuyup kabul edersiniz.
- Telefon, e-posta ve numaralar kendiliğinden gizlenir; yazdığınız cümlede bir sözü seçip **Gizle** diyebilir, hangi bilgilerin hiç verilmeyeceğini Ayarlar'dan seçebilirsiniz. Giden cümleyi göndermeden önce görürsünüz.
- Aynı sayfadan kendi yazılımınızın ya da yapay zekâ aracınızın Derlip'e bağlanması için **anahtar** açılır. Anahtar bir kez gösterilir; yalnız okuyan ya da yazabilen olarak verilir, istediğiniz an silinir.

### 3.44 Şirket ve şubeler

Birden fazla şubeniz varsa **Ayarlar → Şirket ve şubeler**'den tanımlayın. Üst çubuktan şube seçilir; servis kaydı, fatura, alış, kasa ve stok seçili şubeye yazılır, listeler şubeye göre süzülür. Kullanıcının hangi şubeleri göreceği kullanıcı kartında seçilir. Müşteriler ve ürünler ortaktır; şubeler arası stok **transfer** edilir. Tek şubeniz varsa bunların hiçbiri ekranda görünmez.

## 4. Bilinmesi gerekenler

**Program ne yapmaz:** resmî defter tutmaz, beyanname vermez, bordro hesaplamaz; bunları mali müşaviriniz kendi programında yapar, Derlip ona gereken dosyaları verir (3.18 ve 3.24). e-Fatura'yı kendisi göndermez, anlaştığınız entegratör üzerinden gönderir.

**İlk kullanımda birlikte denenmesi gerekenler.** Aşağıdakiler yazıldı ama gerçek hesapla ya da gerçek cihazla henüz denenmedi; ilk kullanımda bir sorun görürseniz **Derlip'e yaz** ile bildirin:

| Konu | Durum |
|---|---|
| e-Fatura, e-İrsaliye, gelen fatura | Entegratörlerin yayımladığı belgelere göre yazıldı, gerçek entegratör hesabıyla denenmedi. İlk belgenizi **deneme ortamı** işaretliyken gönderin |
| Pazaryeri ve e-ticaret siparişleri | Kanalların belgelerine göre yazıldı, gerçek mağaza hesabıyla denenmedi |
| E-posta gönderimi | Ayarlar → E-posta'da **Dene** ile kendinize deneme iletisi gönderin |
| Telefon ve tablet | Telefon ekranı boyutunda denendi, gerçek cihazda denenmedi. İmza ekranı, kamerayla barkod okutma ve internetsiz satış noktası gerçek cihazda sınanmalıdır |
| Yazıcı çıktısı ve barkod etiketi | Ekranda denendi, kâğıda basılmadı. Kenar boşlukları yazıcıya göre değişebilir; basılan barkodu okuyucunuzla deneyin |
| Bordro verileri dosyası | İçeriği mali müşavirinizle birlikte gözden geçirin; eksik bulduğu bilgiyi bize yazın |

**Kendi bilgisayarına kuranlar için:** program yalnızca firmanın kendi ağında çalışır (1.5); yedeği siz alırsınız (1.7).

### 4.1 Bize ulaşma: Derlip'e yaz

Bir şey çalışmıyorsa, bir işi nasıl yapacağınızı bulamadıysanız ya da bir özellik istiyorsanız: sağ üstteki hesap menüsü > **Derlip'e yaz**. Ne olduğunu yazıp gönderin; bulunduğunuz sayfa kendiliğinden eklenir. Cevabımız bildirimlerinize düşer, yazışmanın tamamı aynı sayfada durur. Şifre ve kart bilgisi yazmayın.

## 5. Sorun giderme

| Belirti | Çözüm |
|---|---|
| `baslat.bat` "Docker bulunamadı" diyor | Docker Desktop kurulu ve açık olmalı |
| "Veritabanı başlatılamadı" | Docker Desktop'ın simgesi yeşil mi? Değilse açılmasını bekleyip yeniden deneyin |
| Tarayıcıda sayfa açılmıyor | Siyah pencere açık mı? Kapandıysa `derli.log` dosyasının son satırlarına bakın |
| Giriş yapılamıyor | Kullanıcı adı ve şifre büyük-küçük harfe duyarlıdır. Giriş ekranındaki **Şifremi unuttum** kayıtlı e-postanıza bağlantı gönderir. Üst üste çok hatalı denemeden sonra giriş 15 dakika kapanır |
| Girişte kod soruyor, telefon yanımda değil | Yedek kodlarınızdan birini yazın. O da yoksa yönetici Ayarlar → Kullanıcılar'dan iki adımlı girişinizi sıfırlar |
| Ekranda kırmızı şerit: "deneme süresi doldu" | Kayıtlar durur ama değiştirilemez. Devam etmek için bize yazın |
| Bir uygulama ya da düğme görünmüyor | Uygulama Mağaza'da kapalı olabilir ya da rolünüzde yetkisi yoktur; yöneticinize sorun |
| Diğer bilgisayardan bağlanmıyor | 1.5'teki adresi ve güvenlik duvarı iznini kontrol edin |
| E-posta gitmiyor | Ayarlar → E-posta'da sunucu adresini, kapıyı ve şifreyi kontrol edin; Gmail ve Outlook uygulama şifresi ister |

## Bilgi defteri

Ana ekranda **Bilgi defteri** uygulaması vardır. Firmanın yazılı bilgisi burada durur: kurulum adımları, "nasıl yapılır" notları, sık sorulanlar, arıza çözümleri. Herkes okuyup yazabilir; silmeyi yalnızca ofis yapar.

1. **Yeni yazı** düğmesine basın. Başlığı yazın, türü seçin (Kurulum, Nasıl yapılır, Arıza çözümü gibi), etiketleri virgülle ayırarak yazın.
2. Yazının içinde satır başına `# ` yazarsanız başlık, `## ` yazarsanız alt başlık, `- ` yazarsanız madde olur. Başlıklar yazının yanında "İçindekiler" olarak çıkar.
3. Liste türe göre gruplanmış açılır. Bir etikete tıklarsanız yalnızca o etiketli yazılar kalır; arama kutusu yazıların içinde de arar.
4. Yazı türlerini ve her türde sorulacak alanları (örneğin Kurulum için "Cihaz modeli") **Ayarlar > Bilgi defteri**nden kendiniz belirlersiniz. Türün alanları yazıyı kaydettikten sonra yazının sayfasındaki **Ek bilgiler** kutusundan doldurulur.

**Arıza çözümleri servis kaydına bağlanır:** servis kaydının sayfasındaki **Arıza ve çözüm** kutusunda arıza grubunu seçin; benzer çözümler altında çıkar, işe yarayanın yanındaki **İşe yaradı** düğmesine basın. Kaydı tamamlarken yapılan işi yazdıysanız **Çözümü deftere yaz** düğmesi şikâyeti ve yapılan işi hazır getirir.

## Kayıt sayfaları nasıl dizilir

İşlem düğmeleri (İşe başla, Tamamla, Kesinleştir, Fatura oluştur) sayfanın üstünde, başlığın yanındadır; iptal ve silme en altta durur. Servis kaydının ve işin durumu başlıktaki renkli kutudan seçilir. Sağdaki **Akış** sekmesi yalnızca durum değişikliklerini, **Geçmiş** sekmesi yapılan her şeyi gösterir.

Bütün kayıt sayfaları (satış, fatura, alış, müşteri, sözleşme, cihaz, servis kaydı, iş, çek ve senet) aynı düzendedir: solda kaydın kendisi, sağda dört sekme (Akış, Geçmiş, Notlar, Bildirimler). **Geçmiş** kimin ne zaman ne yaptığını kendiliğinden yazar. **Notlar**a herkes not düşer; `@` ile birini anarsanız ona bildirim gider. **Bildirimler** o kayıt için gönderilen e-postaları gösterir. Dosya eklenebilen kayıtlarda dosyalar da sağda, sekmelerin altındadır.

## Servis kaydının durumları

Servis kaydının durumu başlıktaki renkli kutudan seçilir. Hazır gelen durumlar: Açık, İşlemde, Parça bekliyor, Müşteri onayı bekliyor, Tamamlandı, İptal edildi.

**Ayarlar > Teknik servis**te iki şey belirlenir:

1. **Durumlar:** kendi durumunuzu ekleyebilirsiniz ("Yerinde işlemde", "Test ediliyor" gibi). Her durumun bir sınıfı vardır (Açık, İşlemde, Beklemede, Tamamlandı, İptal); program fatura ve iptal kurallarını sınıfa göre uygular.
2. **Geçişler:** tabloda satırdaki durumdan sütundaki duruma geçilebiliyorsa kutu işaretlidir. Kayıttaki durum kutusunda yalnızca işaretli geçişler çıkar.

"İşlemde" cihazın nerede olduğunu söylemez: iş müşterinin yerinde de atölyede de işlemde olabilir. Cihazın yeri (atölyede, dış serviste, teslim edildi) kaydın **Atölye** kutusundaki düğmelerle değişir ve sağdaki **Akış** sekmesinde görünür.
