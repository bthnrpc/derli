# Google İşletme Profili: başvuru ve kurulum

Derlip'in müşterilerinin Google yorumlarını cevaplaması, gönderi atması ve istatistik görmesi için Google'ın **Derlip'e** (kurulumu işleten şirkete) bir kez izin vermesi gerekir. İzin gelene kadar yalnızca "müşteriden yorum isteme" çalışır (o Google izni istemez).

Kaynak: Google'ın geliştirici sayfaları (developers.google.com/my-business: "Prerequisites", "Basic setup", "FAQ"), Aralık 2026'da okundu. Google koşulları değiştirebilir; başvurmadan önce sayfaya bir kez bakın.

## 1. Başvurmadan önce elinizde olması gerekenler

- Şirketin bir **Google hesabı** (kişisel hesap yerine şirket adına açılmış bir hesap önerilir; proje ona bağlı kalır).
- Bu hesabın **sahibi ya da yöneticisi olduğu, doğrulanmış ve en az 60 gündür açık** bir Google İşletme Profili (kendi şirketinizin profili ya da yönettiğiniz bir müşterinin profili).
- Profilde yazılı, çalışan bir **internet sitesi** (derlip.com). Profilin bilgileri eksiksiz ve güncel olmalı; inceleme buna bakıyor.
- Sitede **gizlilik metni ve kullanım koşulları** sayfaları (izin ekranında bağlantıları istenir). Bunlar şu an boş; başvurudan önce yazılmalı.

## 2. Google Cloud projesi açma

1. https://console.cloud.google.com adresine şirket hesabıyla girin.
2. Üstten **Proje seç > Yeni proje**; ad: "Derlip". Oluştur.
3. Projenin ana sayfasındaki "Proje bilgisi" kutusundan **proje numarasını** (Project number) kopyalayın; başvuru formu bunu sorar.

## 3. Erişim başvurusu

1. Form: https://support.google.com/business/contact/api_default ("GBP API contact form").
2. Açılır listeden **"Application for Basic API Access"** seçin.
3. İstenen bilgileri doldurun: proje numarası, şirket, internet sitesi, ne yapacağınız. Açıklama için öneri (İngilizce yazın):
   > Derlip is a business management (ERP) platform for small service and trade companies in Türkiye. Our customers connect their own Google Business Profile so they can read and reply to reviews, publish posts, see performance metrics and keep their business information up to date from the same screen where they run their daily operations. Each merchant authorizes access to their own profile via OAuth; we do not access profiles without the owner's consent.
4. **E-posta adresi, profilin sahibi ya da yöneticisi olan hesabın adresi olmalı.**
5. Gönderin. Google'a göre başvurular **14 gün içinde** incelenir; sonuç e-postayla gelir.

**Onaylandığını nasıl anlarsınız:** Cloud Console'da projenin kota sayfasında İşletme Profili arayüzlerinin kotası **0** ise onaylanmamıştır, **dakikada 300** ise onaylanmıştır. Reddedilirse eksik koşulu tamamlayıp yeniden başvurulur.

## 4. Onaydan sonra: arayüzleri açma

Cloud Console > **API'ler ve Hizmetler > Kitaplık**'tan şunları tek tek bulup **Etkinleştir** deyin ("Google My Business API" yalnızca onaydan sonra görünür):

- Google My Business API (yorumlar ve gönderiler)
- My Business Account Management API (hesaplar)
- My Business Business Information API (işletme bilgileri)
- Business Profile Performance API (istatistik)

Google'ın listesindeki diğerleri (Notifications, Verifications, Place Actions, Lodging) Derlip'in şu anki ekranı için gerekmez.

## 5. Bağlantı anahtarını (OAuth) oluşturma

1. **API'ler ve Hizmetler > OAuth izin ekranı:** kullanıcı türü "Harici"; uygulama adı "Derlip", destek e-postası, logo, **ana sayfa, gizlilik metni ve kullanım koşulları bağlantıları**; yetkili alan adı `derlip.com`. Kapsam olarak `https://www.googleapis.com/auth/business.manage` ekleyin.
2. **Kimlik bilgileri > Kimlik bilgisi oluştur > OAuth istemci kimliği:** tür "Web uygulaması". **Yetkili yönlendirme adresi** tam olarak şu olmalı:
   `https://derlip.com/api/public/google/callback`
   (Firmaların kendi adresleri ayrıca yazılmaz; Derlip dönüşü ana adresten alıp firmanın adresine kendisi aktarır.)
3. Oluşan **istemci kimliği** ve **istemci gizli anahtarı** sunucuya yazılır: `/opt/derli/.env` içine

   ```
   DERLI_GOOGLE_CLIENT_ID=...
   DERLI_GOOGLE_CLIENT_SECRET=...
   ```

   sonra uygulama yeniden başlatılır. Bu iki değeri yazan kişi sizsiniz; sohbete yapıştırılmaz.
4. İzin ekranı "Test" durumundayken yalnızca eklediğiniz deneme kullanıcıları bağlanabilir. Herkesin bağlanabilmesi için **"Yayınla"** deyin; Google bu kapsam için ayrıca uygulama doğrulaması isteyebilir (Google'ın geliştirici sayfalarında bu açık yazmıyor; izin ekranı yönlendirir).

## 6. Deneme

1. Derlip'te yönetici olarak **Ayarlar > Google İşletme Profili > Google ile bağlan**.
2. Profilin sahibi olan Google hesabıyla izin verin, profili seçin.
3. "Yorumları al", bir yoruma cevap, bir gönderi, İstatistik ve İşletme bilgileri sekmelerini deneyin.

Bu adımlar Google onayı olmadan denenemedi; ilk denemede küçük düzeltmeler çıkması olasıdır.

## Onay beklerken çalışan kısım

Ayarlar > Google İşletme Profili > **Yorum bağlantısını gir** (Google profilinizde "Yorumları oku > Daha fazla yorum al > paylaş" ile kopyalanır), sonra Ayarlar > Otomasyon'da "Servis tamamlanınca Google yorumu iste" ya da "Fatura kesilince Google yorumu iste" kuralını açın. Bu Google izni istemez; yalnızca e-posta gönderim hesabı girilmiş olmalıdır.
