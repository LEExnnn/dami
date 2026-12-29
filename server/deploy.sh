#!/bin/sh
# Run on the target host. Do not supply credentials. Input is the public DNS name only.
set -eu
umask 077
cd "$(dirname "$0")"
case "${1:-}" in
  -h|--help) echo '在已配域名的服务器上运行 sh deploy.sh 你的域名。无需带 https:// 或端口。';exit 0;;
esac
domain="${1:-}"
saved=''
if [ -f .env ]; then saved=$(sed -n 's/^DOMAIN=//p' .env | head -n 1); fi
if [ -z "$domain" ]; then domain="$saved"; fi
if [ -z "$domain" ]; then printf '请输入已经指向这台服务器的域名：'; IFS= read -r domain; fi
if ! printf '%s\n' "$domain" | LC_ALL=C awk -F. '
    NF<2 || length>253 || $NF !~ /^[a-zA-Z]+$/ {exit 1}
    {for(i=1;i<=NF;i++)if(length($i)>63||$i!~/^[a-zA-Z0-9-]+$/||$i~/^-/||$i~/-$/) exit 1}
    END{if(NR!=1)exit 1}'; then
  echo '请只写完整域名，例如 baby.example.com，不要附带端口或路径。' >&2
  exit 2
fi
if [ -f .env ] && [ "$domain" != "$saved" ]; then
  echo '已有 .env，保留原设置。换地址请先手动核实和修改 DOMAIN。' >&2
  exit 2
fi
if ! docker compose version >/dev/null 2>&1 || ! command -v curl >/dev/null; then
  echo '需要先装好 Docker、Compose 插件和 curl。' >&2
  exit 1
fi
export DOMAIN="$domain"
if [ ! -f .env ]; then printf 'DOMAIN=%s\n' "$DOMAIN" > .env; fi
docker compose config --quiet
docker compose up -d --build
echo '正在等待 HTTPS 就绪。'
i=0
until curl --silent --fail --max-time 5 "https://$DOMAIN/health" | grep -q '"ok":true'; do
  i=$((i+1))
  if [ "$i" -ge 12 ]; then
    echo '暂时没通过联网检查。先检查域名解析和 80、443 端口，再看 docker compose logs --tail=40 proxy。' >&2
    exit 1
  fi
  sleep 4
done
echo "已经通过检查：https://$DOMAIN/health"
echo '现在可在私密终端取码。只把对应的码交给本人。'
printf 'docker compose exec -T api node --no-warnings app.mjs codes https://%s\n' "$DOMAIN"
