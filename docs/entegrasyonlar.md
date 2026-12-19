# Entegrasyonlar

Hiçbiri gerçek hesapla denenmedi. Canlıya geçmeden önce firmanın deneme ortamında bir fatura uçtan uca gönderilmelidir.

| Sistem | Ne yapar | Dayanak | Durum |
|---|---|---|---|
| Nilvera | e-Fatura/e-Arşiv gönderir, durum sorar | developer.nilvera.com | Durum sorgusu taklit sunucuyla sınandı |
| Uyumsoft | Aynısı (SOAP) | Servisin açık WSDL tanımı | Taklit sunucuyla sınandı |
| Mikro (Fly/Jump API) | Müşteri kartı ve satış faturası yazar | apidocs.mikro.com.tr ve örnek istekleri | Fatura içeriği sınandı |
| Logo | Satış ve alış için XML dosyası | Doğrulanmış resmî belge bulunamadı | Müşterinin sürümünde denenmeli |
| Diğerleri | Üç Excel (CSV) dosyası | | Hazır |

## Kurallar

- Yanıt gelmezse belge "gönderiliyor"da kalır ve **kendiliğinden yeniden gönderilmez**; kullanıcı karşı sistemden bakıp sonucu işaretler. Aynı faturanın iki kez gitmesi, hiç gitmemesinden kötüdür.
- Anahtar ve parola ortam değişkeniyle verilir, veritabanına ve ekrana yazılmaz.

## Mikro notları

- API, müşterinin Mikro bilgisayarında çalışır (varsayılan port 8094). Derli başka yerdeyse güvenli ağ bağlantısı gerekir; bu port internete açılmaz.
- Ürün ve işçilik için Mikro'da aynı kodlu **stok kartı** bulunmalı.
- Seri `DRL`, depo 1 sabittir; farklıysa koda değil ayara taşınmalı.
- Tevkifatlı fatura gönderilmez, elle girilir. Tahsilat ve alış Excel ile aktarılır.

## Paraşüt neden yok?

Giriş yöntemini yeni değiştirdi: artık uygulama kaydı ve kullanıcının Paraşüt ekranında onay vermesi gerekiyor (OAuth, devhub.parasut.com). Geliştirici hesabı açılınca eklenebilir.
