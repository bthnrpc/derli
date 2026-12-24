# Ortak bulutun sunucuya kurulumu

Derlip'in ortak bulutu (firma başına ayrı veritabanı, deneme kaydı) tek bir sunucuda Docker ile çalışır. Sunucuda başka projeler de durabilir: kurulum yalnızca kendi klasörüne ve `derli` adlı Docker projesine dokunur, 80 ve 443 kapılarını kullanmaz, Caddy'ye ve Cloudflare'e dokunmaz. Dışarıya açılan tek şey sizin Caddy'nizdir; uygulama yalnızca sunucunun kendisinden (`127.0.0.1`) dinler.

Dosyalar `tools/bulut/` klasöründedir.

| Dosya | Ne işe yarar |
|---|---|
| `deploy.sh`, `deploy.ornek.env` | Geliştirme bilgisayarında çalışır: derler, görüntüyü depoya gönderir, sunucuda kurar ya da günceller |
| `kur.sh` | İlk kurulum ve yeniden başlatma. Şifreleri üretir, boş bir kapı seçer, görüntüyü çeker ya da derler, başlatır |
| `guncelle.sh` | Yeni sürüme geçiş: önce yedek alır, yeni görüntüyü çeker (ya da depoyu güncelleyip derler), yeniden başlatır |
| `firma-aktar.sh` | Başka kurulumda hazırlanmış veritabanını firma olarak içeri alır |
| `yedek-al.sh` | Gecelik yedek (zamanlayıcı bunu çağırır): ana veritabanı ve her firma ayrı ayrı |
| `yedek.sh`, `geri-yukle.sh` | Tek firmayı yedekleme ve geri yükleme |
| `docker-compose.yml` | Veritabanı ve uygulama |
| `docker-compose.vekil-agi.yml` | Caddy Docker'daysa uygulamayı onun ağına katar |
| `docker-compose.izleme.yml` | İzleme aracı Docker'daysa veritabanını onun ağına katar |
| `docker-compose.kaynak.yml`, `Dockerfile` | Görüntüyü sunucuda kaynaktan derlemek için |
| `Dockerfile.jar` | Hazır jar'dan görüntü (`deploy.sh` kullanır) |
| `ornek.env` | Ayarların örneği; `kur.sh` bunu `.env` olarak kopyalar |
| `Caddyfile.ornek` | Kendi Caddyfile'ınıza ekleyeceğiniz blok |

## İki kurulum yolu

- **Hazır görüntüyle (önerilen, `deploy.sh`):** program geliştirme bilgisayarında derlenir, görüntü bir depoya gönderilir, sunucu yalnızca çeker ve çalıştırır. Sunucuda başka canlı projeler varsa bu yol kullanılır: derleme sunucunun belleğini ve işlemcisini kullanmaz, depo sunucuya alınmaz. Aşağıda "Hazır görüntüyle kurulum" başlığında.
- **Sunucuda kaynaktan derleyerek (`kur.sh`):** depo sunucuya alınır, görüntü orada derlenir. Boş bir sunucu için. Aşağıda "Adımlar" başlığında.

Caddy de Docker'da çalışıyorsa (sunucunun `127.0.0.1` adresine kabın içinden ulaşılmaz) kurulum `--ag <Caddy'nin ağı>` ile yapılır: uygulama o ağa katılır, Caddy `derli-app:8095` adresine yönlendirir. Veritabanı o ağa girmez.

## Hazır görüntüyle kurulum

1. **Ayar dosyası (geliştirme bilgisayarında, bir kez):** `tools/bulut/deploy.ornek.env` dosyasını `deploy.env` olarak kopyalayıp doldurun: sunucuya bağlanma komutu, görüntü deposu, sunucudaki klasör (`/opt/derli`), alan adı, Caddy'nin Docker ağı. `deploy.env` depoya girmez. Depoya bir kez giriş yapılır (`docker login <depo>`).
2. **DNS:** `alanadi.com`, `www.alanadi.com` ve `*.alanadi.com` için sunucuya giden A kaydı açın.
3. **Gönderin:** `tools/bulut/deploy.sh`. Arayüzü ve jar'ı derler (testlerle), görüntüyü depoya gönderir, kurulum betiklerini sunucuya kopyalar; ilk seferde `kur.sh`'ı çalıştırır ve yöneticinin şifresini **bir kez** gösterir, sonraki seferlerde önce yedek alıp yeni sürüme geçirir (`guncelle.sh`). Çalışan yerel kopyalar jar'ı kilitler; önce onlar durdurulur ya da `--jar` ile eldeki jar gönderilir.
4. **Caddy:** ortak Caddy site dosyalarını bir klasörden okuyorsa `tools/bulut/deploy.sh --caddy` yeter: `derli.caddy.ornek`'i alan adıyla doldurup o klasöre koyar, **önce doğrular**, hata varsa dosyayı geri alır ve Caddy'ye dokunmaz, hata yoksa yeniden yükler. Firma adreslerinin sertifikası için Caddy'nin ana ayarındaki genel blokta `on_demand_tls` satırları bulunmalıdır (dosyanın başında yazar); ortak ayar olduğu için onu sunucunun sahibi ekler. Elle yapılacaksa `Caddyfile.ornek`'in sonundaki blok kullanılır.
5. Aşağıdaki "Adımlar"ın 5-9. maddeleri aynen geçerlidir (ilk giriş, e-posta, koşul metinleri, gecelik yedek, deneme).

Sertifikayı Caddy her adres için ilk istekte kendisi alır ve almadan önce uygulamaya o adresin gerçek bir firma olup olmadığını sorar. Let's Encrypt bir alan adına haftada yaklaşık 50 yeni sertifika verir: haftada 50'den fazla yeni firma kaydı beklenirse joker sertifikaya (Cloudflare) geçilir.

Yeni sürüm açılmazsa eski görüntü sunucuda `derli-app:onceki` adıyla durur; `guncelle.sh` geri dönüş komutunu yazar.

## Var olan bir firmayı taşımak

Tek firmalı kurulumda ya da geliştirme bilgisayarında hazırlanmış veritabanı (örneğin eski kayıtları aktarılmış müşteri) ortak buluta `firma-aktar.sh` ile alınır. Betik dökümü yeni bir firma veritabanına yükler, dosya klasörünü yerine koyar, **yöneticinin şifresini yeniler** (eski kurulumun şifresi canlıya taşınmaz), firmayı ücretli olarak listeye ekler. Var olan firmalara dokunmaz; yarıda kalırsa açtığı veritabanını siler.

1. Kaynakta dökümü alın ve dosya klasörüyle birlikte sunucuya kopyalayın:

   ```
   docker exec derli-db-1 pg_dump -U derli -Fc derli_fotokopi > firma.dump
   tar -czf firma-dosyalar.tar.gz -C ../derli-fotokopi-aktarim/files .
   scp firma.dump firma-dosyalar.tar.gz sunucu:/opt/derli/aktarim/
   ```

2. Sunucuda dosyaları açıp betiği çalıştırın:

   ```
   cd /opt/derli && mkdir -p aktarim/dosyalar && tar -xzf aktarim/firma-dosyalar.tar.gz -C aktarim/dosyalar
   ./firma-aktar.sh firmaadi "Firmanın Adı" aktarim/firma.dump aktarim/dosyalar --acik servis,stok,satis,satinalma,talep
   ```

   `--acik` firmada açık kalacak uygulamalardır; verilmezse hepsi açık gelir (sonradan Mağaza'dan kapatılır). Betik firmanın adresini ve yeni yönetici şifresini **bir kez** gösterir.

3. `https://firmaadi.alanadi.com` adresinden girin, şifreyi değiştirin, müşteri sayısını ve bakiyeyi kaynakla karşılaştırın. Sonra `aktarim/` klasörünü silin.

Döküm sunucudaki programdan eski sürümdeyse betik programı yeniden başlatır ve veritabanı açılışta güncellenir; yeni sürümdeyse durur (önce program güncellenir). Döküm alındıktan sonra kaynakta girilen kayıtlar taşınmaz: taşıma günü kaynak kullanıma kapatılır.

## Gerekenler

- Ubuntu 24.04 sunucu. Derlip için ayrılacak kaynak: 2 çekirdek, 4 GB bellek, 40 GB disk başlangıç için yeter (uygulamanın belleği `.env` içinde `APP_MEMORY` ile sınırlıdır, varsayılan 2 GB).
- Docker ve Compose eklentisi (`docker compose version` çalışmalı).
- Sunucuda çalışan Caddy.
- Alan adı ve DNS yönetimi (Cloudflare).
- Bir e-posta gönderim hesabı (SMTP): kayıt doğrulama ve şifre yenileme iletileri bundan gider.

## Adımlar

1. **Depoyu sunucuya alın** ve kurulumu başlatın (alan adınızı yazın):

   ```
   git clone git@github.com:bthnrpc/derli.git derlip && cd derlip/tools/bulut
   ./kur.sh alanadi.com
   ```

   İlk derleme birkaç dakika sürer. Betik sonunda ilk yöneticinin şifresini **bir kez** gösterir; not alın. Uygulamanın dinlediği kapı `.env` içinde `DERLI_PORT` olarak durur (8095 doluysa sıradaki boş kapı seçilir).

2. **DNS (Cloudflare):** `alanadi.com` ve `*.alanadi.com` için sunucuya giden A kaydı açın, ikisinde de turuncu bulut açık olsun. SSL/TLS kipi **Full (strict)** olmalı.

3. **Sertifika:** Cloudflare'de SSL/TLS > Origin Server > Create Certificate ile `alanadi.com, *.alanadi.com` için sertifika üretin; iki dosyayı sunucuda `/etc/caddy/sertifika/` altına koyun (`derlip-origin.pem`, `derlip-origin.key`; anahtar dosyasını yalnızca Caddy okuyabilsin). Joker sertifika her yeni firmanın adresini kapsar; firma başına sertifika alınmaz.

4. **Caddy:** `Caddyfile.ornek` içindeki bloğu kendi Caddyfile'ınıza ekleyin, alan adını ve kapıyı düzeltin, Caddy'yi yeniden yükleyin (`caddy reload` ya da `systemctl reload caddy`). Diğer sitelerinizin bloklarına dokunmayın.

5. **İlk giriş:** `https://alanadi.com` adresinde tanıtım sayfası açılır. "Giriş yap" ile yönetici olarak girin, şifreyi değiştirin.

6. **E-posta:** Ayarlar > E-posta'dan gönderim hesabını yazın ve "deneme iletisi" ile sınayın. **Bu yapılmadan kayıt alınmaz**: kayıt, e-postadaki bağlantıyla tamamlanır.

7. **Koşul metinleri:** Firmalar > Koşul metinleri'nden kullanım koşullarını ve kişisel verilerin korunması metnini yazın. Dolu olan için kayıt formunda onay kutusu çıkar. Metni yayımlamadan önce bir hukukçuya gösterin.

8. **Gecelik yedek:** `crontab -e` ile ekleyin (yolu kendi klasörünüze göre düzeltin):

   ```
   15 4 * * * cd /home/kullanici/derlip/tools/bulut && ./yedek-al.sh >> yedek.log 2>&1
   ```

   Yedekler `yedekler/<gün>/` altında durur, 14 günden eskisi silinir (`SAKLA_GUN`). **Yedeği sunucunun dışına da kopyalayın**; sunucu giderse içindeki yedek de gider.

9. **Deneme:** başka bir tarayıcıdan `https://alanadi.com` üzerinden bir firma kaydedin, e-postadaki bağlantıya tıklayın, firmanın adresinden girin. Firmalar ekranında göründüğünü ve size bildirim geldiğini kontrol edin.

## Günlük işler

| İş | Nasıl |
|---|---|
| Yeni sürüme geçmek | `cd tools/bulut && ./guncelle.sh` |
| Günlüğe bakmak | `docker compose logs app --tail 200` |
| Durdurmak, başlatmak | `docker compose stop`, `docker compose up -d` |
| Bir firmayı yedeklemek | `./yedek-al.sh firma-adi` |
| Bir firmayı geri yüklemek | Firmalar ekranından kapatın, `./geri-yukle.sh firma-adi yedekler/2027-01-15`, yeniden açın |
| Denemeyi uzatmak, ücretliye almak, kapatmak, silmek | Ana adreste Firmalar ekranı |

## Bilinmesi gerekenler

- **`.env` dosyasını saklayın.** Veritabanı şifresi oradadır; depoya girmez.
- **Şifre anahtarları dosya klasöründedir** (`dosyalar/` ve `dosyalar/firmalar/<ad>/`). Veritabanı yedeği tek başına yetmez: dosya klasörü olmadan kayıtlı e-posta şifreleri açılamaz. `yedek-al.sh` ikisini birlikte alır.
- Açılışta ana veritabanı ve bütün firma veritabanları yeni sürüme kendiliğinden güncellenir; firma sayısı arttıkça açılış uzar.
- Her firma küçük bir veritabanı bağlantı havuzu açar. Veritabanının bağlantı sınırı `.env` içinde `DB_MAX_CONNECTIONS` ile verilir (varsayılan 300); yüzlerce firma olunca yükseltin.
- Cloudflare kullanılmayacaksa `Caddyfile.ornek` içindeki ikinci blok kullanılır: Caddy her adresin sertifikasını ilk istekte kendisi alır ve almadan önce uygulamaya o adresin gerçek bir firma olup olmadığını sorar (`/api/public/tls-check`).
- **Neyin denendiği:** geliştirme bilgisayarında Docker ile prova edildi (24 Aralık 2026): hazır jar'dan görüntü, veritabanı ve uygulamanın açılması, Caddy ağına katılma ve oradan erişim, `firma-aktar.sh` ile gerçek bir firmanın alınması (giriş, müşteri sayısı, bakiye, açık uygulamalar), `yedek.sh`. Aynı gece `deploy.sh`, `kur.sh`, `deploy.sh --caddy` ve `firma-aktar.sh` gerçek sunucuda çalıştırıldı (derlip.com). Denenmeyenler: `guncelle.sh` ile sürüm geçişi, kaynaktan derleyen `Dockerfile`, Cloudflare'li Caddy bloğu, `geri-yukle.sh`.

## İzleme

Sunucudaki izleme aracı (Netdata) kapların işlemci, bellek ve disk ölçümlerini kendiliğinden görür. PostgreSQL'in kendi ölçümleri (bağlantı, sorgu, veritabanı boyutu) için:

1. `.env` içinde `IZLEME_AG`'a izleme aracının Docker ağını yazın ve `COMPOSE_FILE`'ın sonuna `:docker-compose.izleme.yml` ekleyin; `docker compose up -d db` veritabanını o ağa da bağlar (kap yeniden oluşur, birkaç saniye sürer). Kapı yayınlanmaz.
2. Veritabanında yalnızca okuyan bir kullanıcı açın (`pg_monitor` rolü, bağlantı sınırı 5, ayrı şifre) ve bağlantı satırını yalnızca yöneticinin okuyabildiği bir dosyaya yazın (`netdata-dsn.txt`, `chmod 600`); izleme aracının sahibi oradan okur.

Canlı sunucuda bu yapıldı (25 Aralık 2026): kullanıcı `netdata_izle`, ağ `izleme`.

## Arama motorlarında görünmek

Program bunun için gerekeni kendisi yapar: ana adreste tanıtım sayfası başlık, açıklama, paylaşım görseli ve yapısal veriyle çıkar; `/robots.txt` ve `/sitemap.xml` hazırdır. Firma adresleri (`firma.alanadi.com`) arama motorlarına kapalıdır. Sunucu açıldıktan sonra elle yapılacaklar:

1. **Tek adres seçin.** `www.alanadi.com` ile `alanadi.com` ikisi de açılıyorsa birini diğerine kalıcı yönlendirin (Caddy'de `redir https://alanadi.com{uri} permanent`); yoksa aynı sayfa iki adreste görünür.
2. **Google Search Console** ve **Bing Webmaster Tools**'a alan adını ekleyin (DNS kaydıyla doğrulama), site haritası olarak `https://alanadi.com/sitemap.xml` verin.
3. Ana adreste Firmalar > "Tanıtım sayfası bilgileri"nden iletişim e-postasını, telefonu ve koşul metinlerini girin; alt bilgide ve site haritasında kendiliğinden görünür.
4. Tanıtımın metinleri `frontend/public/tanitim.json` dosyasındadır; değiştirince `guncelle.sh` yeter.
