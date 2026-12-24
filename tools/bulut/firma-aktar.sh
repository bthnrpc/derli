#!/usr/bin/env bash
# Başka bir kurulumda (tek firmalı kurulum, geliştirme bilgisayarı) hazırlanmış veritabanını ortak buluta firma olarak alır:
# dökümü yeni bir firma veritabanına yükler, dosya klasörünü yerine koyar, yöneticinin şifresini yeniler ve firmayı listeye ekler.
# Firma ücretli olarak açılır (deneme süresi işlemez). Var olan hiçbir firmaya dokunmaz; ad alınmışsa durur.
#
# Kullanım:  ./firma-aktar.sh <adres> "<Firma adı>" <döküm.dump> [dosya-klasörü] [--acik uygulama,uygulama] [--yonetici kullanıcı]
#   adres       firmanın alt alan adı (küçük harf, rakam, tire; harfle başlar)
#   döküm       pg_dump -Fc ile alınmış dosya
#   dosya-kl.   o kurulumun dosya klasörü (DERLI_FILES_DIR); ekler ve şifre anahtarı oradadır
#   --acik      firmada açık kalacak uygulamalar (ihtiyaç duydukları kendiliğinden açılır); verilmezse hepsi açıktır
#   --yonetici  şifresi yenilenecek yönetici (varsayılan admin)
# Örnek:     ./firma-aktar.sh ornekfirma "Örnek Büro Makineleri" ornek.dump ./ornek-dosyalar --acik servis,stok,satis,talep
set -euo pipefail
cd "$(dirname "$0")"
[ -f .env ] || { echo "Önce kur.sh çalıştırılmalı." >&2; exit 1; }
set -a; . ./.env; set +a
DB_KAP="${DB_KAP:-${PROJE_ADI:-derli}-db}"; DB_KULLANICI="${DB_KULLANICI:-derli}"; ANA_DB="${ANA_DB:-derli}"; DOSYA_DIR="${DOSYA_DIR:-./dosyalar}"

slug=""; ad=""; dokum=""; klasor=""; acik=""; yonetici="admin"
while [ $# -gt 0 ]; do
  case "$1" in
    --acik) acik="$2"; shift 2 ;;
    --yonetici) yonetici="$2"; shift 2 ;;
    *) if [ -z "$slug" ]; then slug="$1"; elif [ -z "$ad" ]; then ad="$1"; elif [ -z "$dokum" ]; then dokum="$1"; else klasor="$1"; fi; shift ;;
  esac
done
[ -n "$dokum" ] || { sed -n 2,13p "$0" >&2; exit 1; }
[[ "$slug" =~ ^[a-z][a-z0-9-]{2,39}$ ]] || { echo "Adres 3-40 harf olmalı; küçük harf, rakam ve tire, harfle başlar: $slug" >&2; exit 1; }
case " www api app admin mail kontrol derli destek kayit " in *" $slug "*) echo "Bu adres ayrılmış: $slug" >&2; exit 1 ;; esac
[[ "$yonetici" =~ ^[A-Za-z0-9._-]+$ ]] || { echo "Yönetici adı geçersiz: $yonetici" >&2; exit 1; }
[ -f "$dokum" ] || { echo "Döküm yok: $dokum" >&2; exit 1; }
[ -z "$klasor" ] || [ -d "$klasor" ] || { echo "Dosya klasörü yok: $klasor" >&2; exit 1; }
db="derli_t_${slug//-/_}"

sql() { docker exec -i "$DB_KAP" psql -U "$DB_KULLANICI" -v ON_ERROR_STOP=1 -d "$1" -At "${@:2}"; }
[ -z "$(sql "$ANA_DB" -c "select 1 from tenant where slug = '$slug' or db_name = '$db' union all select 1 from pg_database where datname = '$db'")" ] \
  || { echo "Bu adres ya da veritabanı zaten var: $slug" >&2; exit 1; }
[ ! -e "$DOSYA_DIR/firmalar/$slug" ] || { echo "Dosya klasörü zaten var: $DOSYA_DIR/firmalar/$slug" >&2; exit 1; }

vazgec() { echo "Yarıda kaldı, açılan veritabanı siliniyor." >&2; sql "$ANA_DB" -c "drop database if exists \"$db\"" >/dev/null || true; }
trap vazgec ERR
echo "Veritabanı yükleniyor ($db)..."
sql "$ANA_DB" -c "create database \"$db\"" >/dev/null
docker exec -i "$DB_KAP" pg_restore -U "$DB_KULLANICI" -d "$db" --no-owner --no-privileges --exit-on-error < "$dokum"

surum() { sql "$1" -c "select coalesce(max(version::int), 0) from flyway_schema_history where success"; }
gelen="$(surum "$db")"; buradaki="$(surum "$ANA_DB")"
[ "$gelen" -le "$buradaki" ] || { echo "Döküm bu sunucudaki programdan yeni (V$gelen > V$buradaki). Önce programı güncelleyin." >&2; false; }
[ -n "$(sql "$db" -c "select 1 from app_user where username = '$yonetici' and role = 'ADMIN' and active")" ] \
  || { echo "Dökümde etkin yönetici yok: $yonetici (--yonetici ile verin)" >&2; false; }

# Yöneticinin şifresi yenilenir: eski kurulumun şifresi canlıya taşınmaz
yeni="$(head -c 48 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c 16)"
sql postgres -c "create extension if not exists pgcrypto" >/dev/null
ozet="$(sql postgres -c "select crypt('$yeni', gen_salt('bf', 10))")"
sql "$db" -v ozet="$ozet" -v ad="$ad" >/dev/null <<SQL
update app_user set password_hash = :'ozet' where username = '$yonetici';
update app_settings set company_name = :'ad' where coalesce(company_name, '') = '';
SQL

if [ -n "$acik" ]; then
  # Listede olmayan uygulamalar kapatılır; açık bir uygulamanın ihtiyaç duyduğu da açık kalır
  acik=",$acik,"
  case "$acik" in *,servis,*|*,abonelik,*|*,pos,*|*,kiralama,*) acik="${acik}satis," ;; esac
  case "$acik" in *,kiralama,*) acik="${acik}abonelik,stok," ;; esac
  case "$acik" in *,satis,*|*,satinalma,*) acik="${acik}finans," ;; esac
  for k in stok finans satis satinalma servis proje personel talep firsat abonelik kiralama pos destek; do
    case "$acik" in *",$k,"*) d=true ;; *) d=false ;; esac
    sql "$db" -c "delete from module_choice where key = '$k'; insert into module_choice (key, open) values ('$k', $d)" >/dev/null
  done
fi

if [ -n "$klasor" ]; then
  echo "Dosyalar kopyalanıyor..."
  mkdir -p "$DOSYA_DIR/firmalar/$slug"
  cp -a "$klasor/." "$DOSYA_DIR/firmalar/$slug/"
  chown -R 10001 "$DOSYA_DIR/firmalar/$slug" 2>/dev/null || sudo chown -R 10001 "$DOSYA_DIR/firmalar/$slug" 2>/dev/null || echo "UYARI: klasörün sahibi 10001 yapılamadı; elle düzeltin: chown -R 10001 $DOSYA_DIR/firmalar/$slug" >&2
fi

sql "$ANA_DB" -v ad="$ad" -v slug="$slug" -v db="$db" >/dev/null <<'SQL'
insert into tenant (slug, name, db_name, status) values (:'slug', :'ad', :'db', 'PAID');
SQL
trap - ERR

if [ "$gelen" -lt "$buradaki" ]; then
  echo "Döküm eski sürümde (V$gelen); program yeniden başlatılıyor, açılışta V$buradaki sürümüne güncellenecek..."
  docker compose restart app >/dev/null
fi
diger="$(sql "$db" -c "select string_agg(username, ', ') from app_user where active and username <> '$yonetici'")"
cat <<BILGI

Firma alındı: https://${slug}.${DERLI_DOMAIN}
Yönetici: ${yonetici} / ${yeni}
Bu şifre bir daha gösterilmez; ilk girişte değiştirin.
BILGI
[ -z "$diger" ] || echo "UYARI: şu kullanıcıların şifresi eski kurulumdaki gibi kaldı, değiştirin: $diger"
