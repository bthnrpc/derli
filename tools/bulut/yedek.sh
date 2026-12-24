#!/usr/bin/env bash
# Ortak bulutun yedeği: ana veritabanı ve her firma ayrı ayrı. Her firmanın kendi veritabanı ve kendi dosya klasörü olduğu için
# tek bir firma tek başına geri yüklenebilir ya da silinmeden önce yedeği ayrıca saklanabilir.
#
# Kullanım:  ./yedek.sh            bütün firmalar
#            ./yedek.sh firma-adi  yalnızca o firma
# Ayarlar (ortam değişkeni): YEDEK_DIR (varsayılan ./yedekler), DOSYA_DIR (DERLI_FILES_DIR ile aynı), DB_KAP (PostgreSQL kabının adı),
#                            DB_KULLANICI, ANA_DB, SAKLA_GUN (bundan eski yedekler silinir; 0 ise silinmez)
set -euo pipefail
YEDEK_DIR="${YEDEK_DIR:-./yedekler}"
DOSYA_DIR="${DOSYA_DIR:-./data/files}"
DB_KAP="${DB_KAP:-derli-db-1}"
DB_KULLANICI="${DB_KULLANICI:-derli}"
ANA_DB="${ANA_DB:-derli}"
SAKLA_GUN="${SAKLA_GUN:-14}"
gun="$(date +%Y-%m-%d)"
hedef="$YEDEK_DIR/$gun"
mkdir -p "$hedef"

sorgu() { docker exec "$DB_KAP" psql -U "$DB_KULLANICI" -d "$ANA_DB" -Atc "$1"; }
dok() { docker exec "$DB_KAP" pg_dump -U "$DB_KULLANICI" -Fc "$1" > "$2"; }

if [ $# -eq 0 ]; then
  # Ana veritabanı (firma listesi, bekleyen kayıtlar, platformun kendi verisi) ve ana kurulumun dosyaları
  dok "$ANA_DB" "$hedef/ana.dump"
  if [ -d "$DOSYA_DIR" ]; then tar -czf "$hedef/ana-dosyalar.tar.gz" -C "$DOSYA_DIR" --exclude=./firmalar .; fi
  firmalar="$(sorgu "select slug || '|' || db_name from tenant order by slug")"
else
  firmalar="$(sorgu "select slug || '|' || db_name from tenant where slug = '$1'")"
  [ -n "$firmalar" ] || { echo "Firma bulunamadı: $1" >&2; exit 1; }
fi

say=0
while IFS='|' read -r slug db; do
  [ -n "$slug" ] || continue
  dok "$db" "$hedef/firma-$slug.dump"
  if [ -d "$DOSYA_DIR/firmalar/$slug" ]; then tar -czf "$hedef/firma-$slug-dosyalar.tar.gz" -C "$DOSYA_DIR/firmalar/$slug" .; fi
  say=$((say + 1))
done <<< "$firmalar"

if [ "$SAKLA_GUN" -gt 0 ] && [ $# -eq 0 ]; then find "$YEDEK_DIR" -mindepth 1 -maxdepth 1 -type d -mtime "+$SAKLA_GUN" -exec rm -rf {} +; fi
echo "$gun: $say firma yedeklendi -> $hedef"
