# Hukuki metin taslakları

Bu klasördeki dört metin **taslaktır**. Programın gerçekte ne yaptığına göre yazıldı, ama hukuki metin olarak bir hukukçu görmeden yayımlanmaz.

| Dosya | Yayımlandığı yer | Programda girildiği yer |
|---|---|---|
| `kullanim-kosullari.md` | `/kosullar`, kayıt formundaki onay kutusu | Firmalar > Tanıtım sayfası bilgileri > Kullanım koşulları |
| `aydinlatma-metni.md` | `/kvkk`, kayıt formundaki onay kutusu | aynı form > Kişisel verilerin korunması |
| `veri-isleme-sozlesmesi.md` | `/veri-isleme` | aynı form > Veri işleme sözleşmesi |
| `hizmet-taahhudu.md` | `/hizmet-taahhudu` | aynı form > Hizmet taahhüdü |

Alan boş bırakılırsa o sayfa "henüz yayımlanmadı" der ve tanıtım sayfasının altında bağlantısı çıkmaz.

## Yayımlamadan önce

1. **Köşeli parantezli yerleri doldurun:** şirket unvanı, adres, MERSİS ve vergi numarası, iletişim e-postası, telefon, yetkili mahkeme, sunucu sağlayıcısının adı.
2. **Hukukçuya gösterin.** Özellikle: yurt dışına aktarım (sunucu Almanya'da; Kişisel Verileri Koruma Kanunu'nun 9. maddesi), VERBİS kaydı gerekip gerekmediği, sorumluluk sınırı, yetkili mahkeme.
3. **Verdiğiniz sözlerin arkasında durabildiğinizden emin olun.** Hizmet taahhüdündeki oran, cevap süreleri ve yedek sözleri öneridir. Şu an eksik olanlar:
   - Yedeğin sunucu dışında kopyası yok. Taslak "ayrı bir yerde kopya" sözü veriyor; kopya kurulmadan o cümle yayımlanmaz.
   - Yedekten geri yükleme hiç denenmedi.
   - Destek saatleri ve cevap süreleri sizin kararınızdır.
4. **Yapay zekâ sağlayıcısının koşullarını doğrulayın.** Taslak, sağlayıcının gönderilen veriyi modelini eğitmek için kullanmadığını söylüyor; bu cümle sağlayıcının güncel ticari koşullarından doğrulanmalıdır.
5. "KVKK'ya uygun" sözü hiçbir metinde yazılmaz; uygunluk bir beyanla değil yapılanlarla sağlanır.

Programda bir şey değişirse (yeni bir alt işleyen, yeni bir veri türü, saklama süresi) ilgili taslak da güncellenir.

## 29 Aralık 2026'da eklenen veri türleri

Veri işleme sözleşmesi taslağına işlendi; hukukçuya ayrıca söylenmeli:

- **Çalışan adayları (İşe alım uygulaması):** ad, telefon, e-posta, adayın yazdığı metin, eklenen özgeçmiş. Herkese açık başvuru formunda aday bir onay kutusu işaretler ve onayın zamanı saklanır. Formda gösterilen bilgilendirme yazısını **programı kullanan firma** kendisi yazar (Ayarlar > İşe alım); o yazı firmanın kendi aydınlatma metnidir, Derlip'in metni değildir. Elenen adayın kaydı kendiliğinden silinmez; firma siler.
- **Bordro bilgisi (İnsan kaynakları):** çalışanın kimlik numarası, SGK sicil numarası, IBAN'ı ve ücreti. Yalnızca "Ücretleri ve bordro verilerini görür" izni olan görür; indirme denetim kaydına yazılır.
- **Performans değerlendirmeleri:** hedefler, puanlar, yorumlar.
- **Çalışma yeri planı:** kimin hangi gün ofiste, uzaktan ya da sahada olduğu.
- **Cihazda duran veri (satış noktası):** bağlantı yokken satış yapılabilsin diye ürün, müşteri adı ve ödeme yöntemi listesi ile gönderilmeyi bekleyen satışlar o tarayıcıda saklanır. Ortak kullanılan cihazda bunun bilinmesi gerekir.
