#!/usr/bin/env bash
# Derlip ortak bulutunu bu sunucuya kurar ya da var olan kurulumu başlatır. Sunucuda başka projeler de çalışabilir:
# bu betik yalnızca kendi klasörüne ve "derli" adlı Docker projesine dokunur; Caddy'ye, güvenlik duvarına
# ve başka kaplara dokunmaz. Docker kurulu olmalıdır.
#
# Kullanım:  ./kur.sh alanadi.com [--imaj <görüntü>] [--ag <Caddy'nin Docker ağı>]
#   --imaj  hazır görüntü (deploy.sh'ın gönderdiği; örn. localhost:5000/derli/app:latest). Verilmezse kaynaktan derlenir.
#   --ag    Caddy Docker'da çalışıyorsa onun ağı (örn. web): uygulama o ağa katılır, Caddy "derli-app:8095" adresine yönlendirir.
# Seçenekler yalnızca ilk kurulumda okunur; sonrası .env dosyasından gelir.
set -euo pipefail
cd "$(dirname "$0")"

command -v docker >/dev/null || { echo "Docker kurulu değil. Önce Docker'ı kurun: https://docs.docker.com/engine/install/ubuntu/" >&2; exit 1; }
docker compose version >/dev/null 2>&1 || { echo "Docker Compose eklentisi yok (docker compose). Docker'ın güncel sürümünü kurun." >&2; exit 1; }

sifre() { head -c 48 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c "${1:-24}"; }

if [ ! -f .env ]; then
  alan=""; imaj=""; ag=""
  while [ $# -gt 0 ]; do
    case "$1" in
      --imaj) imaj="$2"; shift 2 ;;
      --ag) ag="$2"; shift 2 ;;
      *) alan="$1"; shift ;;
    esac
  done
  [ -n "$alan" ] || { echo "Kullanım: $0 alanadi.com [--imaj <görüntü>] [--ag <Caddy'nin Docker ağı>]" >&2; exit 1; }
  dosyalar="docker-compose.yml"
  if [ -z "$imaj" ]; then
    [ -d ../../backend ] || { echo "Kaynak yok: ya depoyu sunucuya alın ya da --imaj ile hazır görüntü verin." >&2; exit 1; }
    dosyalar="$dosyalar:docker-compose.kaynak.yml"
  fi
  if [ -n "$ag" ]; then
    docker network inspect "$ag" >/dev/null 2>&1 || { echo "Docker ağı bulunamadı: $ag (docker network ls ile bakın)" >&2; exit 1; }
    dosyalar="$dosyalar:docker-compose.vekil-agi.yml"
  fi
  kapi=8095
  # Kapı sunucudaki başka bir projede kullanılıyorsa bir sonrakine geçilir
  while ss -ltn 2>/dev/null | grep -q ":$kapi "; do kapi=$((kapi + 1)); done
  yonetici="$(sifre 16)"
  sed -e "s/^DERLI_DOMAIN=.*/DERLI_DOMAIN=$alan/" -e "s/^DERLI_ADMIN_PASSWORD=.*/DERLI_ADMIN_PASSWORD=$yonetici/" \
      -e "s/^DERLI_DB_PASSWORD=.*/DERLI_DB_PASSWORD=$(sifre 32)/" -e "s/^DERLI_PORT=.*/DERLI_PORT=$kapi/" \
      -e "s|^DERLI_IMAGE=.*|DERLI_IMAGE=$imaj|" -e "s|^COMPOSE_FILE=.*|COMPOSE_FILE=$dosyalar|" -e "s/^VEKIL_AG=.*/VEKIL_AG=$ag/" ornek.env > .env
  chmod 600 .env
  ilk=1
else
  ilk=0
fi
set -a; . ./.env; set +a
mkdir -p "${DOSYA_DIR:-./dosyalar}" "${YEDEK_DIR:-./yedekler}"
# Uygulama kabın içinde yetkisiz kullanıcıyla (10001) çalışır; dosya klasörü ona ait olmalı
chown -R 10001 "${DOSYA_DIR:-./dosyalar}" 2>/dev/null || sudo chown -R 10001 "${DOSYA_DIR:-./dosyalar}"

case "$COMPOSE_FILE" in
  *kaynak*) echo "Derleniyor ve başlatılıyor (ilk seferde birkaç dakika sürer)..."; docker compose up -d --build ;;
  *) echo "Görüntü çekiliyor ve başlatılıyor..."; docker compose pull app; docker compose up -d ;;
esac

echo -n "Uygulamanın açılması bekleniyor"
for _ in $(seq 1 60); do
  if curl -fsS -o /dev/null "http://127.0.0.1:${DERLI_PORT}/api/auth/csrf"; then acildi=1; break; fi
  echo -n "."; sleep 3
done
echo
[ "${acildi:-0}" = 1 ] || { echo "Uygulama açılmadı. Günlük: docker compose logs app --tail 100" >&2; exit 1; }

if [ -n "${VEKIL_AG:-}" ]; then hedef="${PROJE_ADI:-derli}-app:8095"; else hedef="127.0.0.1:${DERLI_PORT}"; fi
cat <<BILGI

Derlip çalışıyor: http://127.0.0.1:${DERLI_PORT} (yalnızca bu sunucudan).

Yapılacaklar:
 1. DNS: "${DERLI_DOMAIN}" ve "*.${DERLI_DOMAIN}" kayıtlarını bu sunucuya yönlendirin.
 2. Caddy: Caddyfile.ornek içindeki uygun bloğu kendi Caddyfile'ınıza ekleyin (alan adı: ${DERLI_DOMAIN}, hedef: ${hedef}), sonra Caddy'yi yeniden yükleyin.
 3. https://${DERLI_DOMAIN} adresine yönetici olarak girin ve Ayarlar > E-posta'dan gönderim hesabını yazın; kayıt doğrulama ve şifre yenileme iletileri oradan gider.
 4. Gecelik yedek için zamanlayıcıya ekleyin:  crontab -e
      15 4 * * * cd $(pwd) && ./yedek-al.sh >> yedek.log 2>&1
BILGI
if [ "$ilk" = 1 ]; then
  echo
  echo "İlk yönetici: ${DERLI_ADMIN_USER} / ${yonetici}"
  echo "Bu şifre bir daha gösterilmez (.env dosyasında durur). İlk girişten sonra değiştirin."
fi
