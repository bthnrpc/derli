# Modüller ve lisans: tasarım taslağı

**Durum:** açma/kapama çalışıyor: `DERLI_MODULES=servis,stok,satis,proje` (satış için stok şart). Sözleşme, servis ve satış birlikte açıksa görünür. İmzalı lisans dosyası ve süre bitişi henüz yok; modülü şimdilik kurulumu yapan belirler.

| Modül | İçerik | İhtiyaç duyduğu |
|---|---|---|
| Çekirdek | Kullanıcı/yetki, müşteri kartı, ana ekran | Her pakette var |
| Servis | Cihaz, bakım, servis kaydı, sayaç | Çekirdek |
| Stok | Ürün, hareket, sayım, sipariş önerisi | Çekirdek |
| Ticari | Satış, fatura, cari, çek/senet | Çekirdek, Stok |
| Sözleşme | Kopya başı sözleşme ve aylık fatura | Servis, Ticari |
| Proje | Planlama, görev takibi, Jira aktarımı | Çekirdek |
| Puantaj | Giriş/çıkış, mesai, izin | Çekirdek |

## Kurallar

- Kapalı modül menüde görünmez **ve** sunucu da isteği reddeder; yalnızca ekranda gizlemek yetmez.
- Modül kapanınca veri silinmez, yeniden açılınca kaldığı yerden sürer.
- Müşterinin kendi sunucusunda internet olmadan da çalışmalı: imzalı lisans dosyası (firma, modüller, kullanıcı sayısı, bitiş tarihi).
- Süre bitince ne olacağı (?): öneri, salt okunur kalması. Müşteri kendi verisine her zaman erişir.
