"""
set_orderbot_db.py — orderbot-ро ба базаи нав (баъди кӯчидани хостинг)
пайваст мекунад: дар orderbot_config.py хост, порт, корбар ва паролро иваз
мекунад ва фавран месанҷад.

    ~/venv/bin/python ~/set_orderbot_db.py orderbot_ro 'ПАРОЛ'

Хост ва порт аз танзимоти боти асосӣ (env.py) гирифта мешаванд.
"""
import asyncio
import os
import re
import shutil
import sys
import time

DIR = os.path.dirname(os.path.abspath(__file__))
CFG = os.path.join(DIR, "orderbot_config.py")
sys.path.insert(0, DIR)
os.chdir(DIR)
import config  # noqa: E402  — порти базаро аз env.py мегирад
import aiomysql  # noqa: E402


def set_value(text: str, key: str, value) -> str:
    literal = str(value) if isinstance(value, int) else repr(str(value))
    pat = re.compile(rf"^{key}\s*=.*$", re.M)
    if pat.search(text):
        return pat.sub(lambda _m: f"{key} = {literal}", text, count=1)
    return text.rstrip("\n") + f"\n{key} = {literal}\n"


async def check(user: str, password: str) -> str:
    try:
        conn = await aiomysql.connect(host=config.DB_HOST, port=int(config.DB_PORT),
                                      user=user, password=password,
                                      db=config.DB_NAME, connect_timeout=10)
        async with conn.cursor() as cur:
            await cur.execute("SELECT COUNT(*) FROM orders")
            n = (await cur.fetchone())[0]
        conn.close()
        return f"✅ orderbot ба база пайваст шуд ({user}@{config.DB_HOST}:{config.DB_PORT}), фармоишҳо: {n}"
    except Exception as e:
        return f"❌ Пайваст нашуд ({user}@{config.DB_HOST}:{config.DB_PORT}): {e}"


if __name__ == "__main__":
    if len(sys.argv) != 3:
        print("Истифода: ~/venv/bin/python ~/set_orderbot_db.py orderbot_ro 'ПАРОЛ'")
        sys.exit(1)
    user, password = sys.argv[1], sys.argv[2]
    result = asyncio.run(check(user, password))
    print(result)
    if not result.startswith("✅"):
        print("orderbot_config.py иваз НАШУД.")
        sys.exit(1)
    text = open(CFG, encoding="utf-8").read()
    shutil.copy2(CFG, f"{CFG}.bak-{int(time.time())}")
    for key, val in (("DB_HOST", config.DB_HOST), ("DB_PORT", int(config.DB_PORT)),
                     ("DB_USER", user), ("DB_PASSWORD", password),
                     ("DB_NAME", config.DB_NAME)):
        text = set_value(text, key, val)
    open(CFG, "w", encoding="utf-8").write(text)
    print("💾 orderbot_config.py навсозӣ шуд. Акнун: bash ~/keepalive.sh restart orderbot")
