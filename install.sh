#!/bin/bash
# install.sh — ботро аз GitHub мегирад, env.py-ро месозад ва ба кор медарорад.
# Дар Shell-и хостинг:
#   bash <(curl -fsSL https://raw.githubusercontent.com/d21032010sh-cmyk/tjdonatov-bot/main/install.sh)
# Бори дигар иҷро кунед — код навсозӣ мешавад, env.py дасто намехӯрад.

REPO="${REPO:-d21032010sh-cmyk/tjdonatov-bot}"
BRANCH="${BRANCH:-main}"
DIR="${DEPLOY_DIR:-$HOME}"

red()   { echo -e "\033[31m$*\033[0m"; }
green() { echo -e "\033[32m$*\033[0m"; }
ask()   { local v; read -r -p "$1" v </dev/tty; echo "$v"; }

mkdir -p "$DIR" && cd "$DIR" || { red "❌ Папка нест: $DIR"; exit 1; }
echo "📁 Папка: $DIR"

# 1. Боркунии код (агар репо махфӣ бошад — токени GitHub дар ~/.gh_token)
AUTH=()
[ -s "$HOME/.gh_token" ] && AUTH=(-H "Authorization: Bearer $(tr -d ' \r\n' < "$HOME/.gh_token")")
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
echo "📥 Боркунӣ аз GitHub ($REPO)..."
if ! curl -fsSL --retry 3 "${AUTH[@]}" \
        "https://api.github.com/repos/$REPO/tarball/$BRANCH" -o "$TMP/src.tgz"; then
    red "❌ Аз GitHub бор нашуд. Номи репо дуруст аст? Агар репо махфӣ бошад, токенро ба ~/.gh_token нависед."
    exit 1
fi
tar -xzf "$TMP/src.tgz" -C "$TMP" || { red "❌ Архив кушода нашуд"; exit 1; }
SRC="$(find "$TMP" -maxdepth 2 -type d -name autopay-server | head -1)"
[ -d "$SRC" ] || { red "❌ Дар репо папкаи autopay-server нест"; exit 1; }

# Файлҳои махфӣ ва маълумоти корӣ ҳеҷ гоҳ иваз намешаванд
for f in env.py orderbot_config.py supportbot_config.py; do rm -f "$SRC/$f"; done
cp -r "$SRC"/. "$DIR"/
green "✅ Код гузошта шуд"

# 2. env.py — танҳо бори аввал
if [ ! -f "$DIR/env.py" ]; then
    echo
    echo "🔐 Танзимоти бот (ҳамаашро танҳо ҳамин ҷо нависед, ба чат НАФИРИСТЕД)"
    TOKEN="$(ask 'Токени бот аз @BotFather: ')"
    DB_NAME="$(ask 'Номи база (пурра, аз панел): ')"
    DB_USER="$(ask 'Номи корбари база (пурра): ')"
    read -r -s -p 'Пароли база (дида намешавад): ' DB_PASS </dev/tty; echo
    SUPPORT="$(ask 'Username-и шумо барои дастгирӣ (масалан @dilshod): ')"
    CHANNEL="$(ask 'Канали шумо (масалан @mychannel, агар нест — Enter): ')"
    [ -n "$CHANNEL" ] || CHANNEL="@TJDonatov_bot"
    CH_URL="https://t.me/${CHANNEL#@}"
    py_str() { python3 -c 'import json,sys; print(json.dumps(sys.argv[1]))' "$1"; }
    cat > "$DIR/env.py" <<EOF
# env.py — танзимоти @TJDonatov_bot. Ба ҳеҷ кас нишон надиҳед.
import os
os.environ["BOT_TOKEN"] = $(py_str "$TOKEN")
os.environ["BOT_USERNAME"] = "TJDonatov_bot"
os.environ["ADMIN_IDS"] = "8085107487"
os.environ["CHANNEL_ID"] = $(py_str "$CHANNEL")
os.environ["CHANNEL_URL"] = $(py_str "$CH_URL")
os.environ["SUPPORT_USERNAME"] = $(py_str "$SUPPORT")
os.environ["REVIEW_CHANNEL_URL"] = $(py_str "$CH_URL")
os.environ["ROZIGIHO_CHANNEL"] = ""
os.environ["LOG_CHANNEL_ID"] = ""
os.environ["NOTIFIER_CHAT_ID"] = "0"
os.environ["DB_HOST"] = "localhost"
os.environ["DB_PORT"] = "3306"
os.environ["DB_USER"] = $(py_str "$DB_USER")
os.environ["DB_PASSWORD"] = $(py_str "$DB_PASS")
os.environ["DB_NAME"] = $(py_str "$DB_NAME")
os.environ["FAZER_KEY"] = ""
os.environ["USD_TO_TJS_RATE"] = "9.5"
os.environ["REFERRAL_PERCENT"] = "5"
EOF
    chmod 600 "$DIR/env.py"
    green "✅ env.py сохта шуд"
else
    green "✅ env.py аллакай ҳаст — дасто нахӯрд"
fi

# 3. Ботҳои иловагӣ (AI ва дастгирӣ) то танзим нашудан хомӯш
[ -f "$DIR/orderbot_config.py" ]   || touch "$DIR/.stop_orderbot"
[ -f "$DIR/supportbot_config.py" ] || touch "$DIR/.stop_supportbot"

# 4. Python, китобхонаҳо, cron ва оғоз
if [ -x "$DIR/venv/bin/python" ]; then
    "$DIR/venv/bin/python" -m pip install -q -r "$DIR/requirements.txt"
    bash "$DIR/keepalive.sh" restart bot
    sleep 15
    bash "$DIR/keepalive.sh" status
else
    bash "$DIR/setup_server.sh"
fi
