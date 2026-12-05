"""
cleanup_links.py — ЯКБОРА: силкаҳои кӯҳнаи пардохтро аз база пок мекунад.
  • ҷадвали pay_links (силкаҳои кӯтоҳ → pay.dc.tj)
  • танзимоти dc_mask_base, dc_pay_base, alif_pay_url

Иҷро (дар папкаи бот):  python3 cleanup_links.py
Баъд ин файлро нест кардан мумкин аст.
"""
import asyncio

import config  # noqa: F401 — env-ро бор мекунад
import database as db


async def main():
    await db.create_pool()
    async with db.pool.acquire() as conn:
        async with conn.cursor() as cur:
            try:
                await cur.execute("DELETE FROM pay_links")
                print(f"✅ pay_links: {cur.rowcount} силка нест шуд")
            except Exception as e:
                print(f"ℹ️ pay_links: {e}")
            await cur.execute(
                "DELETE FROM settings WHERE key_name IN "
                "('dc_mask_base', 'dc_pay_base', 'alif_pay_url')")
            print(f"✅ settings: {cur.rowcount} танзим нест шуд")
    db.pool.close()
    await db.pool.wait_closed()


if __name__ == "__main__":
    asyncio.run(main())
