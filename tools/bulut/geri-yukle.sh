#!/usr/bin/env bash
# Tek bir firmayı yedekten geri yükler: veritabanını ve dosya klasörünü. Firmanın var olan verisinin ÜZERİNE yazar.
# Uygulamayı durdurmaya gerek yoktur ama firma geri yükleme sırasında kullanılmamalıdır (Firmalar ekranından kapatın, bitince açın).
#
# Kullanım:  ./geri-yukle.sh firma-adi yedekler/2027-01-15
set -euo pipefail
[ $# -eq 2 ] || { echo "Kullanım: $0 firma-adi yedek-klasoru" >&2; exit 1; }
slug="$1"; kaynak="$2"
if [ -f "$(dirname "$0")/.env" ]; then set -a; . "$(dirname "$0")/.env"; set +a; fi
DOSYA_DIR="${DOSYA_DIR:-./dosyalar}"
DB_KAP="${DB_KAP:-${PROJE_ADI:-derli}-db}"
DB_KULLANICI="${DB_KULLANICI:-derli}"
ANA_DB="${ANA_DB:-derli}"
[ -f "$kaynak/firma-$slug.dump" ] || { echo "Yedek yok: $kaynak/firma-$slug.dump" >&2; exit 1; }
db="$(docker exec "$DB_KAP" psql -U "$DB_KULLANICI" -d "$ANA_DB" -Atc "select db_name from tenant where slug = '$slug'")"
[ -n "$db" ] || { echo "Firma listede yok: $slug (önce firmayı kaydedin ya da ana veritabanını geri yükleyin)" >&2; exit 1; }
read -r -p "$slug firmasının bugünkü verisi silinip $kaynak yedeği yüklenecek. Devam etmek için firmanın adını yazın: " onay
[ "$onay" = "$slug" ] || { echo "Vazgeçildi."; exit 1; }
docker exec -i "$DB_KAP" pg_restore -U "$DB_KULLANICI" -d "$db" --clean --if-exists --no-owner < "$kaynak/firma-$slug.dump"
if [ -f "$kaynak/firma-$slug-dosyalar.tar.gz" ]; then
  mkdir -p "$DOSYA_DIR/firmalar/$slug"
  tar -xzf "$kaynak/firma-$slug-dosyalar.tar.gz" -C "$DOSYA_DIR/firmalar/$slug"
fi
echo "$slug geri yüklendi."
