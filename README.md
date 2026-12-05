# Боти мағозаи алмос + DC Notifier (нусха)

Ин нусхаи пурраи кодҳост. Ҳамаи маълумоти соҳиби пештара иваз шудааст:
`@YOUR_SHOP_BOT`, `@your_channel`, `@your_support`, корт `0000…`, телефон
`900000000`, роҳи сервер `/var/www/YOUR_USER/data`, репо `YOUR_GITHUB/YOUR_REPO`.
Токен, парол ва калидҳо дар код **нестанд** — шумо онҳоро дар сервер мегузоред.

## Чӣ дар дохил аст
| Папка | Чист |
|---|---|
| `autopay-server/` | Боти асосӣ (`bot.py`), боти дастгирӣ (`supportbot.py`), боти чатҳои шахсӣ бо AI (`orderbot.py`) ва скриптҳои сервер |
| `dc-notifier/` | Барномаи Android: хабарҳои Душанбе Ситиро ба бот мефиристад (автопардохт) |
| `.github/workflows/build-apk.yml` | GitHub худаш APK-и DC Notifier-ро месозад |

## 1. Он чи бояд иваз кунед
1. **`autopay-server/env.example.py`** → номашро **`env.py`** кунед ва пур кунед:
   токени бот, ID-и админ, канал, база, калиди таъминкунанда.
2. **`orderbot_config.example.py`** → `orderbot_config.py` (агар orderbot лозим бошад).
3. **`supportbot_config.example.py`** → `supportbot_config.py` (агар боти дастгирӣ лозим бошад).
4. Дар **`orderbot.py`** сатри `SHOP_BOT_USERNAME = "@YOUR_SHOP_BOT"`-ро ба номи боти худ иваз кунед.
5. Дар **`deploy.sh`** `YOUR_GITHUB/YOUR_REPO`-ро ба репои худ иваз кунед.
6. Дар **`keepalive.sh`, `setup_server.sh`, `deploy.sh`** ва чанд скрипти `.py`
   роҳи `/var/www/YOUR_USER/data`-ро ба папкаи худ дар сервер иваз кунед.
7. Баъди оғози бот, дар **панели админ** (`/admin` → ⚙️ Танзимот):
   **рақами корт**, **рақами телефон**, маҳсулот ва нархҳоро гузоред.

⚠️ `env.py` ва `*_config.py`-ро ҳеҷ гоҳ ба GitHub набароред (дар онҳо калидҳо ҳастанд).

## 2. Насб дар сервер (Python 3.11+, MySQL/MariaDB)
1. Ҳамаи файлҳои `autopay-server/`-ро ба папкаи сервер бардоред.
2. Дар Shell: `bash ~/setup_server.sh` — venv, китобхонаҳо ва оғози ботҳо.
3. Дар «Планировщик (cron)»-и хостинг: ҳар дақиқа
   `bash /var/www/YOUR_USER/data/keepalive.sh` (ботҳоро зинда нигоҳ медорад).
4. Навсозии минбаъда аз GitHub: `bash ~/deploy.sh` (дар `~/.gh_token` токени GitHub).

## 3. DC Notifier (Android)
1. Папкаи `dc-notifier/` ва `.github/`-ро ба репои GitHub-и худ гузоред —
   GitHub Actions APK-ро худкор месозад (Releases → DCNotifier.apk).
2. Боти алоҳидаи «notifier» созед ва онро бо боти асосӣ дар канали махфӣ админ кунед;
   ID-и ҳамин канал = `NOTIFIER_CHAT_ID` дар `env.py`.
3. Дар бот: ⚙️ Танзимот → 🤖 Автопардохт → 🔐 Калиди нав. Калидро дар барнома гузоред.
4. Тафсилот: `dc-notifier/README.md`.

ℹ️ Номи пакети барнома `tj.dilovar.dcnotifier` монд (иваз кардани он сохтани
барномаро вайрон карда метавонад). Ин ба кор халал намерасонад.
