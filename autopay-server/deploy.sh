#!/bin/bash
# deploy.sh — ботро аз GitHub бо ЯК фармон навсозӣ мекунад:
#     bash ~/deploy.sh
#
# Чӣ кор мекунад:
#   1. Худашро ва рӯйхати файлҳоро (deploy_files.txt) аз GitHub мегирад.
#   2. Ҳар файлро ба папкаи муваққатӣ бор мекунад ва синтаксисро месанҷад.
#   3. Аз файлҳои ҳозира нусха мегирад (~/bak/<сана>/).
#   4. Файлҳои навро мегузорад ва ботро аз нав сар мекунад (keepalive.sh;
#      агар venv набошад — аввал setup_server.sh).
#   5. Агар бот баъд аз 20 сония "online" набошад — ХУДКОР нусхаи кӯҳнаро
#      бармегардонад.
#
# Токени GitHub (танҳо хондан) дар ~/.gh_token нигоҳ дошта мешавад.

REPO="d21032010sh-cmyk/tjdonatov-bot"
REF="${1:-main}"
DIR="${DEPLOY_DIR:-$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)}"
TOKEN_FILE="$HOME/.gh_token"
API="https://api.github.com/repos/$REPO/contents/autopay-server"

red()   { echo -e "\033[31m$*\033[0m"; }
green() { echo -e "\033[32m$*\033[0m"; }

if [ ! -s "$TOKEN_FILE" ]; then
    red "❌ Токен нест: $TOKEN_FILE"
    exit 1
fi
TOKEN="$(tr -d ' \r\n' < "$TOKEN_FILE")"

fetch() {  # fetch <файл дар autopay-server> <ҷои сабт>
    curl -fsSL --retry 3 --max-time 60 \
        -H "Authorization: Bearer $TOKEN" \
        -H "Accept: application/vnd.github.raw" \
        "$API/$1?ref=$REF" -o "$2"
}

cd "$DIR" || { red "❌ Папка нест: $DIR"; exit 1; }

PY="$DIR/venv/bin/python"
bot_pid() { pgrep -u "$(id -u)" -f "^$PY $DIR/bot\.py\$" | head -1; }

# 0. Худи скриптро навсозӣ мекунем (барои дафъаи оянда)
if fetch deploy.sh "$HOME/deploy.sh.new"; then
    mv "$HOME/deploy.sh.new" "$HOME/deploy.sh"
fi

# 1. Рӯйхати файлҳо
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
if ! fetch deploy_files.txt "$TMP/list.txt"; then
    red "❌ GitHub ҷавоб надод. Токенро санҷед (мӯҳлаташ гузаштааст?)."
    exit 1
fi
FILES="$(grep -v '^\s*#' "$TMP/list.txt" | tr -d '\r' | xargs)"
echo "📥 Боркунӣ: $FILES"

# 2. Боркунӣ ва санҷиши синтаксис
for f in $FILES; do
    if ! fetch "$f" "$TMP/$f"; then
        red "❌ $f бор нашуд — ҳеҷ чиз иваз нашуд."
        exit 1
    fi
    if [[ "$f" == *.py ]] && ! python3 -m py_compile "$TMP/$f"; then
        red "❌ $f хатои синтаксис дорад — ҳеҷ чиз иваз нашуд."
        exit 1
    fi
done

# 3. Нусхаи эҳтиётӣ
BAK="$HOME/bak/$(date +%Y%m%d-%H%M%S)"
mkdir -p "$BAK"
for f in $FILES; do
    [ -f "$DIR/$f" ] && cp -p "$DIR/$f" "$BAK/$f"
done
echo "💾 Нусха: $BAK"

# 4. Гузоштан ва бозоғоз
for f in $FILES; do
    cp "$TMP/$f" "$DIR/$f"
done
if [ ! -x "$PY" ]; then
    echo "🛠 Бори аввал: сохтани муҳити Python ва cron..."
    bash "$DIR/setup_server.sh" || exit 1
else
    bash "$DIR/keepalive.sh" restart bot
fi
echo "⏳ Санҷиши бот (35 сония)..."
sleep 20
P1="$(bot_pid)"
sleep 15
P2="$(bot_pid)"

# Ҳамон як протсес бояд ҳарду бор зинда бошад (на афтидану аз нав сар шудан)
if [ -n "$P1" ] && [ "$P1" = "$P2" ]; then
    green "✅ ТАЙЁР! Бот кор мекунад. Навсозӣ муваффақ шуд."
    bash "$DIR/keepalive.sh" status
else
    red "❌ Бот сар нашуд — нусхаи кӯҳна баргардонида мешавад..."
    tail -15 "$DIR/logs/bot.log" 2>/dev/null
    # Танҳо коди бот (.py) баргардонида мешавад — скриптҳои ёрирасон
    # (keepalive.sh ва ғ.) мемонанд, то бот боз сар карда шавад
    for f in $FILES; do
        [[ "$f" == *.py ]] || continue
        if [ -f "$BAK/$f" ]; then cp -p "$BAK/$f" "$DIR/$f"; else rm -f "$DIR/$f"; fi
    done
    bash "$DIR/keepalive.sh" restart bot
    red "↩️ Нусхаи кӯҳна баргардонида шуд. Скриншоти ҳамин экранро ба Claude фиристед."
    exit 1
fi
