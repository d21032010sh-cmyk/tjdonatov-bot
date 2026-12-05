"""
set_db_password.py — пароли базаро дар env.py иваз мекунад ва фавран
месанҷад, ки бот бо он ба база пайваст мешавад.

    ~/venv/bin/python ~/set_db_password.py 'ПАРОЛИ_НАВ'
"""
import asyncio
import os
import re
import shutil
import sys
import time

ENV = os.path.join(os.path.dirname(os.path.abspath(__file__)), "env.py")


def replace_password(new: str) -> bool:
    lines = open(ENV, encoding="utf-8").read().split("\n")
    for i, line in enumerate(lines):
        if "DB_PASSWORD" in line and not line.lstrip().startswith("#"):
            # Охирин сатри дар нохунак будаи ҳамин сатр — ин қимат аст:
            #   DB_PASSWORD = "..."  /  os.environ["DB_PASSWORD"] = "..."
            m = list(re.finditer(r"([\"'])(.*?)\1", line))
            if not m:
                continue
            x = m[-1]
            lines[i] = line[:x.start(2)] + new + line[x.end(2):]
            shutil.copy2(ENV, f"{ENV}.bak-{int(time.time())}")
            open(ENV, "w", encoding="utf-8").write("\n".join(lines))
            return True
    return False


async def check() -> str:
    sys.path.insert(0, os.path.dirname(ENV))
    os.chdir(os.path.dirname(ENV))
    import config  # env.py-ро бор мекунад
    import aiomysql
    try:
        conn = await aiomysql.connect(
            host=config.DB_HOST, port=config.DB_PORT, user=config.DB_USER,
            password=config.DB_PASSWORD, db=config.DB_NAME, connect_timeout=10)
        conn.close()
        return f"✅ Пайваст шуд: {config.DB_USER}@{config.DB_HOST} / {config.DB_NAME}"
    except Exception as e:
        return (f"❌ Пайваст нашуд ({config.DB_USER}@{config.DB_HOST} / "
                f"{config.DB_NAME}): {e}")


if __name__ == "__main__":
    if len(sys.argv) != 2 or not sys.argv[1]:
        print("Истифода: ~/venv/bin/python ~/set_db_password.py 'ПАРОЛИ_НАВ'")
        sys.exit(1)
    if not replace_password(sys.argv[1]):
        print("❌ Дар env.py сатри DB_PASSWORD ёфт нашуд — ба Claude хабар диҳед.")
        sys.exit(1)
    print("💾 Парол дар env.py иваз шуд (нусхаи кӯҳна: env.py.bak-...)")
    print(asyncio.run(check()))
