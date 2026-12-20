# Derlip: kurulum ve kullanım kılavuzu

Fotokopi, yazıcı satışı ve teknik servis yapan firma için hazırlanmıştır. İki bölümdür: kurulumu yapan kişi için **Kurulum**, firmada programı kullananlar için **Kullanım**.

Paket boş gelir: içinde örnek müşteri, ürün ya da kayıt yoktur. İlk çalıştırmada yalnızca bir yönetici hesabı oluşur.

---

## 1. Kurulum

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

Sol üstteki kutucuğa tıklayınca ana ekran açılır. Aşağıdakileri sırayla yapın; hepsi **Ayarlar** uygulamasındadır.

1. **Genel:** firma adı, adres, vergi dairesi ve numarası, telefon. Bu bilgiler fişlerin ve faturaların üstüne basılır.
2. **Kullanıcılar:** her çalışan için bir kullanıcı açın. Rol seçin:
   - *Ofis:* her şeyi görür, kayıt açar, fatura keser.
   - *Teknisyen:* yalnız kendine atanan servis kayıtlarını ve kendi mesaisini görür; para bilgisi görmez.
   - *Yönetici:* ayarları ve kullanıcıları da yönetir.
3. **Roller ve yetkiler:** hazır roller yetmiyorsa kendi rolünüzü tanımlayın. Her bölüm için "Görmez, Görür, Düzenler, Siler" seçilir.
4. **Teknik servis, Stok, Satış:** servis türleri, ürün türleri, ödeme yöntemleri gibi listeler. Hazır gelenleri firmaya göre düzeltin.
5. **E-posta:** faturayı ve teklifi müşteriye programdan göndermek için giden sunucu bilgileri. Bilgileri e-posta sağlayıcınız verir. Gmail ve Outlook'ta normal şifre değil "uygulama şifresi" gerekir. Kaydettikten sonra **Dene** ile kendinize deneme iletisi gönderin.
6. **Excel'den aktarım:** elinizdeki müşteri, ürün ve cihaz listelerini toplu ekleyin. Sıra önemlidir: **önce müşteriler, sonra ürünler, en son cihazlar** (cihaz müşteriye bağlanır).
   - Excel'de başlık satırıyla birlikte hücreleri seçin, kopyalayın, ekrandaki kutuya yapıştırın.
   - Tanınan başlıklar ekranda yazar. Sütun sırası önemli değildir.
   - Hatalı satır atlanır, nedeni satır numarasıyla gösterilir; düzeltip yalnızca o satırları yeniden yapıştırabilirsiniz.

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

### 3.4 Servisin faturası

Tamamlanan ücretli servis **Kayıtlar** ekranında "Fatura bekliyor" süzgecinde görünür. Kaydın sayfasındaki **Fatura taslağı oluştur** işçiliği ve parçaları taslak faturaya çevirir. Garanti ya da sözleşme kapsamındaki işlerde kapsam dışı kalan kalemler faturaya girer.

### 3.5 Satış: teklif, satış, fatura

Yazıcı, toner ya da başka ürün satarken **Satış → Satışlar**.

1. **Yeni teklif:** müşteriye fiyat verirken. Stok ve müşterinin borcu değişmez.
2. Müşteri kabul edince teklifin sayfasında **Onayla**: teklif satışa döner, ürünler stoktan düşer.
3. Teklifsiz doğrudan satış için **Yeni satış**.
4. Satışın sayfasında **Fatura oluştur**: taslak fatura açılır. Fatura ayrı bir adımdır; basmazsanız oluşmaz.
5. Taslak faturada **Kesinleştir** denince fatura numara alır ve müşterinin borcuna yazılır.

**Fatura kesilmeyecek satış:** Yeni satış ekranında "Fatura kesilmeyecek" kutusunu işaretleyin ya da satışın sayfasında **Faturasız tamamla** deyin. Satış "Tamamlandı" olur ve fatura bekleyenler listesine girmez; sonradan **Yeniden aç** ile fatura kesilebilir. "Ürünleri stoktan düş" kutusu bundan bağımsızdır: ürün stoktan zaten çıkmışsa kapatırsınız.

### 3.6 Belgeyi yazdırma ve e-postayla gönderme

Teklif, satış ve faturada **Yazdır / PDF** düğmesi bir pencere açar.

- Üstten görünüm seçilir: Sade, Kutulu, Kalın, Çizgili, Şerit.
- **Yazdır** yazıcıya gönderir.
- **PDF indir** belgeyi dosya olarak verir.
- **E-postayla gönder** belgeyi PDF ekiyle müşteriye yollar. Müşteri kartında e-posta adresi varsa kendiliğinden gelir.

### 3.7 Tahsilat

Müşterinin sayfasında, faturada ya da satışın sayfasında **Tahsilat gir**. Tutar, tarih ve ödeme yöntemi yazılır. "Hangi fatura ya da iş için?" alanında müşterinin açık faturası, satışı ya da servis kaydı seçilebilir; faturadan ya da satıştan açılırsa kendiliğinden seçili gelir.

- Seçilirse tahsilat o faturanın ya da işin borcunu kapatır.
- Henüz faturalanmamış bir satış ya da servis işi seçilirse ön ödeme olur; fatura kesilince ona sayılır.
- Seçilmezse en eski borçtan düşülür.
- Çek ya da senet aldıysanız aynı ekrandaki bağlantıdan çek girişine geçin; çek de aynı faturaya ya da işe bağlanır. Çek karşılıksız çıkarsa o borç yeniden açılır.

Tahsilat ödeme yöntemine bağlı kasaya ya da bankaya işlenir. Faturasız tamamlanan satış da müşteriye borç yazar; tahsilatı girilince kapanır.

### 3.8 Bakım ve kopya başı sözleşmeleri

**Teknik servis → Sözleşmeler → Yeni sözleşme.** Önce sözleşme türü seçilir: Kopya başı, Bakım, Kiralama hazır gelir; kendi türlerinizi ve her türe özel bilgi alanlarını (örneğin "Bakım sıklığı") **Ayarlar → Teknik servis** bölümünden tanımlarsınız. Türe özel alanlar sözleşmeyi kaydettikten sonra sayfasındaki "Ek bilgiler" kartından doldurulur. Sonra cihaz, başlangıç ve bitiş tarihi, aylık sabit ücret, ücrete dahil siyah-beyaz ve renkli kopya sayısı, aşan kopyanın fiyatı girilir; servis işçiliğinin, parça ve tonerin dahil olup olmadığı işaretlenir. Yalnızca bakım sözleşmesi yapıyorsanız kopya sayılarını ve aşım fiyatını sıfır bırakıp aylık ücreti yazmanız yeter.

Her ay sayaç okunur, program dahil sayfayı düşer, aşımı hesaplar ve o ayın faturasını çıkarır. Ana ekranda "bu ay faturalanacak sözleşme" sayısı görünür. Sözleşmeli cihaza açılan servis kaydı "sözleşme kapsamında" olarak açılır.

### 3.9 Stok

- **Stok → Ürünler:** stok kodu, ürün adı, satış fiyatı, uyarı sınırı.
- Ürünün sayfasında **Stok girişi** (gelen mal), **Sayım** (raftaki gerçek sayı).
- Stok uyarı sınırına inen ürün ana ekranda "Azalan stok" kutusunda görünür.

### 3.10 Satınalma

**Satınalma → Alışlar → Yeni alış.** Tedarikçinin faturası girilir: ürünler stoğa girer, tutar tedarikçiye borç yazılır. Tedarikçiler aynı uygulamadadır.

### 3.11 Finans

- **Kasa ve banka:** hesaplar, hareketler, önümüzdeki haftaların nakit akışı.
- **Çek ve senet:** alınan çekler ve vadeleri.
- **Kazanç:** aylık gelir, maliyet ve kazanç.

### 3.12 Ana ekran

Her kullanıcı kendi ana ekranını düzenler: sağ üstteki **Ana ekranı düzenle** ile kutu eklenir, çıkarılır, sıralanır. Kutular başlığındaki okla küçültülür.

### 3.13 Telefonda

Aynı adres telefonda da açılır. Sol üstteki üç çizgi menüyü, sağ üstteki büyüteç aramayı, zil bildirimleri açar. Teknisyen kendi işlerini görür, parça ve süre ekler, müşteriye imza attırır.

---

## 4. Bilinmesi gerekenler

Bu sürümde aşağıdakiler **gerçek ortamda henüz denenmedi**. Firmada ilk hafta bunları birlikte denemek gerekir:

| Konu | Durum |
|---|---|
| e-Fatura / e-Arşiv gönderimi | Kurulu değil. Faturalar programda kesilir; resmî e-Fatura için entegratör hesabı (Nilvera ya da Uyumsoft) alınıp ayrıca bağlanması ve denenmesi gerekir. O zamana kadar resmî fatura mevcut yönteminizle kesilmelidir |
| E-posta gönderimi | Belgenin PDF'e çevrilmesi denendi. Gerçek bir e-posta hesabıyla gönderim firmada "Dene" düğmesiyle sınanmalıdır |
| Gerçek telefon ve tablet | Telefon ekranı boyutunda denendi, gerçek cihazda denenmedi. İmza ekranı özellikle gerçek telefonda sınanmalıdır |
| Yazıcı çıktısı | Ekranda denendi, kâğıda basılmadı. Kenar boşlukları yazıcıya göre değişebilir |
| Firma dışından bağlantı | Yok. Yalnızca firmanın kendi ağında çalışır |
| Kurulum | Paket bu kılavuzdaki adımlarla boş bir veritabanında açılıp giriş yapılarak doğrulandı; `baslat.bat` ve `yedekle.bat` dosyalarının kendisi başka bir bilgisayarda çalıştırılarak denenmedi |

## 5. Sorun giderme

| Belirti | Çözüm |
|---|---|
| `baslat.bat` "Docker bulunamadı" diyor | Docker Desktop kurulu ve açık olmalı |
| "Veritabanı başlatılamadı" | Docker Desktop'ın simgesi yeşil mi? Değilse açılmasını bekleyip yeniden deneyin |
| Tarayıcıda sayfa açılmıyor | Siyah pencere açık mı? Kapandıysa `derli.log` dosyasının son satırlarına bakın |
| Giriş yapılamıyor | Kullanıcı adı ve şifre büyük-küçük harfe duyarlıdır. Yönetici şifresi unutulduysa kurulumu yapan kişiye başvurun |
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
