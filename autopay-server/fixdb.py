"""
fixdb.py — пайвастшавӣ ба базаро худкор дуруст мекунад.
Номҳои база ва корбарро бо префикси хостинг (масалан dcn682_) ва бе он
месанҷад; варианти коркардаро дар env.py менависад.

    venv/bin/python fixdb.py
    venv/bin/python fixdb.py 'ПАРОЛ'      — бо пароли дигар
"""
import asyncio
import getpass
import os
import re
import shutil
import sys
import time

DIR = os.path.dirname(os.path.abspath(__file__))
ENV = os.path.join(DIR, "env.py")
sys.path.insert(0, DIR)
os.chdir(DIR)


def read_env() -> dict:
    vals = {}
    for m in re.finditer(r'os\.environ\["(\w+)"\]\s*=\s*"(.*)"', open(ENV, encoding="utf-8").read()):
        vals[m.group(1)] = m.group(2)
    return vals


def write_env(updates: dict):
    text = open(ENV, encoding="utf-8").read()
    for k, v in updates.items():
        v = v.replace("\\", "\\\\").replace('"', '\\"')
        text = re.sub(rf'(os\.environ\["{k}"\]\s*=\s*)".*"', lambda m: f'{m.group(1)}"{v}"', text)
    shutil.copy2(ENV, f"{ENV}.bak-{int(time.time())}")
    open(ENV, "w", encoding="utf-8").write(text)


def variants(name: str, prefix: str) -> list:
    base = name[len(prefix) + 1:] if prefix and name.startswith(prefix + "_") else name
    out = []
    for v in (name, base, f"{prefix}_{base}" if prefix else None):
        if v and v not in out:
            out.append(v)
    return out


async def try_connect(host, port, user, pw, db):
    import aiomysql
    try:
        conn = await aiomysql.connect(host=host, port=port, user=user, password=pw,
                                      db=db, connect_timeout=8)
        conn.close()
        return None
    except Exception as e:
        return str(e)


async def main():
    env = read_env()
    pw = sys.argv[1] if len(sys.argv) > 1 else env.get("DB_PASSWORD", "")
    prefix = getpass.getuser()
    host = env.get("DB_HOST", "localhost")
    port = int(env.get("DB_PORT", "3306") or 3306)
    users = variants(env.get("DB_USER", ""), prefix)
    dbs = variants(env.get("DB_NAME", ""), prefix)
    hosts = [h for h in (host, "127.0.0.1", "localhost") if h]
    hosts = list(dict.fromkeys(hosts))
    print(f"🔎 Санҷиш: корбар {users}, база {dbs}")
    errors = set()
    for h in hosts:
        for u in users:
            for d in dbs:
                err = await try_connect(h, port, u, pw, d)
                if err is None:
                    write_env({"DB_HOST": h, "DB_USER": u, "DB_NAME": d, "DB_PASSWORD": pw})
                    print(f"✅ Пайваст шуд: корбар={u}, база={d}, хост={h}")
                    print("💾 env.py навсозӣ шуд. Акнун: bash keepalive.sh restart bot")
                    return
                errors.add(err)
    print("❌ Ҳеҷ вариант пайваст нашуд. Хатоҳо:")
    for e in sorted(errors):
        print("  •", e)
    print("1045 = номи корбар ё парол нодуруст; 1044/1049 = корбар ба база пайваст нест ё база нест.")


asyncio.run(main())
