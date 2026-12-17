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

Örnek veri: `python tools/demo.py http://localhost:8095 admin <şifre>` (yalnızca boş veritabanına yükler).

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
| `DERLI_MODULES` | `servis,stok,satis,proje` | Müşteride açık olan modüller |
| `DERLI_COOKIE_SECURE` | false | HTTPS arkasında **true** yapılmalı |

## Canlıya çıkmadan önce

- HTTPS (ters vekil) ve `DERLI_COOKIE_SECURE=true`
- Güçlü veritabanı şifresi, otomatik yedek ve geri yükleme denemesi
- Giriş denemesi sınırlama (henüz yok)
- KDV, tevkifat ve fatura akışının mali müşavirce onaylanması
- Resmî e-Fatura/e-Arşiv bağlantısı yok; faturalar yalnızca uygulama içi takiptir

Yol haritası ve Odoo incelemesi: [docs/yol-haritasi.md](docs/yol-haritasi.md), [docs/odoo-inceleme.md](docs/odoo-inceleme.md)
