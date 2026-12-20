# Yeni bilgisayarda geliştirme kurulumu

Bu belge, repoyu yeni bir bilgisayara çekip geliştirmeye devam etmek içindir. Claude oturumu bunu baştan sona uygular; adımlar sırayla çalıştırılır. Müşteriye kurulum ayrı konudur: `docs/fotokopi-kurulum-ve-kullanim.md` ve `tools/kurulum/`.

## 1. Gerekenler

| Araç | Sürüm | Not |
|---|---|---|
| Git | herhangi | Repo: `git@github.com:bthnrpc/derli.git`, dal `main` |
| JDK | **21** | Gradle wrapper repoda; ayrıca Gradle kurulmaz. Varsayılan `java` 21 değilse her komutta `JAVA_HOME` verilir |
| Node | 18 ya da üstü | Node 18 ile çalışsın diye Vite 6'da kalındı; yükseltme |
| Docker | Desktop ya da Engine | Veritabanı ve testler (Testcontainers) için açık olmalı |
| Python | 3.x | Yalnızca örnek veri betikleri için; ek paket gerekmez |
| Chrome | herhangi | Yalnızca ekran denemeleri için (bkz. 7) |

Önce kontrol et: `java -version`, `node -v`, `docker ps`, `python --version`. JDK 21'in yolunu bul ve aşağıdaki komutlarda `JAVA_HOME` olarak kullan (Windows'ta genelde `C:\Program Files\Java\jdk-21.x`).

## 2. Repoyu al

```
git clone git@github.com:bthnrpc/derli.git
cd derli
```

SSH anahtarı yoksa kullanıcı kendi kurar; Claude anahtar ya da şifre girmez.

## 3. Veritabanı

```
docker compose up -d
```

`derli-db-1` adında PostgreSQL 16 açılır: `127.0.0.1:5460`, veritabanı `derli`, kullanıcı `derli`, şifre `derli` (yalnızca bu bilgisayardan erişilir). Şema için elle bir şey yapılmaz: uygulama ilk açılışta Flyway ile bütün migrasyonları (`backend/src/main/resources/db/migration`, V1'den sonuncuya) kendisi çalıştırır.

Bilgisayarda başka container'lar varsa onlara dokunma: toplu `prune` ya da toplu durdurma yapma, yalnızca `derli-db-1` bizimdir. 5460 portu doluysa `docker-compose.yml` içindeki portu değiştirme; `DERLI_DB_URL` ile başka porta bağlan.

## 4. Derle ve çalıştır

Arayüz jar'ın içine gömülür; bu yüzden önce arayüz derlenir.

```
cd frontend
npm install
npm run build
cd ../backend
JAVA_HOME="<jdk-21 yolu>" ./gradlew bootJar -q
./gradlew --stop
DERLI_ADMIN_PASSWORD=derli-demo "<jdk-21 yolu>/bin/java" -jar build/libs/derli.jar
```

Uygulama http://localhost:8095 adresinde açılır. Boş veritabanında `admin` kullanıcısı oluşur; şifre `DERLI_ADMIN_PASSWORD` ile verilir (verilmezse rastgele üretilip loga yazılır). Şifre yalnızca ilk açılışta, kullanıcı oluşurken işlenir.

Claude oturumunda uygulama **arka plan görevi** olarak başlatılır ve yeni jar için önce o görev durdurulur (çalışan jar'ın üzerine yazılamaz).

Arayüzü canlı yenilemeyle geliştirmek istersen: uygulama 8095'te açıkken `cd frontend && npm run dev` → http://localhost:5180 (`/api` istekleri 8095'e gider).

## 5. Örnek veri

Uygulama açıkken, **boş veritabanına**, şu sırayla:

```
python tools/demo.py http://localhost:8095 admin derli-demo
python tools/demo_proje.py http://localhost:8095 admin derli-demo
python tools/demo_ekip.py http://localhost:8095 admin derli-demo
python tools/demo_cekirdek.py http://localhost:8095 admin derli-demo
```

Bundan sonra `admin`, `ofis`, `mehmet`, `ayse` kullanıcıları `derli-demo` şifresiyle girer. Veri uydurmadır; gerçek müşteri ya da kurum verisi repoya, teste ve demoya konmaz.

## 6. İkinci, boş kurulum (isteğe bağlı)

Sıfırdan kurulumu denemek için aynı veritabanı sunucusunda ikinci bir veritabanı ve ikinci bir port kullanılır:

```
docker exec derli-db-1 createdb -U derli derli_bos
cd backend
DERLI_PORT=8096 DERLI_DB_URL=jdbc:postgresql://localhost:5460/derli_bos \
DERLI_ADMIN_USER=deneme DERLI_ADMIN_PASSWORD=demo \
DERLI_FILES_DIR=./data-bos/files DERLI_BASE_URL=http://localhost:8096 \
"<jdk-21 yolu>/bin/java" -Xmx512m -jar build/libs/derli.jar
```

`data/` ve `data-*/` klasörleri `.gitignore` içindedir.

## 7. Test

```
cd frontend && npx tsc --noEmit && npm run build
cd ../backend && JAVA_HOME="<jdk-21 yolu>" ./gradlew test bootJar -q; ./gradlew --stop
```

Testler Testcontainers ile kendi PostgreSQL'ini açar: Docker açık olmalı, `derli-db-1`'e dokunmaz. Sonuçlar `backend/build/test-results/test/*.xml` içindedir. Son durumda 87 test geçiyordu.

Ekran denemesi için repoda betik yok; gerektiğinde geçici bir klasörde `npm i playwright-core` kurulur, kurulu Chrome ile (`executablePath`) sayfalar masaüstü (1100px) ve telefon (375px) genişliğinde açılıp bakılır, iş bitince `node_modules` silinir. Node 18'de `playwright-core@1.49.1` kurulur (yeni sürümler Node 20 ister). Git Bash'te betiğe `/musteriler` gibi adres verirken başına `MSYS_NO_PATHCONV=1` yazılır, yoksa adres dosya yoluna çevrilir. Tarayıcı eklentisiyle pencere telefon genişliğine küçültülemiyor; telefon denemesi bu yolla yapılır. Arayüz değişince derlenmesi yetmez, ekranda açılıp bakılır.

## 8. Eski bilgisayardan gelmeyenler

Repoda olmayan, yeni bilgisayarda bulunmayacak şeyler:

- **Veritabanı içeriği ve yüklenen dosyalar.** Örnek veri 5. adımla yeniden yüklenir. Eski bilgisayardaki elle açılmış deneme kayıtları gelmez; gerekiyorsa `docker exec derli-db-1 pg_dump -U derli derli > yedek.sql` ile alınıp yeni tarafta `psql` ile yüklenir, `backend/data/files` klasörü de kopyalanır.
- **Müşteri paketi klasörü** (`derli-kurulum`, repo dışı): jar + `.bat` dosyaları + kılavuz. Yeniden üretilir: `tools/kurulum/` içeriği, `backend/build/libs/derli.jar` ve `docs/fotokopi-kurulum-ve-kullanim.md` aynı klasöre kopyalanır.
- **Claude'un oturum belleği ve geçici betikleri.** Kalıcı kararların hepsi `CLAUDE.md` içindedir; yeni oturum oradan devam eder.
- **Sırlar.** Jira OAuth, e-Fatura, Mikro, SMTP bilgileri repoda yoktur; gerekiyorsa kullanıcı kendi eliyle ortam değişkeni olarak ya da Ayarlar'dan verir.

## 9. Çalışırken bilinen tuzaklar

- Varsayılan `java` eski olabilir; Gradle "Unsupported class file" benzeri hata verirse `JAVA_HOME` JDK 21'i göstermiyordur.
- `./gradlew bootJar` "frontend/dist yok" derse önce `frontend` içinde `npm run build` çalıştırılır.
- Gradle daemon'u açık kalıp bellek tutar; her derlemeden sonra `./gradlew --stop`.
- Şema değişikliği her zaman yeni bir `V<n>__ad.sql` dosyasıdır; uygulanmış migrasyon dosyası düzenlenmez (Flyway açılışta hata verir).
- JPA `ddl-auto: validate` çalışır: entity ile tablo uyuşmazsa uygulama açılmaz, hata logda yazar.
- React'te hook'lar erken `return`'den önce çağrılır; sonra eklenirse sayfa açılmaz (hata #310).
- Commit ve push yalnızca kullanıcı isteyince yapılır.
