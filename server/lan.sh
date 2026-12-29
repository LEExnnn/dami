#!/bin/sh
set -eu
umask 077
cd "$(dirname "$0")"
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
data="${DAMI_DATA:-$HOME/Library/Application Support/SproutSample}"
export DAMI_DATA="$data"
mkdir -p "$data"
if ! node --no-warnings -e "require('node:sqlite')" >/dev/null 2>&1; then
  echo '需要 Node.js 22.13 以上版本。'
  exit 1
fi
ip="${DAMI_IP:-}"
if [ -z "$ip" ]; then
  for device in en0 en1 en2 en3 en4 en5 en6; do
    addr="$(ipconfig getifaddr "$device" 2>/dev/null || true)"
    case "$addr" in
      10.*|192.168.*|172.1[6-9].*|172.2[0-9].*|172.3[0-1].*) ip="$addr"; break ;;
    esac
  done
fi
case "$ip" in
  10.*|192.168.*|172.1[6-9].*|172.2[0-9].*|172.3[0-1].*|127.0.0.1) ;;
  *) echo '请先连接家里的 Wi-Fi，再重新打开。';exit 1;;
esac
export DAMI_CERT="$data/home.pem" DAMI_KEY="$data/home.key"
export HOST="$ip" PORT="${PORT:-8433}"
san="${DAMI_SAN:-$ip}"
if [ ! -f "$DAMI_CERT" ] || [ ! -f "$DAMI_KEY" ] || [ "$(cat "$data/host" 2>/dev/null || true)" != "$san" ] ||
  ! openssl x509 -checkend 3600 -noout -in "$DAMI_CERT" >/dev/null 2>&1; then
  openssl req -x509 -newkey rsa:3072 -sha256 -nodes -days 365 -subj "/CN=Dami Home" \
    -addext "subjectAltName=IP:$san" -keyout "$DAMI_KEY.tmp" -out "$DAMI_CERT.tmp" 2>"$data/certificate.log" ||
    { echo "生成证书失败，详情在 $data/certificate.log";exit 1; }
  mv "$DAMI_KEY.tmp" "$DAMI_KEY"
  mv "$DAMI_CERT.tmp" "$DAMI_CERT"
  printf '%s' "$san" > "$data/host"
fi
node --no-warnings app.mjs codes "https://$san:$PORT" | node cards.mjs "$data/家庭码.html"
echo "家人码在 $data/家庭码.html"
echo '请让手机和电脑连同一个家庭 Wi-Fi，电脑保持唤醒。'
echo '用完按 Control + C 就会停止同步，手机仍能记事和提醒。'
if [ "${DAMI_SHOW:-1}" = "1" ] && [ "$(uname -s)" = Darwin ]; then open "$data/家庭码.html"; fi
exec node --no-warnings app.mjs serve
