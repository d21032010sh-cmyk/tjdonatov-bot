#!/bin/bash
# setup_server.sh — ЯКБОРА: Python-муҳит (venv), китобхонаҳо ва cron-ро
# месозад, то ботҳо бе pm2 кор кунанд ва ҳар дақиқа санҷида шаванд.
#   bash ~/setup_server.sh

DIR="${DEPLOY_DIR:-$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)}"
red()   { echo -e "\033[31m$*\033[0m"; }
green() { echo -e "\033[32m$*\033[0m"; }
cd "$DIR" || { red "❌ Папка нест: $DIR"; exit 1; }

echo "🐍 $(python3 --version)"

# 1. venv
if [ ! -x "$DIR/venv/bin/python" ]; then
    echo "📦 Сохтани venv..."
    if ! python3 -m venv "$DIR/venv" 2>/tmp/venv_err_$$; then
        # Баъзе серверҳо ensurepip надоранд — venv бе pip ва pip аз интернет
        rm -rf "$DIR/venv"
        if python3 -m venv --without-pip "$DIR/venv" 2>>/tmp/venv_err_$$ &&
           curl -fsSL https://bootstrap.pypa.io/get-pip.py -o /tmp/get-pip_$$.py &&
           "$DIR/venv/bin/python" /tmp/get-pip_$$.py -q 2>>/tmp/venv_err_$$; then
            rm -f /tmp/get-pip_$$.py
        else
            red "❌ venv сохта нашуд:"; tail -5 /tmp/venv_err_$$
            rm -rf "$DIR/venv"; rm -f /tmp/venv_err_$$ /tmp/get-pip_$$.py
            red "Ин скриншотро ба Claude фиристед."
            exit 1
        fi
    fi
    rm -f /tmp/venv_err_$$
fi

# 2. Китобхонаҳо
echo "📥 Насби китобхонаҳо (1-3 дақиқа)..."
"$DIR/venv/bin/python" -m pip install -q --upgrade pip >/dev/null 2>&1
if ! "$DIR/venv/bin/python" -m pip install -q -r "$DIR/requirements.txt"; then
    red "❌ Насби китобхонаҳо нашуд — скриншотро ба Claude фиристед."
    exit 1
fi
if ! "$DIR/venv/bin/python" -c "import aiogram, aiomysql, PIL; print('aiogram', aiogram.__version__)"; then
    red "❌ Китобхонаҳо бор намешаванд — скриншотро ба Claude фиристед."
    exit 1
fi

# 3. Cron — ҳар дақиқа keepalive.sh (сатрҳои дигари cron-и шумо мемонанд)
LINE="* * * * * bash $DIR/keepalive.sh >/dev/null 2>&1"
if command -v crontab >/dev/null; then
    ( crontab -l 2>/dev/null | grep -v 'keepalive.sh'; echo "$LINE" ) | crontab -
    if crontab -l 2>/dev/null | grep -q keepalive.sh; then
        green "⏰ Cron насб шуд (ҳар дақиқа санҷиш)"
    else
        red "⚠️ Хостинг cron-и терминалро манъ кардааст — дар ISPmanager «Планировщик» илова кунед:"
        echo "$LINE"
    fi
else
    red "⚠️ crontab нест — дар ISPmanager «Планировщик (cron)» илова кунед:"
    echo "$LINE"
fi

# 4. Сар кардан
bash "$DIR/keepalive.sh" restart
sleep 15
bash "$DIR/keepalive.sh" status
echo
if [ -n "$(pgrep -u "$(id -u)" -f "^$DIR/venv/bin/python $DIR/bot\.py\$")" ]; then
    green "✅ ТАЙЁР! Боти асосӣ кор мекунад."
else
    red "❌ Боти асосӣ сар нашуд. Инро нависед ва скриншот фиристед:"
    echo "tail -30 $DIR/logs/bot.log"
fi
