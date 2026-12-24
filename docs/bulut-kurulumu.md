# Ortak bulutun sunucuya kurulumu

Derlip'in ortak bulutu (firma başına ayrı veritabanı, deneme kaydı) tek bir sunucuda Docker ile çalışır. Sunucuda başka projeler de durabilir: kurulum yalnızca kendi klasörüne ve `derlip` adlı Docker projesine dokunur, 80 ve 443 kapılarını kullanmaz, Caddy'ye ve Cloudflare'e dokunmaz. Dışarıya açılan tek şey sizin Caddy'nizdir; uygulama yalnızca sunucunun kendisinden (`127.0.0.1`) dinler.

Dosyalar `tools/bulut/` klasöründedir.

| Dosya | Ne işe yarar |
|---|---|
| `kur.sh` | İlk kurulum ve yeniden başlatma. Şifreleri üretir, boş bir kapı seçer, derler, başlatır |
| `guncelle.sh` | Yeni sürüme geçiş: önce yedek alır, depoyu günceller, derler, yeniden başlatır |
| `yedek-al.sh` | Gecelik yedek (zamanlayıcı bunu çağırır): ana veritabanı ve her firma ayrı ayrı |
| `yedek.sh`, `geri-yukle.sh` | Tek firmayı yedekleme ve geri yükleme |
| `docker-compose.yml`, `Dockerfile` | Veritabanı ve uygulama |
| `ornek.env` | Ayarların örneği; `kur.sh` bunu `.env` olarak kopyalar |
| `Caddyfile.ornek` | Kendi Caddyfile'ınıza ekleyeceğiniz blok |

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
| Bir firmayı geri yüklemek | Firmalar ekranından kapatın, `DB_KAP=derlip-db-1 ./geri-yukle.sh firma-adi yedekler/2027-01-15`, yeniden açın |
| Denemeyi uzatmak, ücretliye almak, kapatmak, silmek | Ana adreste Firmalar ekranı |

## Bilinmesi gerekenler

- **`.env` dosyasını saklayın.** Veritabanı şifresi oradadır; depoya girmez.
- **Şifre anahtarları dosya klasöründedir** (`dosyalar/` ve `dosyalar/firmalar/<ad>/`). Veritabanı yedeği tek başına yetmez: dosya klasörü olmadan kayıtlı e-posta şifreleri açılamaz. `yedek-al.sh` ikisini birlikte alır.
- Açılışta ana veritabanı ve bütün firma veritabanları yeni sürüme kendiliğinden güncellenir; firma sayısı arttıkça açılış uzar.
- Her firma küçük bir veritabanı bağlantı havuzu açar. Veritabanının bağlantı sınırı `.env` içinde `DB_MAX_CONNECTIONS` ile verilir (varsayılan 300); yüzlerce firma olunca yükseltin.
- Cloudflare kullanılmayacaksa `Caddyfile.ornek` içindeki ikinci blok kullanılır: Caddy her adresin sertifikasını ilk istekte kendisi alır ve almadan önce uygulamaya o adresin gerçek bir firma olup olmadığını sorar (`/api/public/tls-check`).
- **Bu kurulum henüz gerçek bir sunucuda denenmedi.** Betiklerin yalnızca sözdizimi kontrol edildi; Docker derlemesi geliştirme bilgisayarında çalıştırılmadı. İlk kurulumda adım adım ilerleyin.

## Arama motorlarında görünmek

Program bunun için gerekeni kendisi yapar: ana adreste tanıtım sayfası başlık, açıklama, paylaşım görseli ve yapısal veriyle çıkar; `/robots.txt` ve `/sitemap.xml` hazırdır. Firma adresleri (`firma.alanadi.com`) arama motorlarına kapalıdır. Sunucu açıldıktan sonra elle yapılacaklar:

1. **Tek adres seçin.** `www.alanadi.com` ile `alanadi.com` ikisi de açılıyorsa birini diğerine kalıcı yönlendirin (Caddy'de `redir https://alanadi.com{uri} permanent`); yoksa aynı sayfa iki adreste görünür.
2. **Google Search Console** ve **Bing Webmaster Tools**'a alan adını ekleyin (DNS kaydıyla doğrulama), site haritası olarak `https://alanadi.com/sitemap.xml` verin.
3. Ana adreste Firmalar > "Tanıtım sayfası bilgileri"nden iletişim e-postasını, telefonu ve koşul metinlerini girin; alt bilgide ve site haritasında kendiliğinden görünür.
4. Tanıtımın metinleri `frontend/public/tanitim.json` dosyasındadır; değiştirince `guncelle.sh` yeter.
