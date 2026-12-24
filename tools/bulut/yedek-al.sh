#!/usr/bin/env bash
# Gecelik yedek: .env'deki ayarlarla yedek.sh'ı çalıştırır (ana veritabanı ve her firma ayrı ayrı). Zamanlayıcı bunu çağırır.
set -euo pipefail
cd "$(dirname "$0")"
set -a; . ./.env; set +a
DB_KAP="${PROJE_ADI:-derli}-db" DB_KULLANICI=derli ANA_DB=derli DOSYA_DIR="${DOSYA_DIR:-./dosyalar}" YEDEK_DIR="${YEDEK_DIR:-./yedekler}" SAKLA_GUN="${SAKLA_GUN:-14}" ./yedek.sh "$@"
