# env.example.py — НАМУНА. Номашро ба env.py иваз кунед, қиматҳоро пур кунед
# ва ДАР СЕРВЕР нигоҳ доред (ба GitHub набароред — дар он калидҳо ҳастанд).
import os

# ── Telegram ──
os.environ["BOT_TOKEN"] = "1234567890:AA..."          # аз @BotFather
os.environ["BOT_USERNAME"] = "TJDonatov_bot"           # номи бот бе @
os.environ["ADMIN_IDS"] = "8085107487"                  # ID-и Telegram-и админҳо (бо вергул)
os.environ["CHANNEL_ID"] = "@your_channel"             # обунаи ҳатмӣ (бот бояд админи канал бошад)
os.environ["CHANNEL_URL"] = "https://t.me/your_channel"
os.environ["SUPPORT_USERNAME"] = "@your_support"
os.environ["REVIEW_CHANNEL_URL"] = "https://t.me/your_reviews"
os.environ["ROZIGIHO_CHANNEL"] = ""                    # канали хабари фармоишҳо (ихтиёрӣ)
os.environ["LOG_CHANNEL_ID"] = ""                      # ихтиёрӣ
os.environ["NOTIFIER_CHAT_ID"] = "-1001234567890"      # канале, ки DC Notifier ба он менависад

# ── База (MySQL/MariaDB) ──
os.environ["DB_HOST"] = "127.0.0.1"
os.environ["DB_PORT"] = "3306"
os.environ["DB_USER"] = "bot_user"
os.environ["DB_PASSWORD"] = "ПАРОЛ"
os.environ["DB_NAME"] = "bot_database"

# ── Донат ──
os.environ["FAZER_KEY"] = ""                           # калиди API-и таъминкунанда
os.environ["USD_TO_TJS_RATE"] = "9.5"
os.environ["REFERRAL_PERCENT"] = "5"
