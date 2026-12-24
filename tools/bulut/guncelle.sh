#!/usr/bin/env bash
# Yeni sürüme geçer: önce yedek alır, yeni görüntüyü çeker (ya da depoyu güncelleyip derler) ve yeniden başlatır. Açılışta ana veritabanı
# ve bütün firma veritabanları yeni sürüme kendiliğinden güncellenir. Kesinti yeniden başlatma süresi kadardır (yaklaşık bir dakika).
#
# Kullanım:  ./guncelle.sh            (deploy.sh görüntüyü gönderdikten sonra bunu sunucuda kendisi çağırır)
set -euo pipefail
cd "$(dirname "$0")"
[ -f .env ] || { echo "Önce kur.sh çalıştırılmalı." >&2; exit 1; }
set -a; . ./.env; set +a

echo "Yedek alınıyor..."
./yedek-al.sh
geri=""
case "$COMPOSE_FILE" in
  *kaynak*)
    onceki="$(git rev-parse --short HEAD)"
    git pull --ff-only
    echo "Derleniyor ($onceki -> $(git rev-parse --short HEAD))..."
    docker compose build app
    geri="git checkout $onceki && docker compose up -d --build app" ;;
  *)
    # Çalışan görüntü "onceki" etiketiyle saklanır: yeni sürüm açılmazsa ona dönülür
    eski="$(docker compose images -q app 2>/dev/null | head -1)"
    [ -z "$eski" ] || docker tag "$eski" derli-app:onceki
    docker compose pull app
    geri="DERLI_IMAGE=derli-app:onceki docker compose up -d app" ;;
esac
docker compose up -d app
echo -n "Uygulamanın açılması bekleniyor"
for _ in $(seq 1 60); do
  if curl -fsS -o /dev/null "http://127.0.0.1:${DERLI_PORT}/api/auth/csrf"; then echo; echo "Güncellendi."; exit 0; fi
  echo -n "."; sleep 3
done
echo
echo "Uygulama açılmadı. Günlük: docker compose logs app --tail 100" >&2
echo "Geri dönmek için: $geri (veritabanı ileri sürümde kaldıysa yedekten geri yükleyin)" >&2
exit 1
