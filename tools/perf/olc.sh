#!/bin/bash
# Performans ölçümü: ana ekranların uçları için süre (ısınmış ikinci çağrı), çalışan SQL sayısı ve sıkıştırılmış cevap boyutu.
# Kullanım (Git Bash): bash tools/perf/olc.sh <port> <veritabani>
# Hazırlık: boş bir veritabanı açılır, uygulama o veritabanıyla bir kez başlatılır (şema kurulur), sonra tools/perf/hacim.sql yüklenir:
#   docker exec derli-db-1 createdb -U derli derli_perf
#   DERLI_PORT=8096 DERLI_DB_URL=jdbc:postgresql://localhost:5460/derli_perf DERLI_ADMIN_PASSWORD=derli-demo java -jar backend/build/libs/derli.jar
#   docker cp tools/perf/hacim.sql derli-db-1:/tmp/hacim.sql && MSYS_NO_PATHCONV=1 docker exec derli-db-1 psql -U derli -d derli_perf -q -f /tmp/hacim.sql
# Ölçüm sırasında veritabanı sunucusunda geçici olarak log_statement açılır ve sonunda kapatılır; iş bitince veritabanı silinir (dropdb).
PORT=$1; DB=$2; B=http://localhost:$PORT
q() { docker exec derli-db-1 psql -U derli -d $DB -tAc "$1"; }
C=$(q "select min(id) + 7 from customer"); I=$(q "select max(id) from invoice"); T=$(q "select max(id) from ticket"); S=$(q "select max(id) from sale_order where status = 'DONE'"); D=$(q "select max(id) from device")
docker exec derli-db-1 psql -U derli -d $DB -qtAc "alter system set log_statement='all'" -c "select pg_reload_conf()" >/dev/null
rm -f cj.txt; curl -s -c cj.txt $B/api/auth/csrf -o /dev/null; TOK=$(grep XSRF-TOKEN cj.txt | awk '{print $7}')
curl -s -b cj.txt -c cj.txt -H "X-XSRF-TOKEN: $TOK" -H "Content-Type: application/json" -d '{"username":"admin","password":"derli-demo"}' $B/api/auth/login -o /dev/null
printf "%-42s %8s %7s %9s\n" "uç" "süre ms" "sorgu" "boyut KB"
for p in /auth/me /dashboard /lookup/definitions /lookup/customers /lookup/devices /customers/page "/customers/page?q=1500" "/customers/page?f=borclu&sort=balance&desc=true" /customers/$C /customers/$C/summary /customers/$C/ledger "/customers/$C/statement?open=true" /invoices/page "/invoices/page?f=geciken&sort=open&desc=true" "/invoices/page?customerId=$C" /invoices/$I /tickets/page "/tickets/page?f=ACTIVE&group=state" "/tickets/page?q=sn-4321" "/tickets/page?active=true&size=500" /tickets/summary /tickets/$T /devices/page "/devices/page?q=iR+2010" /sales/page /sales/$S /products/page /purchases/page /cheques/page; do
  curl -s -b cj.txt -o /dev/null "$B/api$p"; sleep 0.2
  ST=$(date -u +%Y-%m-%dT%H:%M:%S.%NZ); sleep 0.2
  R=$(curl -s --compressed -b cj.txt -o /dev/null -w "%{http_code} %{time_total} %{size_download}" "$B/api$p"); sleep 0.4
  N=$(docker logs --since "$ST" derli-db-1 2>&1 | grep -c "LOG:  execute\|LOG:  statement")
  set -- $R; printf "%-42s %8s %7d %9s  %s\n" "$p" "$(awk -v t=$2 'BEGIN{printf "%.0f", t*1000}')" "$N" "$(awk -v s=$3 'BEGIN{printf "%.0f", s/1024}')" "$([ "$1" != 200 ] && echo "HTTP $1")"
done
docker exec derli-db-1 psql -U derli -d $DB -qtAc "alter system reset log_statement" -c "select pg_reload_conf()" >/dev/null; rm -f cj.txt
