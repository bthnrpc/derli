# Yol haritası

**Hazır:** çekirdek ERP ve teknik servis sektörü ([moduller.md](moduller.md)); planlama ([planlama-hesabi.md](planlama-hesabi.md)), iş takibi, şablon ve özel alanlar ([proje-modulu.md](proje-modulu.md)), insan kaynakları ([calisanlar-ve-mesai.md](calisanlar-ve-mesai.md)), atölye kabul-teslim.

**Yazıldı, gerçek sistemde denenmedi:** Nilvera, Uyumsoft, Mikro, Logo ([entegrasyonlar.md](entegrasyonlar.md)).

1. **Jira modülünün kalanı (ara verildi, temel modüllerden sonra):** ayrı Jira modülü, OAuth 2.0 bağlantısı, Jira üzerinde izleme ve yönetme, Derli'ye aktarma yapıldı (19 Aralık 2026). Sırada: gerçek Atlassian hesabıyla deneme (şart), Jira'da şablondan proje açma, ağırlıklı tamamlanma oranı, zaman ve iş yükü raporları, Excel/ZIP dışa aktarım, işin alanlarını (özel alanlar, tarih, açıklama) Jira'da düzenleme
2. **Pilot ihtiyaçları:** imzalı servis formu ve PDF, Excel'den müşteri/cihaz/stok aktarımı
3. **Yönetici raporu:** proje ve kazanç özeti, PDF/Excel
4. **Proje maliyeti:** kişi maliyeti ve bütçe karşılaştırması
5. **İmzalı lisans dosyası**
6. **Çok müşterili bulutun kalanı:** firma başına ayrı veritabanı, kayıt ve alt alan adına göre yönlendirme yapıldı (19 Aralık 2026). Eksik: gerçek alan adı ve HTTPS, e-posta doğrulamalı kayıt ve kötüye kullanım koruması, firma başına dosya klasörü, firma kapatma ve yedek ekranı, firmayı buluttan on-prem'e taşıma aracı, kullanım ve ücret takibi
7. **Kişisel ayarları sunucuda saklama:** ana ekran dizilimi ve kayıtlı filtreler bugün tarayıcıda duruyor, başka cihazda görünmüyor
8. **Detaylı planda gerçekleşen:** satır satır gerçekleşen yüzde, gerçek tarih ve sapma günü; zaman çizelgesinde planlanan çubuğun altında gerçekleşen
9. **Mesajlaşma (belki, sonra):** Odoo'daki gibi kanal ve birebir yazışma. Bugün yalnızca kayıt üstü yorum ve bildirim var
10. **Sektör paketi:** kurulumda "sektörünü seç" deyince tanım listeleri, iş türleri, proje şablonları ve modül seçimi hazır gelir. Sonradan etkinleştirilirse yalnızca ekler, var olan veriye dokunmaz. Katalog ekranı hazır (`/uygulamalar`), paketin kendisi yok
11. **Şubenin kalanı:** çalışanın şubesi, kazanç raporu ve azalan stok uyarısının şubeye göre süzülmesi, faturada şirketin kendi vergi bilgisi ve numara serisi
12. **Yetkinin kalanı:** ofis türünde "yalnız kendi kaydı", yalnız gören kullanıcıda sayfa içindeki bütün düzenleme düğmelerinin gizlenmesi
13. **GİB portalına yükleme:** entegratörsüz firmalar için faturayı UBL-TR XML olarak indirme (GİB e-Fatura Portalı hazır XML kabul ediyor; e-Arşiv Portalı için resmî toplu yükleme bulunamadı, önce GİB kılavuzundan doğrulanmalı)
14. **Mattermost bildirimi (entegrasyon, sonra):** kendi sohbetimizi yazmak yerine seçilen bildirimler (yeni servis kaydı, acil iş, izin talebi) Mattermost kanalına gelen web kancasıyla gönderilir; adres Ayarlar'a yapıştırılır
15. **Kontakları birleştirme:** müşteri ve tedarikçi bugün ayrı kart; aynı firma ikisi birden olabiliyor (Odoo'daki Kontaklar gibi tek kart, iki rol)
16. **Parametrik modüller (kullanıcının istediği yön):** sözleşme türleri ve türe bağlı alanlar; atölye aşamalarının tanımlanabilir olması; tanımlı alanların liste süzgecinde, sütunda ve raporda kullanılması
17. **Odoo'dan alınabilecekler (menü karşılaştırması, 19 Aralık 2026):** satışta "faturalanacaklar" ayrı listesi (bizde süzgeç olarak var), müşteriye ve tedarikçiye iade / fiyat farkı faturası, fiyat listeleri (müşteri grubuna göre fiyat), ürün varyantları, satış temsilcisi ve ekibi bazında rapor, tedarikçi fiyat listesi ve alım teklif talebi, seri numarası ve parti takibi, stok hareket analizi ve konum (raf) raporu, otomatik tedarik önerisi (bizde azalan stok önerisi var), müşteri ve tedarikçi ödemeleri için ayrı liste, satış ve satınalma için ayrı raporlama sayfası
18. **Kayıt geçmişinin kalanı:** Geçmiş ve Notlar bölümü satış, fatura, müşteri ve sözleşmede yapıldı (19 Aralık 2026). Kalan: alış ve cihaz sayfaları, servis kaydı ve işteki eski geçmişin aynı yapıya taşınması, Bildirimler sekmesi (o kayıt için e-posta ya da Mattermost iletisi gönderme ve gönderilenlerin listesi)
19. **Servis bilgi defteri:** arıza grubu ve etiketi (tanım listesi), kayıt kapanırken "nasıl çözüldü" bilgisinin yapılı tutulması, yeni kayıtta aynı model ve benzer şikâyet için geçmiş çözümlerin önerilmesi; ayrı Bilgi defteri modülünde çözüm yazıları ve servis kaydına bağlama. Odoo'da karşılığı Yardım Masası ile Bilgi Birikimi uygulamalarıdır (ikisi de ücretli sürümde)

Fotokopi firması denemeye başlarsa 2. madde öne alınır: onların ihtiyacı proje modülü değil, servis tarafıdır.

## Pilot firmaya sorulacaklar

- Hangi muhasebe programı ve e-Fatura entegratörü kullanılıyor?
- Kaç teknisyen, kaç cihaz, ayda kaç servis var?
- Sözleşmeler nasıl: aylık sabit mi, kopya başı mı, toner dahil mi? Kullanılmayan kopya devrediyor mu?
- Mevcut müşteri ve cihaz listesi hangi biçimde?
- Bugün en çok nerede zaman veya para kaybediliyor?
