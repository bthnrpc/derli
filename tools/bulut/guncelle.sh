#!/usr/bin/env bash
# Yeni sürüme geçer: önce yedek alır, depoyu günceller, yeniden derler ve başlatır. Açılışta ana veritabanı ve bütün firma
# veritabanları yeni sürüme kendiliğinden güncellenir. Kesinti yeniden başlatma süresi kadardır (yaklaşık bir dakika).
#
# Kullanım:  cd tools/bulut && ./guncelle.sh
set -euo pipefail
cd "$(dirname "$0")"
[ -f .env ] || { echo "Önce kur.sh çalıştırılmalı." >&2; exit 1; }
set -a; . ./.env; set +a

echo "Yedek alınıyor..."
./yedek-al.sh
onceki="$(git rev-parse --short HEAD)"
git pull --ff-only
echo "Derleniyor ($onceki -> $(git rev-parse --short HEAD))..."
docker compose build app
docker compose up -d app
echo -n "Uygulamanın açılması bekleniyor"
for _ in $(seq 1 60); do
  if curl -fsS -o /dev/null "http://127.0.0.1:${DERLI_PORT}/api/auth/csrf"; then echo; echo "Güncellendi."; exit 0; fi
  echo -n "."; sleep 3
done
echo
echo "Uygulama açılmadı. Günlük: docker compose logs app --tail 100" >&2
echo "Geri dönmek için: git checkout $onceki && docker compose up -d --build app (veritabanı ileri sürümde kaldıysa yedekten geri yükleyin)" >&2
exit 1
