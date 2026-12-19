# Çalışanlar, puantaj ve mesai

## Neden ayrı modül?

Çalışan ne projenin ne servisin içindedir; ikisi de aynı kişiyi kullanır. Kişi tek yerde (`person`) durur:

- **Servis ve proje** kişiyi giriş hesabı üzerinden (`person.user_id`) görür; plan, ekip, güç ve onaylı izinleri buradan alır.
- **Çalışan listesi ve ekipler her pakette vardır.** Puantaj, mesai ve izin `personel` modülüyle açılır.
- Giriş hesabı olmayan çalışan olabilir. Plandaki işi bir hesaba atanamaz; proje özeti bunu bildirir, hesap bağlanıp plan güncellenince iş ona geçer.

## İki ayrı saat

| | Nedir | Nereden |
|---|---|---|
| Puantaj (`attendance`) | İşte geçen süre: giriş, çıkış, mola | Telefondan giriş/çıkış ya da ofisin elle girişi |
| İşe yazılan (`work_log`) | Servise veya proje işine harcanan süre | Servis ve iş kaydından |

Fazla mesai yalnızca puantajdan hesaplanır. İkisinin oranı çalışan kartında görünür.

## Çalışma düzeni

Aylık gün ve saat elle girilmez. Haftalık düzen bir kez girilir (varsayılan hafta içi 8 saat), resmî tatiller ve firmaya özel kapalı günler düşülerek her ay hesaplanır. Farklı çalışan kişiye kendi haftası tanımlanır. Yeni planlar da bu düzeni kullanır.

## Hesap (`TimesheetCalculator`)

- Hafta pazartesi-pazardır. Ay ortasında bölünen haftanın mesaisi, pazarın bulunduğu aya yazılır.
- Haftalık düzen ile yasal süre (45) arası: **fazla süreli çalışma** (× 1,25). 45 üstü: **fazla mesai** (× 1,5).
- Pazar çalışması (× 1,5) ve resmî tatil çalışması (× 1 ek yevmiye) ayrı tutulur, haftalık hesaba ikinci kez girmez. Arifede önce normal yarım gün dolar.
- Yıllık 270 saat sınırı izlenir. Bütün katsayı ve sınırlar ayardır.
- İzin günü: pazar ve resmî tatil sayılmaz, cumartesi çalışılmasa da sayılır.
- SGK günü **öneridir**: eksiksiz ay 30; ücretsiz izin, devamsızlık ve ay içi giriş/çıkış takvim gününden düşülür. Rapor gibi durumlar müşavire kalır.

## Bilerek yapılmayanlar

- Bordro ve ücret. Maaş bilgisi tutulmaz; puantaj Excel olarak verilir.
- Konum ve yüz kaydı. Kişisel veri yükü getirir, istenirse ayrıca konuşulur.

## Ay kapanışı ve mesai izni

Ofis her ayı kişi bazında kapatır. Fazla mesainin karşılığı **ücret** ya da **izin** seçilir; hangisinin önerileceği ayardır, kapanışta değiştirilebilir. İzin seçilirse katsayılı saat kişinin mesai izni bakiyesine eklenir ve "Mesai karşılığı izin" türüyle kullanılır. Bakiye yetmezse izin girilemez. Kapanan ayın saatleri kilitlenir; kazanılan izin kullanılmadıysa kapanış geri alınabilir.

İş Kanunu'na göre izin çalışanın yazılı isteğine bağlıdır ve altı ay içinde kullandırılmalıdır. Program altı aylık süreyi henüz takip etmez.

## Özlük ve organizasyon

Bölümler ağaç yapısındadır, her bölümün bir yöneticisi vardır. Çalışan kartında belge (bitişi yaklaşınca uyarı), zimmet ve dosyalar tutulur; yalnızca ofis ve yönetici görür. İzni şimdilik ofis onaylar, bölüm yöneticisi onayı yok.

## Açık kalan kararlar

1. Giriş/çıkış kapıdaki cihazdan da alınacak mı (marka?). Şu an telefon ve elle giriş var.
2. Pazar ve tatil katsayısı firmada kaç? Müşavirle doğrulanmalı.
3. Fazla mesai önceden onaya bağlı olsun mu? Şu an çalışılan saat doğrudan sayılır.
