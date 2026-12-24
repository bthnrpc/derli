#!/usr/bin/env bash
# Derlip ortak bulutunu bu sunucuya kurar ya da var olan kurulumu başlatır. Sunucuda başka projeler de çalışabilir:
# bu betik yalnızca kendi klasörüne ve "derlip" adlı Docker projesine dokunur; Caddy'ye, güvenlik duvarına, Cloudflare'e
# ve başka kaplara dokunmaz. Docker kurulu olmalıdır.
#
# Kullanım (deponun içinden):  cd tools/bulut && ./kur.sh alanadi.com
set -euo pipefail
cd "$(dirname "$0")"

command -v docker >/dev/null || { echo "Docker kurulu değil. Önce Docker'ı kurun: https://docs.docker.com/engine/install/ubuntu/" >&2; exit 1; }
docker compose version >/dev/null 2>&1 || { echo "Docker Compose eklentisi yok (docker compose). Docker'ın güncel sürümünü kurun." >&2; exit 1; }

sifre() { head -c 48 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c "${1:-24}"; }

if [ ! -f .env ]; then
  alan="${1:-}"
  [ -n "$alan" ] || { echo "Kullanım: $0 alanadi.com" >&2; exit 1; }
  kapi=8095
  # Kapı sunucudaki başka bir projede kullanılıyorsa bir sonrakine geçilir
  while ss -ltn 2>/dev/null | grep -q ":$kapi "; do kapi=$((kapi + 1)); done
  yonetici="$(sifre 16)"
  sed -e "s/^DERLI_DOMAIN=.*/DERLI_DOMAIN=$alan/" -e "s/^DERLI_ADMIN_PASSWORD=.*/DERLI_ADMIN_PASSWORD=$yonetici/" \
      -e "s/^DERLI_DB_PASSWORD=.*/DERLI_DB_PASSWORD=$(sifre 32)/" -e "s/^DERLI_PORT=.*/DERLI_PORT=$kapi/" ornek.env > .env
  chmod 600 .env
  ilk=1
else
  ilk=0
fi
set -a; . ./.env; set +a
mkdir -p "${DOSYA_DIR:-./dosyalar}" "${YEDEK_DIR:-./yedekler}"
# Uygulama kabın içinde yetkisiz kullanıcıyla (10001) çalışır; dosya klasörü ona ait olmalı
chown -R 10001 "${DOSYA_DIR:-./dosyalar}" 2>/dev/null || sudo chown -R 10001 "${DOSYA_DIR:-./dosyalar}"

echo "Derleniyor ve başlatılıyor (ilk seferde birkaç dakika sürer)..."
docker compose up -d --build

echo -n "Uygulamanın açılması bekleniyor"
for _ in $(seq 1 60); do
  if curl -fsS -o /dev/null "http://127.0.0.1:${DERLI_PORT}/api/auth/csrf"; then acildi=1; break; fi
  echo -n "."; sleep 3
done
echo
[ "${acildi:-0}" = 1 ] || { echo "Uygulama açılmadı. Günlük: docker compose logs app --tail 100" >&2; exit 1; }

cat <<BILGI

Derlip çalışıyor: http://127.0.0.1:${DERLI_PORT} (yalnızca bu sunucudan).

Yapılacaklar:
 1. DNS (Cloudflare): "${DERLI_DOMAIN}" ve "*.${DERLI_DOMAIN}" kayıtlarını bu sunucuya yönlendirin.
 2. Caddy: Caddyfile.ornek içindeki bloğu kendi Caddyfile'ınıza ekleyin (alan adı: ${DERLI_DOMAIN}, kapı: ${DERLI_PORT}), sonra Caddy'yi yeniden yükleyin.
 3. https://${DERLI_DOMAIN} adresine yönetici olarak girin ve Ayarlar > E-posta'dan gönderim hesabını yazın; kayıt doğrulama ve şifre yenileme iletileri oradan gider.
 4. Gecelik yedek için zamanlayıcıya ekleyin:  crontab -e
      15 4 * * * cd $(pwd) && ./yedek-al.sh >> yedek.log 2>&1
BILGI
if [ "$ilk" = 1 ]; then
  echo
  echo "İlk yönetici: ${DERLI_ADMIN_USER} / ${yonetici}"
  echo "Bu şifre bir daha gösterilmez (.env dosyasında durur). İlk girişten sonra değiştirin."
fi
