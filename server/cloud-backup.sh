#!/usr/bin/env bash
# Run from the trusted server console. Passphrases are read without echo and sent only through stdin.
set -euo pipefail
umask 077
mode="${1:-help}"
file="${2:-}"
base="$(cd "$(dirname "$0")" && pwd)"
case "$file" in /*) ;; "") ;; *) file="$PWD/$file";; esac
cd "$base"
case "$mode" in
  export)
    : "${file:=$HOME/dami-$(date +%Y%m%d-%H%M%S).dami}"
    if [[ -e "$file" ]]; then echo '文件已存在，请换一个新文件名。' >&2; exit 1; fi
    read -rs -p '新口令（至少 10 个字符，输入不显示）  ' pw; echo
    read -rs -p '请再输入一次  ' again; echo
    [[ "$pw" == "$again" ]] || { echo '两次输入不同。';exit 1; }
    temp=$(mktemp "$file.XXXXXX")
    trap 'rm -f "$temp"' EXIT
    printf '%s\n' "$pw" | docker compose exec -T api node --no-warnings app.mjs export > "$temp"
    unset pw again
    [[ -s "$temp" ]] || { echo '备份未生成。';exit 1; }
    ln "$temp" "$file"
    echo "已保存加密备份  $file"
    ;;
  restore|move-latest)
    [[ -n "$file" && -f "$file" ]] || { echo '请指定现有的家庭备份文件。';exit 1; }
    set --
    if [[ "$mode" == 'move-latest' ]];then
       echo '仅用于原服务已经停止、没有后续写入的最新完整备份。存疑请用 restore。'
       read -r -p '确认这是停机后导出的最新一份，请输入 LATEST  ' sure
       [[ "$sure" == 'LATEST' ]] || exit 1
       set -- --move-latest
    fi
    read -rs -p '请输入电脑备份口令（仅旧版未加密备份可直接回车）  ' pw; echo
    { printf '%s\n' "$pw";cat "$file"; } |
        docker compose run --rm --no-deps -T api node --no-warnings app.mjs restore --pipe "$@"
    unset pw
    ;;
  *) echo 'bash cloud-backup.sh export [新文件] | restore 备份文件 | move-latest 最新备份文件' ;;
esac
