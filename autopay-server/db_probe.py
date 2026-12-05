"""
db_probe.py — меёбад, ки базаи бот дар кадом сервер/порт кор мекунад.

Хостинг метавонад якчанд сервери MySQL/MariaDB дошта бошад (масалан
«mariadb-10.11» дар порти дигар). Ин скрипт ҳамаи портҳои маҳаллиро
месанҷад ва бо логини env.py ворид шуданро кӯшиш мекунад.

    ~/venv/bin/python ~/db_probe.py          — танҳо санҷиш
    ~/venv/bin/python ~/db_probe.py --apply  — порти ёфтшударо дар env.py сабт мекунад
"""
import asyncio
import os
import shutil
import socket
import sys
import time

DIR = os.path.dirname(os.path.abspath(__file__))
ENV = os.path.join(DIR, "env.py")
sys.path.insert(0, DIR)
os.chdir(DIR)
import config  # noqa: E402
import aiomysql  # noqa: E402

PORTS = list(range(3300, 3400)) + [33060, 3406, 3407, 3408]


def banner(host: str, port: int) -> str | None:
    """Версияи сервер аз пакети аввали MySQL (бе ворид шудан)."""
    try:
        with socket.create_connection((host, port), timeout=1.5) as s:
            data = s.recv(128)
        if len(data) > 5 and data[4] == 10:  # протоколи 10
            return data[5:].split(b"\x00", 1)[0].decode(errors="replace")
        return "?"
    except OSError:
        return None


async def try_login(**kw) -> str:
    try:
        conn = await aiomysql.connect(
            user=config.DB_USER, password=config.DB_PASSWORD,
            db=config.DB_NAME, connect_timeout=5, **kw)
        conn.close()
        return "OK"
    except Exception as e:
        return str(e)[:90]


async def main():
    print(f"👤 {config.DB_USER} / база {config.DB_NAME} / ҳозир: "
          f"{config.DB_HOST}:{config.DB_PORT}\n")
    found = None
    for host in ("127.0.0.1",):
        for port in PORTS:
            ver = banner(host, port)
            if ver is None:
                continue
            res = await try_login(host=host, port=port)
            mark = "✅" if res == "OK" else "❌"
            print(f"{mark} {host}:{port}  [{ver}]  {res if res != 'OK' else 'ВОРИД ШУД'}")
            if res == "OK" and not found:
                found = port
    import glob
    for sock in sorted(set(glob.glob("/var/run/mysqld/*.sock") + glob.glob("/run/mysql*/*.sock")
                           + glob.glob("/var/lib/mysql*/*.sock") + glob.glob("/tmp/mysql*.sock"))):
        res = await try_login(unix_socket=sock)
        print(f"{'✅' if res == 'OK' else '❌'} socket {sock}  {res if res != 'OK' else 'ВОРИД ШУД'}")

    print()
    if not found:
        print("❌ Бо ин логин/парол ба ягон сервер ворид шуда нашуд.")
        print("   Скриншоти ҳамин экран ва «☰ → Серверы баз данных»-ро ба Claude фиристед.")
        return
    if str(found) == str(config.DB_PORT) and config.DB_HOST in ("localhost", "127.0.0.1"):
        print(f"✅ Порти {found} аллакай дар env.py аст — ҳамааш дуруст.")
        return
    if "--apply" not in sys.argv:
        print(f"👉 База дар порти {found} аст. Барои сабт:")
        print("   ~/venv/bin/python ~/db_probe.py --apply")
        return
    shutil.copy2(ENV, f"{ENV}.bak-{int(time.time())}")
    with open(ENV, "a", encoding="utf-8") as f:
        f.write(f'\n# db_probe.py: сервери база баъди кӯчидани хостинг\n'
                f'import os as _os\n_os.environ["DB_HOST"] = "127.0.0.1"\n'
                f'_os.environ["DB_PORT"] = "{found}"\n')
    print(f"💾 env.py: DB_HOST=127.0.0.1, DB_PORT={found} сабт шуд. Акнун: bash ~/deploy.sh")


asyncio.run(main())
