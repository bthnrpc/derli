# CLAUDE.md

Derli: teknik servis + stok + ön muhasebe + proje yönetimi + puantaj. Jira ve Odoo'nun sade, modüler, telefondan rahat kullanılan alternatifi. Çalıştırma ve ayarlar README.md'de.

**Her oturumun sonunda "Şu an neredeyiz" bölümünü güncelle.** Yeni oturum buradan devam eder.

## Şu an neredeyiz (19 Aralık 2026)

**Çekirdek ERP** (her firmada): Müşteriler, İnsan kaynakları (çalışan, organizasyon, puantaj, mesai, izin, özlük, zimmet), Stok, Satış ve alış, Finans (kasa, banka, nakit akışı, çek, kazanç, muhasebe), Projeler (plan, iş takibi, şablon), Ayarlar. **Sektör modülü:** Teknik servis (yerinde + atölye). Katman kuralı: `docs/moduller.md`.

- Arayüz kullanıcı isteğiyle baştan yapıldı: ana ekranda modül kartları, sol menü yok, tam genişlik, formlar ayrı sayfa (popup yok), grafikler ve filtreler. Bu kararlardan geri dönme.
- İlk commit dışındaki bütün işler (iş takibinden çekirdek ERP'ye, V7-V10) **henüz commit edilmedi**. Uzak repo yok.
- **Gerçek sistemde denenmedi:** Nilvera ve Uyumsoft e-Fatura, Mikro API, Logo XML. Nilvera, Uyumsoft ve Mikro herkese açık resmî belgelerine göre yazıldı ve taklit sunucuyla sınandı; Logo biçimi doğrulanmadı. Ayrıntı: `docs/entegrasyonlar.md`. Gerçek telefonda ve gerçek müşteri verisiyle de deneme yok.
- Yerel deneme: `admin`, `ofis`, `mehmet`, `ayse`; şifre `derli-demo`. Örnek veri sırayla `tools/demo.py`, `demo_proje.py`, `demo_ekip.py`, `demo_cekirdek.py`.
- Müşteri sunumu: https://claude.ai/artifact/7vJbRL24YV4BqNHK7Ehtgq. **Ekran görüntüleri eski arayüze ait, yenilenmeli.**

**Sıradaki iş (kullanıcı kararı, 19 Aralık 2026):** entegrasyonlara ara verildi, temel modüller sağlamlaştırılıyor; ilk müşteri (fotokopi firması) için boş kurulum paketi ve kılavuz hazır (`tools/kurulum/`, `docs/fotokopi-kurulum-ve-kullanim.md`; paketin jar'lı hali repo dışında `../derli-kurulum/`). Yapıldı: teklif, satışın faturadan ayrılması, Satış/Satınalma ayrımı, görünümlü yazdırma, e-posta + sunucuda PDF, Excel'den aktarım, imzalı servis formu. **Sırada, kullanıcının istediği yön: statik değil parametrik modüller.** İlk iş sözleşme türleri: `CONTRACT_TYPE` tanım listesi + `custom_field` varlığına `CONTRACT` eklemek (alanlar türe bağlanır, iş türlerindeki gibi), sonra aynı yapıyı atölye aşamalarına ve diğer firmaya bağlı yerlere yaymak; tanımlı alanlar liste süzgeci, sütun ve raporda da kullanılabilmeli. Ardından gerçek deneme (e-Fatura, gerçek SMTP hesabı, gerçek telefon, yazıcı çıktısı, pilot veri). Jira modülü ve Mattermost bildirimi "Entegrasyonlar" başlığında bekliyor. Modül haritası sunumu: https://claude.ai/artifact/LHpEEV2PYfJwG59RJPT99t

Kullanıcı kararları: entegrasyonlar popüler firmalara göre yapılır; fazla mesainin ücret mi izin mi olacağı seçmelidir. Beklenen: deneme için entegratör hesabı, pilotun pazar/tatil katsayısı.

## Ürün kararları

- **Parametrik tasarla (kullanıcı kararı, 19 Aralık 2026, kesin kural):** modüller statik değil dinamik olacak. Firmadan firmaya değişebilecek her şey (tür, aşama, durum, alan, liste) koda gömülmez; Ayarlar'dan tanımlanır. Yeni modül ya da özellik yazarken önce "bu firmaya göre değişir mi?" diye sorulur; değişiyorsa mevcut altyapıyla yapılır: tür için `definition` (yeni `Kind`), türe bağlı alan için `custom_field` (yeni varlık + `RecordAccess.typeId`), ekranda `ExtraCard`. Tanımlı alanlar liste süzgecinde, sütunda ve raporda kullanılabilmelidir (henüz kullanılamıyor, yapılacak). Para ve stok hesabına giren alanlar (tutar, miktar, KDV, sayaç) sabit kalır; parametrik olan sınıflandırma ve ek bilgidir. Örnekler: sözleşme türleri (V21, `CONTRACT_TYPE` + `CONTRACT` alanları), atölye aşamaları (V22, `WORKSHOP_STAGE` + `ticket.stage_id`; cihazın nerede olduğu, yani `custody`, teslim ve fatura kuralları ona bağlı olduğu için sabit kalır, aşama onun üstüne firmanın iş adımıdır). Tanımlı alanları listede kullanmak için `pages/Extra.tsx` `useExtraList(varlık)`: seçimli alanlar süzgeç ve gruplama seçeneği, bütün alanlar sütun olur (servis kayıtları ve sözleşmelerde bağlı; yeni listede de bağlanır).
- **Dağıtım (kullanıcı kararı, 19 Aralık 2026):** kimi müşteri ortak buluttan (online) kullanacak, kimi kendi sunucusuna kurduracak (on-prem); müşteriye özel uyarlama da yapılacak. Bu yüzden müşteriye özel her şey kod değil ayar ve tanım olmalı; müşteriye özel kod dalı açılmaz. On-prem için `tools/kurulum/`.
- **Online kullanım: firma başına ayrı veritabanı** (kullanıcı kararı; `tenant/Tenants`, `SignupController`, V23). `DERLI_TENANCY=true` ile açılır, kapalıyken (varsayılan) bir kurulum tek firmadır. Ayarlardaki veritabanı ana veritabanıdır (firma listesi `tenant` tablosu oradadır, ana alan adına o hizmet eder); `firma.<DERLI_DOMAIN>` adresine gelen istek o firmanın `derli_t_<ad>` veritabanına yönlenir. Kayıt (`/api/signup`, giriş ekranındaki "Yeni firma kaydı") veritabanını açar, şemayı kurar, ilk yöneticiyi yazar; açılışta bütün firma veritabanları yeni sürüme güncellenir. Oturum açıldığı firmaya bağlıdır, başka firmanın adresinde reddedilir (kullanıcı adları firmalar arasında aynı olabilir); süzgeç güvenlik süzgecinden önce çalışır. **Yeni kod yazarken:** bellekte firmalar arası paylaşılan önbellek tutulmaz, isteğin dışında (zamanlanmış iş) veritabanına dokunan kod firma seçmeden yalnızca ana veritabanını görür. Eksikler: yüklenen dosyalar ve şifre anahtarı firmalar arasında ortak klasörde (dosya adları rastgele olduğu için karışmaz ama ayrılmalı), açık internet kaydı için e-posta doğrulama ve kötüye kullanım koruması yok (`DERLI_SIGNUP_CODE` ile davet kodu var), firma kapatma/silme ve firma başına yedek ekranı yok, alan adı ve HTTPS kurulumu yapılmadı.

- İlk müşteri: fotokopi/yazıcı satış ve teknik servis firması. Proje modülünün ilk kullanıcı profili: mimarlık/mühendislik ofisi.
- Üç satış şekli, tek kod: müşterinin sunucusu, müşteriye özel bulut, ortak bulut (henüz yok). Her müşterinin veritabanı ayrıdır. Müşteriye özel kod dalı açılmaz; fark ayar veya modülle çözülür.
- Modüller müşteriyle anlaşmaya göre `DERLI_MODULES` ile açılır (`settings/Modules`); kapalı modülün sunucu uçları da çalışmaz. Yeni uç eklenince `NEEDS` listesine yazılır.
- **Çekirdek sektörü bilmez:** `service`, `device`, `contract` çekirdekten çağrılmaz (`ArchitectureTests`). Sektör ihtiyacı önce tanım, özel alan ve şablonla çözülür, sonra modül yazılır.
- **Sabit liste ve eşik koda gömülmez:** müşterinin değiştirebileceği her tür, birim, yöntem `definition` tablosunda; her sayısal eşik `app_settings`'te durur ve ilgili modülün ayar sayfasından yönetilir.
- Planlama, görev takibinden ayrı ve önceki bir aşamadır: adam-gün, sonradan katılan kişiler, birbirini bloklayan işler.
- Jira'dan aktarım kesin istek: kurumlara Jira'nın kendi sunucusunda çalışan sürümünün alternatifi olarak da satılacak.
- Genel muhasebe ve bordro yapılmaz; Logo/Mikro gibi programlara aktarılır. e-Fatura özel entegratörle yapılır.
- "Kovan" adı kullanılmaz (HAVELSAN'ın projesi var). Derli için marka sorgusu henüz yapılmadı.

## Yapı

`backend/src/main/java/com/derli/<modül>`: `customer` (cari dahil), `stock`, `device` (sayaç), `contract`, `service`, `billing`, `cheque`, `purchase` (alış, tedarikçi), `report` (kazanç), `integration` (e-Fatura, muhasebe), `plan`, `work` (proje, iş), `collab` (yorum, dosya), `staff` (puantaj, izin, özlük, organizasyon), `finance` (kasa, banka), `settings`, `dashboard`, `security`, `common`.
`frontend/src`: `api.ts` (istek + tipler), `ui.tsx` (ortak bileşenler), `format.ts` (sayı/tarih/etiket), `pages/`.

## Bozulmaması gereken kurallar

- Stok miktarı ve maliyeti yalnızca `StockService`, cari yalnızca `LedgerService` üzerinden değişir. Hareketler silinmez, ters kayıt atılır.
- Kasa ve banka yalnızca `MoneyService` üzerinden değişir; hangi hesaba yazılacağını ödeme yöntemi belirler.
- Atölyede cihaz ancak kayıt kapanınca ve yedek cihaz dönünce teslim edilir (`TicketService.custody`).
- Kapatılan ayın giriş çıkışı değiştirilemez; mesai izni yalnızca kapanışta kazanılır.
- Para `BigDecimal` / `numeric`; KDV oran bazında toplam matrahtan bir kez yuvarlanır (`InvoiceTotals`).
- Servis parçası eklendiği anda stoktan düşer, faturada ikinci kez düşmez (`movesStock=false`).
- `billing` modülü `service` ve `contract`'ı bilmez; iptal `InvoiceCancelled` olayıyla duyurulur.
- Teknisyen cari, fatura ve maliyet görmez. `/api` altında yeni uç varsayılan olarak ofis/yönetici ister (`SecurityConfig`).
- Çalışan tektir (`person`), servis ve proje oradan beslenir. `work_log` işe harcanan süredir, `attendance` işte geçen süredir; mesai yalnızca ikincisinden hesaplanır.
- `MEMBER` (Çalışan) rolü yalnızca üyesi olduğu projeyi ve kendi puantajını görür.
- **Yetki iki katmandır** (19 Aralık 2026). Tür (`AppUser.Role`: ADMIN, OFFICE, TECHNICIAN, MEMBER) kayıt düzeyini belirler ve koddaki kurallar ona bakar. Üstüne yöneticinin tanımladığı rol gelir (`access_role`, `security/Access.java`, `RoleController`): bölüm başına görmez / görür / düzenler. Bölümler: musteri, servis, stok, satis, finans, proje, ik. Tür üst sınırdır, teknisyen türündeki role finans açılamaz. Hazır dört rol değiştirilemez.
- **E-posta ve PDF** (`mail/MailController`, V20): giden sunucu Ayarlar → E-posta'dan girilir (kullanıcı kararı), şifre `common/Vault` ile şifreli durur ve hiçbir cevapta dönmez. Belge sunucuda XHTML'den PDF'e çevrilir (openhtmltopdf; Türkçe harf için DejaVu yazı tipi gömülür, `jasperreports-fonts` jar'ından). PDF çevirici CSS 2.1 bilir: yerleşim tabloyla. Fatura ve teklif/satış gönderilir; servis fişi henüz gönderilemez. Gerçek SMTP hesabıyla denenmedi.
- **Excel'den aktarım** (`pages/Import.tsx`, Ayarlar → Excel'den aktarım): Excel'den kopyalanıp yapıştırılır, başlığa göre sütun eşleşir, her satır normal kayıt ucuyla tek tek eklenir (ayrı sunucu kodu yok). Müşteri, ürün (açılış stoğuyla), cihaz.
- **İmza** (`pages/Signature.tsx`): telefonda çizilen imza servis kaydına "Müşteri imzası - ad - tarih.png" ekiyle kaydolur; fiş ve yerinde servis formu (`Receipt`) en son imzayı basar.
- **Satış faturadan ayrıdır** (19 Aralık 2026, kullanıcı kararı, Odoo'daki gibi; `sale/SaleService`, V19, ekran `pages/Sales.tsx`): önce teklif (TKL) ya da satış (STS) yazılır, teklif onaylanınca satışa döner, **fatura ayrı adımdır** ("Fatura oluştur"). Stok satış onaylanırken düşer ve kayıt başına kapatılabilir (eski kayıt girişi: stok değişmez, fatura oluşmaz). Satıştan üretilen fatura stoğa bir daha dokunmaz (`movesStock=false`), maliyeti satış satırından alır. Fatura kesilmeyecek satış `DONE` ("Tamamlandı") olarak kapatılır ve fatura bekleyenlere girmez; bu, stoktan düşmekten bağımsızdır (kullanıcı kararı) ve yeniden açılabilir. Faturası olan satış iptal edilemez. Faturalar listesinden doğrudan satış girişi kaldırıldı.
- **Satış ve Satınalma iki ayrı uygulamadır**: yetki alanları `satis` (teklif, satış, fatura) ve `satinalma` (alış faturası, tedarikçi). Anlaşma modülü hâlâ tek (`satis`); satış, satınalma ve finansın üçü de kapalıysa modül görünmez.
- **Şirket ve şube** (19 Aralık 2026, `org/`, `common/BranchScope`, V12): her kurulumda en az bir şirket ve bir şube vardır; tek şubede kullanıcı bunu hiçbir yerde görmez. Müşteri ve ürün ortaktır. Şubeye bağlı olanlar: ticket, invoice, purchase, cheque, money_account (`branch_id`). Arayüz seçili şubeleri `X-Derli-Sube` başlığında yollar; yeni kayıt ilk seçili şubeye yazılır, listeler `BranchScope.sees` ya da `(:allBranches or x.branch_id in (:branches))` ile süzülür. Kullanıcının görebildiği şubeler `app_user_branch`tedir, boşsa hepsi.
- **Şube stoğu** (V14): `product.stock_qty` şirket toplamıdır, `branch_stock` şubelere dağılımıdır, ortalama maliyet ortaktır. `StockService` her hareketi seçili şubeye işler, çıkışta o şubenin stoğuna bakar; `transfer` toplamı değiştirmez. Ürün sayfasında şube dağılımı ve Transfer yalnız birden fazla şube varken görünür.
- Şube kısıtlı kullanıcı başka şubenin servis, fatura, alış ve çek kaydını kimliğiyle de açamaz (`BranchScope.guard`). Satırında `branchId` olan her `Table` birden fazla şube varken "Şube" sütununu kendisi ekler. Şube seçiliyken ürün listesi o şubenin miktarını gösterir (`hereQty`), ana ekran servis sayıları ve kasa toplamı şubeye göre süzülür.
- Şubede **henüz yok**: çalışan şubeye bağlı değil, kazanç raporu ve azalan stok uyarısı şubeye göre süzülmüyor, faturada şirketin kendi vergi bilgisi ve ayrı numara serisi kullanılmıyor.
- **Jira modülü ayrı bir uygulamadır** (19 Aralık 2026, kullanıcı kararı; `work/JiraLive`, ekran `pages/jira/Jira.tsx`, adres `/jira`): Derli'nin kendi projelerine karışmaz, doğrudan Jira üzerinde çalışır ve Derli'ye kayıt yazmaz. Proje listesi, işler (filtre, gruplama), özet pastaları, iş ayrıntısı; durum geçişi, atama, yorum ve yeni iş Jira'ya yazılır. Proje ancak "Derli'ye aktar" denirse `JiraImport` ile Derli'ye taşınır ve oradan sürer.
- Jira bağlantısının standart yolu **OAuth 2.0 (3LO)**, kullanıcının diğer Jira projesindeki gibi: `/api/jira/oauth/start` → Atlassian onayı → `/api/jira/oauth/callback`; `state` oturumda doğrulanır, erişim ve yenileme anahtarı AES-GCM ile şifreli durur (şifre anahtarı `files-dir/.jira-anahtar`), süresi dolan anahtar kendiliğinden yenilenir, çağrılar `api.atlassian.com/ex/jira/{cloudId}` üzerinden gider. İstemci kimliği ve sırrı kurulumda `DERLI_JIRA_CLIENT_ID` / `DERLI_JIRA_CLIENT_SECRET` ile verilir; Atlassian Developer Console'a dönüş adresi `<DERLI_BASE_URL>/api/jira/oauth/callback` yazılır. OAuth tanımlı değilse API anahtarıyla bağlanılır. **Gerçek Atlassian ile denenmedi** (`JiraOAuthTests`, `JiraTests` taklit sunucuyla).
- **Jira aktarımı** (`work/JiraImport`, `JiraController`, V13 ve V15, ekran `/projeler/jira`): Jira Cloud REST v3, e-posta + API anahtarı; bağlantı bilgisi saklanmaz. Bağlanınca iş tipleri ve alanlar Jira'dan okunur (`/jira/discover`), kullanıcı ad yazmaz. Proje ya bir Jira projesinin tamamıdır ya da seçilen iş tipindeki her iştir (kullanıcının kurgusunda Workstream). İş tipi → iş türü, durum → `project_status`, tek seçimli alan → o iş türüne bağlı CHOICE alan, çok seçimli → TEXT alan, kökün seçim alanları → proje alanı, sayı alanı → ilerleme, yorum, ek (25 MB'a kadar), bağlantı, durum ve atama geçmişi. `(project_id, jira_key)` ile yeniden aktarım günceller. **Gerçek Jira ile denenmedi**, taklit sunucuyla sınandı (`JiraTests`).
- Yeni bir `/api/...` ucu eklenince `Access.PATHS`'e bölümü yazılır; yazılmazsa uç yetki denetimine girmez. GET "görür", diğer her şey "düzenler", DELETE ve `/cancel` ile biten adres "siler" (FULL, V16) ister.
- `/auth/me` `modules` yalnızca kullanıcının görebildiği modülleri döner, `access` bölüm düzeylerini. Arayüzde `can(me, bölüm)` ve `canWrite`; yalnız gören kullanıcıda `data-readonly` ile "Yeni" ve kaydet düğmeleri gizlenir. Asıl denetim sunucudadır.
- GİB'e gönderilmiş fatura, entegratörde iptal edilip işaretlenmeden iptal edilemez. Gönderim sonucu belirsizse fatura `SENDING` kalır, kendiliğinden yeniden gönderilmez.
- Yüklenen dosya diskte rastgele adla durur (`DERLI_FILES_DIR`), erişim bağlı olduğu kayda göre denetlenir.
- Uygulanmış Flyway dosyası değiştirilmez, yeni numaralı dosya eklenir.

## Arayüz

- Belge yazdırma ve görünüm seçimi açılır pencerededir (`doc.tsx` `PrintButton`, kullanıcı kararı 19 Aralık 2026; kayıt formları yine ayrı sayfa). Beş görünüm: Sade, Kutulu, Kalın, Çizgili, Şerit; seçim tarayıcıda hatırlanır. PDF tarayıcının yazdırma penceresinden alınır, sunucuda PDF üretimi henüz yok. Teklif, satış ve faturada var; servis fişi ve alışa da eklenmeli.
- Önce telefon: dokunma alanı en az 44px, input yazısı 16px, ana eylem altta (`dock`), form `FormPage` ile ayrı sayfada açılır. Alt sayfa `useSub` ile adrese yazılır, geri tuşu çalışır. Küçük pencere yalnızca `ConfirmButton` onayında kullanılır.
- Yerel `<select>` kullanılmaz: `select.tsx` (`Dropdown`, `PickButton`, `Menu`), uzun listede arama kendiliğinden çıkar, telefonda alttan açılır. Müşteri/ürün/cihaz için `Picker`.
- **Kayıt baktığın yerde düzenlenir** (`inline.tsx`): değere tıklanır, Enter veya dışarı tıklama kaydeder, Esc vazgeçer. Ayrı form sayfası yeni kayıt ve çok alanlı işlemler içindir. Şu an iş sayfasında var; müşteri, cihaz ve çalışan kartına da taşınmalı.
- Pano sürüklemesi `drag.tsx`: bırakılacak yer çizgiyle, sütun üst kenar rengiyle gösterilir.
- Görünüm: koyu petrol üst çubuk, açık zemin, modülün kendi rengi vurgu (`--accent`). Siyah dolgu kullanılmaz. Varsayılan açık temadır; koyu tema Hesabım ekranından seçilir, cihazın ayarı kendiliğinden uygulanmaz.
- **Her modülde aynı iskelet** (kullanıcı alışkanlığı için, 18 Aralık 2026): üst çubuk, altında tek satırlık yapışık şerit (arama-filtre kutusu ve sağda eylem düğmeleri), sonra liste. Liste sayfasında masaüstünde sayfa başlığı gösterilmez, çünkü üst çubuk zaten modülü ve seçili menüyü gösterir; telefonda başlık görünür. Ayrıntı ve form sayfasında şeritte geri oku ve başlık durur. Sayfanın sağına "Ayarlar" düğmesi konmaz. Yeni liste sayfası bu kalıbın dışına çıkmaz.
- **Sade ol** (kullanıcı ısrarla istedi): küçük yükseklikler, tek satır, tekrar eden başlık ve düğme yok. Form ve dar sayfalar ortalanmaz, soldan başlar.
- Şerit beyazdır, gövdeden çizgiyle ayrılır. Arama kutusu ortada ve dardır (en çok 460px); solunda sayfanın düğmeleri ("Yeni ..."), sağı ileride eklenecekler için boştur. Filtre düğmesi yazısızdır: simge ve açılır oku.
- Arama, filtre, gruplama ve kayıtlı filtre tek kutudadır: `filter.tsx` `FilterBox`. Seçili filtre kutuda etiket olur, "Filtreler" üç sütunlu küçük paneli açar: Filtreler, Grupla, Kayıtlı (o anki filtre ve gruplamayı birlikte kaydeder). Gruplama `groupBy` + `Table`'ın `group` alanı. Kayıtlı filtreler tarayıcıda saklanır (sunucuda değil). Ayrı `Chips`/`Select` filtre satırı yazılmaz; `Chips` yalnızca görünüm ve dönem seçimi içindir.
- Şerit masaüstünde üst çubuğun altına yapışır (`.page-top`); telefonda yalnızca filtre kutusu yapışır.
- Listeden açılan kayıtta başlıkta "3 / 27" ve önceki/sonraki okları çıkar (`rememberList`, `Table` kendisi yapar). Kart ya da pano listesi yazarken `rememberList` elle çağrılır.
- Her modülün üst menüsünün son maddesi kendi **Ayarlar**ıdır (`/ayarlar/<bölüm>`). Listesi olan menü maddesinin üstüne gelince alt menü açılır: "... listesi" ve "Yeni ..." (`modules.tsx` `NavDef`). Yeni liste eklenince alt menüsü de eklenir.
- Sol üstteki kutucuk: üstüne gelince açık uygulamalar açılır, tıklanınca ana ekrana gider. Menünün başında "Ana ekran" düğmesi durur. Menü yalnızca fareyle açılır, odakla açılmaz (pencereye dönünce kendiliğinden açılıyordu). Uygulama ve sektör paketi kataloğunun adı "Mağaza"dır; ayrı bir modül kutusudur, Ayarlar'ın altında değildir. Üst çubukta modüle özel düğme ("Servis aç" gibi) durmaz.
- **Kurumsal görünüm** (19 Aralık 2026, kullanıcı ısrarla istedi): köşe yuvarlaklığı en çok 4px (düğme, kutu, kart 3-4px; yalnız kişi baş harfi ve nokta yuvarlak). Yazı bilgisayarda 14px, telefonda 15px köküyle; bilgisayarda düğme ve giriş 36px, küçük düğme 32px. Telefonda dokunma alanı 44px kalır. Açılan menüler dar ve sıkıdır (satır 32px), büyük yuvarlak kutu kullanılmaz.
- Üst menüde açık olan madde alt çizgiyle, alt menüde açık olan sayfa sol çizgi ve vurgu rengiyle işaretlenir (`NavLink end`).
- Telefonda alt menü yoktur. Üst çubukta solda menü düğmesi (soldan açılır: Ana ekran, modülün sayfaları ve alt sayfaları, uygulamalar), sağda arama, bildirim, hesap (sağdan açılır). Genel arama sayfa değil paneldir, bulunulan sayfa kaybolmaz.
- Şerit düzeni her boyutta aynıdır: solda "Yeni ..." düğmeleri, sağda görünüm simgeleri (`Page`in `views` alanı: liste, pano, takvim, özet). Telefonda arama kutusu sağdaki büyüteçle açılıp kapanır, üstündeki sayı seçili filtre sayısıdır. Bilgisayarda kutu ortadadır, etiket eklendikçe yana büyür, yer kalmayınca alt satıra iner. Ana ekranda uygulamalar dört sütun simgedir, uyarısı olan kırmızı nokta taşır.
- Bildirim ve hesap sayfaya gitmez: bilgisayarda sağ üstte açılan kutu, telefonda sağdan kayan paneldir (`App.tsx` `panel`).
- **Ana ekran kişiye özeldir** (`pages/Home.tsx` `WIDGETS`): kullanıcı kutu ekler, çıkarır, sıralar; uygulamalar da bir kutudur ve kaldırılabilir. Her kutu başlığındaki okla küçültülür (tarayıcıda saklanır). Dizilim tarayıcıda saklanır (sunucuda değil). Pasta grafik `charts.tsx` `Donut`. Yeni özet ya da grafik ana ekrana sabit konmaz, `WIDGETS`e kutu olarak eklenir.
- `/uygulamalar`: kategorili uygulama ve sektör paketi kataloğu (`pages/Apps.tsx`); "Yakında" yazanlar yazılmamıştır, katalog yalnızca bilgi verir, modül açıp kapatmaz.
- Sol menü yalnızca kategori gezmek gereken yerde (Uygulamalar) ve yalnızca geniş ekranda kullanılır; ana gezinme üst çubuktadır.
- Sayfa görünümleri arası geçiş `Tabs`.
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
