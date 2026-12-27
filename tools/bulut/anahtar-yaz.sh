#!/usr/bin/env bash
# Yapay zekâ anahtarını bir dosyadan okuyup sunucudaki ayar dosyasına yazar. Anahtar ekrana basılmaz.
# Kullanım: tools/bulut/anahtar-yaz.sh <anahtarın durduğu dosya> [model]
set -euo pipefail
burasi="$(cd "$(dirname "$0")" && pwd)"
. "$burasi/deploy.env"
export SSH_AUTH_SOCK="${SSH_AUTH_SOCK:-$HOME/.ssh/derli-agent.sock}"
dosya="${1:?anahtarın durduğu dosyayı verin}"
model="${2:-claude-haiku-5-5}"
K="$(grep -o 'sk-ant-[A-Za-z0-9_-]*' "$dosya" | head -1 || true)"
[ -n "$K" ] || { echo "Dosyada sk-ant- ile başlayan bir anahtar bulunamadı"; exit 1; }
# Eski satırlar silinir, yenisi yazılır
printf 'DERLI_AI_KEY=%s\nDERLI_AI_MODEL=%s\n' "$K" "$model" | $DERLIP_SSH "cd $DERLIP_KLASOR && grep -v '^DERLI_AI_KEY=\|^DERLI_AI_MODEL=' .env > .env.yeni; cat >> .env.yeni; chmod 600 .env.yeni; mv .env.yeni .env"
echo "yazildi (model: $model). Uygulamanın görmesi için canlıya gönderin."
