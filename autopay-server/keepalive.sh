#!/bin/bash
# keepalive.sh — ботҳоро зинда нигоҳ медорад (ба ҷои pm2).
# Cron онро ҳар дақиқа иҷро мекунад: агар ягон бот хомӯш бошад, сар мекунад.
#   bash ~/keepalive.sh          — санҷиш ва сар кардани хомӯшҳо
#   bash ~/keepalive.sh restart bot   — як ботро аз нав сар кардан
#   bash ~/keepalive.sh status   — ҳолати ҳама

DIR="${DEPLOY_DIR:-$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)}"
PY="$DIR/venv/bin/python"
LOGS="$DIR/logs"
BOTS="bot orderbot supportbot"
mkdir -p "$LOGS"

pid_of() {  # танҳо протсесҳои ҳамин корбар, бо роҳи пурраи файл
    pgrep -u "$(id -u)" -f "^$PY $DIR/$1\.py\$" | head -1
}

start() {
    local name="$1"
    [ -f "$DIR/$name.py" ] || return
    local log="$LOGS/$name.log"
    # Лог аз 50 МБ калон шавад — нимаи охиринро нигоҳ медорем
    if [ -f "$log" ] && [ "$(stat -c %s "$log")" -gt 52428800 ]; then
        tail -c 26214400 "$log" > "$log.tmp" && mv "$log.tmp" "$log"
    fi
    echo "=== $(date '+%F %T') оғоз ===" >> "$log"
    # setsid -f: протсеси комилан ҷудо — терминал/cron онро интизор намешавад
    cd "$DIR" || return
    setsid -f "$PY" "$DIR/$name.py" >> "$log" 2>&1 < /dev/null
}

stop() {
    local pid
    pid="$(pid_of "$1")"
    [ -n "$pid" ] || return
    kill "$pid" 2>/dev/null
    for _ in 1 2 3 4 5 6 7 8 9 10; do
        kill -0 "$pid" 2>/dev/null || return
        sleep 1
    done
    kill -9 "$pid" 2>/dev/null
}

case "$1" in
    restart)
        for name in ${2:-$BOTS}; do
            stop "$name"
            # Бе номи бот: ботҳои хомӯшкардашуда (.stop_*) сар намешаванд
            [ -z "$2" ] && [ -f "$DIR/.stop_$name" ] && continue
            start "$name"
        done
        ;;
    stop)
        for name in ${2:-$BOTS}; do stop "$name"; done
        ;;
    status)
        for name in $BOTS; do
            pid="$(pid_of "$name")"
            if [ -n "$pid" ]; then echo "🟢 $name — кор мекунад (pid $pid)"
            else echo "🔴 $name — хомӯш"; fi
        done
        ;;
    *)
        # Ҳолати cron: хомӯшҳоро сар мекунем. Агар файли stop бошад — не.
        for name in $BOTS; do
            [ -f "$DIR/.stop_$name" ] && continue
            [ -n "$(pid_of "$name")" ] || start "$name"
        done
        ;;
esac
