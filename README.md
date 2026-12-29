# Derli

Teknik servis, stok ve ön muhasebeyi tek zincirde birleştiren modüler iş uygulaması. İlk hedef müşteri: fotokopi/yazıcı satış ve teknik servis firması.

**Zincir:** servis açılır → teknisyen süre ve parça yazar → stok düşer → fatura taslağı oluşur → cariye işler.

## Teknoloji

- Backend: Java 21, Spring Boot 4.2, JPA, Flyway, PostgreSQL 16
- Arayüz: React 19, TypeScript, Vite (telefon öncelikli)
- Dağıtım: arayüz jar'ın içinde, müşteriye tek `derli.jar` + PostgreSQL

## Geliştirme

1. Veritabanı: `docker compose up -d` (yalnızca bu bilgisayardan erişilir, port 5460)
2. Backend: IntelliJ'de `backend` klasörünü Gradle projesi olarak aç, **Gradle JVM = 21** seç, `DerliApplication` çalıştır (port 8095)
3. Arayüz: `cd frontend`, `npm install`, `npm run dev` → http://localhost:5180

Boş veritabanında ilk açılışta `admin` kullanıcısı oluşur. Şifresi `DERLI_ADMIN_PASSWORD` ile verilir, verilmezse rastgele üretilip loga yazılır.

Örnek veri: `python tools/demo.py http://localhost:8095 admin <şifre>` (yalnızca boş veritabanına yükler). Proje için `demo_proje.py`, alış/iş/puantaj için ardından `demo_ekip.py`, organizasyon/atölye/finans için `demo_cekirdek.py` aynı biçimde çalışır.

Yeni bir bilgisayarda sıfırdan kurulumun adım adım anlatımı: [docs/gelistirme-kurulumu.md](docs/gelistirme-kurulumu.md)

## Test ve paket

```
cd frontend && npm run build
cd ../backend && ./gradlew test bootJar     # JAVA_HOME JDK 21 olmalı, testler için Docker açık olmalı
java -jar build/libs/derli.jar
```

## Ayarlar (ortam değişkeni)

| Değişken | Varsayılan | Açıklama |
|---|---|---|
| `DERLI_DB_URL`, `DERLI_DB_USER`, `DERLI_DB_PASSWORD` | yerel compose | Veritabanı |
| `DERLI_PORT` | 8095 | HTTP portu |
| `DERLI_ADMIN_USER`, `DERLI_ADMIN_PASSWORD` | `admin`, boş | Boş veritabanında oluşan ilk yönetici. Şifre boşsa rastgele üretilip loga yazılır |
| `DERLI_BASE_URL` | `http://localhost:8095` | Tarayıcının gördüğü adres (Jira OAuth dönüşü) |
| `DERLI_TENANCY`, `DERLI_DOMAIN`, `DERLI_SIGNUP_CODE` | `false`, `localhost`, boş | Online kullanım: firma başına ayrı veritabanı. Firmalar `<ad>.<DERLI_DOMAIN>` adresinden girer; kayıt kodu doluysa yalnızca kodu bilen firma açabilir. Veritabanı kullanıcısının veritabanı açma yetkisi olmalı |
| `DERLI_TRIAL_DAYS`, `DERLI_SIGNUP_VERIFY` | `10`, `true` | Online kullanım: yeni firmanın deneme süresi (gün; bitince firma yalnız okunur olur) ve kaydın e-postadaki bağlantıyla tamamlanması. Doğrulama iletisi ana adresteki Ayarlar > E-posta hesabından gider |
| `DERLI_AI_KEY`, `DERLI_AI_MODEL`, `DERLI_AI_DAILY` | boş, `claude-opus-5-6`, `40` | "Soruyla sor" kutusu: kurulumun Claude API anahtarı, model ve bu anahtarı kullanan firmanın günlük soru hakkı. Anahtar boşsa kutuyu yalnızca Ayarlar'dan kendi anahtarını giren firma kullanır. Kutu firma başına Ayarlar > API ve yapay zekâ'dan açılır |
| `DERLI_GOOGLE_CLIENT_ID`, `DERLI_GOOGLE_CLIENT_SECRET` | boş | Google İşletme Profili bağlantısı: Google'ın onayladığı OAuth uygulamasının kimliği ve gizli anahtarı (adımlar `docs/google-isletme-profili.md`). Boşsa "Google ile bağlan" çıkmaz; yorum isteme yine çalışır |
| `DERLI_MODULES` | `servis,stok,satis,proje,personel,talep,firsat,abonelik,kiralama,pos,destek,uretim,portal,isealim,performans` | Kurulumun sunduğu uygulamalar (firma Mağaza'dan açıp kapatır) |
| `DERLI_FILES_DIR` | `./data/files` | Yüklenen dosya ve fotoğraflar. **Veritabanıyla birlikte yedeklenmeli** |
| `DERLI_EINVOICE_PROVIDER` | boş | Boşsa XML indirilir; `nilvera` veya `uyumsoft` ise doğrudan gönderilir |
| `DERLI_MIKRO_URL`, `_KEY`, `_COMPANY`, `_USER`, `_PASSWORD` | boş | Mikro API bağlantısı; URL boşsa kapalı |
| `DERLI_EINVOICE_USER` | boş | Uyumsoft servis kullanıcısı |
| `DERLI_EINVOICE_KEY`, `DERLI_EINVOICE_TEST` | boş, true | Nilvera anahtarı veya Uyumsoft parolası; canlıda TEST `false` yapılmalı |
| `DERLI_COOKIE_SECURE` | false | HTTPS arkasında **true** yapılmalı |
| `DERLI_FORWARD_HEADERS` | `none` | Ters vekil (Caddy) arkasında `native`: bağlantılar https ile kurulur, isteğin gerçek adresi görülür |

## Canlıya çıkmadan önce

- HTTPS (ters vekil) ve `DERLI_COOKIE_SECURE=true`
- Güçlü veritabanı şifresi, otomatik yedek ve geri yükleme denemesi
- Ortak bulut kurulumu: [docs/bulut-kurulumu.md](docs/bulut-kurulumu.md)
- KDV, tevkifat ve fatura akışının mali müşavirce onaylanması
- e-Fatura, Mikro ve Logo bağlantıları gerçek sistemde denenmedi ([docs/entegrasyonlar.md](docs/entegrasyonlar.md)); önce entegratörün deneme ortamında ve Logo deneme firmasında sınanmalı
- Puantaj katsayılarının mali müşavirce onaylanması

Yol haritası ve Odoo incelemesi: [docs/yol-haritasi.md](docs/yol-haritasi.md), [docs/odoo-inceleme.md](docs/odoo-inceleme.md)
