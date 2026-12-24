#!/usr/bin/env bash
# Derlip'i sunucuya gönderir (geliştirme bilgisayarında çalışır): arayüzü ve jar'ı derler, görüntüyü depoya gönderir,
# kurulum betiklerini sunucuya kopyalar, sunucuda ilk seferde kurar, sonrasında yedek alıp yeni sürüme geçirir.
# Sunucuda derleme yapılmaz: orada başka canlı projeler çalıştığı için bellek ve işlemci onlara kalır.
#
# Kullanım:  tools/bulut/deploy.sh          derle, gönder, sunucuda güncelle
#            tools/bulut/deploy.sh --jar    derlemeden, eldeki backend/build/libs/derli.jar ile
#            tools/bulut/deploy.sh --caddy  site dosyasını ortak Caddy'ye tanıtır (doğrular, sonra yükler)
# Ayarlar tools/bulut/deploy.env dosyasındadır (örneği deploy.ornek.env). Önkoşul (bir kez): docker login <depo>
set -euo pipefail
burasi="$(cd "$(dirname "$0")" && pwd)"; kok="$(cd "$burasi/../.." && pwd)"
[ -f "$burasi/deploy.env" ] || { echo "Ayar dosyası yok: tools/bulut/deploy.env (deploy.ornek.env'i kopyalayıp doldurun)" >&2; exit 1; }
. "$burasi/deploy.env"
[ -z "${DERLIP_JAVA_HOME:-}" ] || export JAVA_HOME="$DERLIP_JAVA_HOME"
: "${DERLIP_SSH:?}" "${DERLIP_DEPO:?}" "${DERLIP_SUNUCU_IMAJ:?}" "${DERLIP_KLASOR:?}" "${DERLIP_ALAN:?deploy.env icinde DERLIP_ALAN (alan adi) bos}"

if [ "${1:-}" = "--caddy" ]; then
  # Site dosyasını ortak Caddy'nin klasörüne koyar. Önce doğrular; hata varsa dosyayı eski haline döndürür ve Caddy'ye dokunmaz
  : "${DERLIP_CADDY_KLASOR:?deploy.env icinde DERLIP_CADDY_KLASOR bos}" "${DERLIP_CADDY_KAP:?deploy.env icinde DERLIP_CADDY_KAP bos}"
  sed "s/ALAN/$DERLIP_ALAN/g" "$burasi/derli.caddy.ornek" | grep -v '^#' | $DERLIP_SSH "
    set -e; d=$DERLIP_CADDY_KLASOR/derli.caddy
    [ ! -f \$d ] || cp \$d /tmp/derli.caddy.onceki
    cat > \$d
    if docker exec $DERLIP_CADDY_KAP caddy validate --config /etc/caddy/Caddyfile >/tmp/derli-caddy.log 2>&1; then
      docker exec $DERLIP_CADDY_KAP caddy reload --config /etc/caddy/Caddyfile && echo 'Caddy yeni ayarla yuklendi.'
    else
      if [ -f /tmp/derli.caddy.onceki ]; then cp /tmp/derli.caddy.onceki \$d; else rm -f \$d; fi
      echo 'Caddy ayari dogrulanamadi; site dosyasi geri alindi, Caddy eski ayarla calisiyor:' >&2; tail -5 /tmp/derli-caddy.log >&2; exit 1
    fi"
  exit 0
fi
if [ "${1:-}" != "--jar" ]; then
  [ -z "$(git -C "$kok" status --porcelain)" ] || echo "UYARI: commit edilmemiş değişiklik var; onlar da gidiyor."
  echo "== Arayüz derleniyor"
  (cd "$kok/frontend" && npx tsc --noEmit && npm run build >/dev/null)
  echo "== Jar derleniyor (testlerle)"
  (cd "$kok/backend" && ./gradlew test bootJar -q) || { echo "Derleme ya da test başarısız (jar kullanımdaysa çalışan yerel kopyaları durdurun). Sunucuya dokunulmadı." >&2; exit 1; }
fi
[ -f "$kok/backend/build/libs/derli.jar" ] || { echo "Jar yok: backend/build/libs/derli.jar" >&2; exit 1; }

etiket="$(date +%Y%m%d-%H%M)"
echo "== Görüntü hazırlanıyor ve gönderiliyor ($etiket)"
docker build -q -f "$burasi/Dockerfile.jar" -t "$DERLIP_DEPO:latest" -t "$DERLIP_DEPO:$etiket" "$kok/backend/build/libs" >/dev/null
docker push -q "$DERLIP_DEPO:$etiket"
docker push -q "$DERLIP_DEPO:latest"
# Tarihli etiket depoda durur; bu bilgisayarda yer tutmasın diye yereldeki silinir
docker rmi "$DERLIP_DEPO:$etiket" >/dev/null 2>&1 || true

echo "== Kurulum dosyaları sunucuya kopyalanıyor"
$DERLIP_SSH "mkdir -p $DERLIP_KLASOR"
tar -C "$burasi" -cf - docker-compose.yml docker-compose.vekil-agi.yml docker-compose.izleme.yml ornek.env kur.sh guncelle.sh yedek.sh yedek-al.sh geri-yukle.sh firma-aktar.sh Caddyfile.ornek derli.caddy.ornek \
  | $DERLIP_SSH "tar -C $DERLIP_KLASOR -xf - && cd $DERLIP_KLASOR && chmod +x *.sh"

echo "== Sunucu"
if $DERLIP_SSH "test -f $DERLIP_KLASOR/.env"; then
  $DERLIP_SSH "cd $DERLIP_KLASOR && ./guncelle.sh"
else
  $DERLIP_SSH "cd $DERLIP_KLASOR && ./kur.sh $DERLIP_ALAN --imaj $DERLIP_SUNUCU_IMAJ ${DERLIP_AG:+--ag $DERLIP_AG}"
fi

k="$(curl -s -o /dev/null -m 15 -w '%{http_code}' "https://$DERLIP_ALAN/api/auth/csrf" || true)"
if [ "$k" = 200 ]; then echo "== https://$DERLIP_ALAN cevap veriyor (sürüm etiketi $etiket)"
else echo "== Sunucuda çalışıyor ama https://$DERLIP_ALAN dışarıdan cevap vermiyor (HTTP $k): DNS ve Caddy bloğu hazır mı?"; fi
