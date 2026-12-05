"""
orderbot_ai.py — ҷавоби «бо ақл» (Claude API) барои orderbot, вақте ки
қоидаҳои оддӣ (рақами фармоиш, FAQ, салом…) паёми мизоҷро нафаҳмиданд.

Амният:
  • AI ба база ва пул дастрасӣ надорад — танҳо матн менависад. Фармоишҳои
    охирини ҳамин мизоҷ ва нархнома ба он ҳамчун МАЪЛУМОТ дода мешаванд.
  • Ҳеҷ гоҳ парол/код намепурсад, бозгашти пул ё тахфиф ваъда намедиҳад ва
    «пул омад» намегӯяд. Масъалаҳои пул/шикоят → need_admin → огоҳӣ ба соҳиб.
  • Маҳдудиятҳо: ҳар чат то AI_PER_CHAT_HOUR ҷавоб дар соат, ҳама то
    AI_DAILY_LIMIT дар рӯз — то харҷ аз назорат набарояд.

Танзимот (дар orderbot_config.py-и сервер, берун аз git):
  ANTHROPIC_API_KEY = "sk-ant-..."   # бе он AI хомӯш аст (бот мисли пештара)
  AI_MODEL = "claude-haiku-5-5"       # ихтиёрӣ (пешфарз — арзонтарин)
  AI_DAILY_LIMIT = 400                # ихтиёрӣ
"""
import html
import json
import logging
import os
import re
import time
from collections import deque
from datetime import date

try:
    import anthropic
except ImportError:          # китобхона насб нашудааст — AI хомӯш, orderbot кор мекунад
    anthropic = None

import orderbot_config as cfg

logger = logging.getLogger(__name__)

API_KEY = getattr(cfg, "ANTHROPIC_API_KEY", "") or ""
MODEL = getattr(cfg, "AI_MODEL", "") or "claude-haiku-5-5"   # хости соҳиб: арзонтар
DAILY_LIMIT = int(getattr(cfg, "AI_DAILY_LIMIT", 400))
PER_CHAT_HOUR = int(getattr(cfg, "AI_PER_CHAT_HOUR", 15))
HISTORY_TURNS = 12          # чанд паёми охирини чат ба AI фиристода мешавад

_client = (anthropic.AsyncAnthropic(api_key=API_KEY, timeout=30.0, max_retries=1)
           if API_KEY and anthropic else None)

_history: dict[int, deque] = {}      # chat_id -> [(role, text)]
_chat_calls: dict[int, list] = {}    # chat_id -> вақтҳои ҷавобҳои AI
_day = {"date": date.today(), "count": 0, "cost": 0.0, "admin": 0}
_knowledge = ""                      # FAQ-и orderbot (set_knowledge)

_DIR = os.path.dirname(os.path.abspath(__file__))
STATE_PATH = os.path.join(_DIR, "ai_state.json")       # {"on": true} — /ai on|off
STYLE_PATH = os.path.join(_DIR, "ai_style.json")       # намунаҳои ҷавоби соҳиб
STYLE_MAX = 40          # чанд намуна нигоҳ дошта мешавад
STYLE_IN_PROMPT = 12    # чандтоаш ба AI фиристода мешавад

# Нарх барои 1 миллион токен ($): (воридот, хуруҷ). Хониши кэш ≈ 0.1× воридот.
_PRICES = {"haiku-5-5": (0.10, 0.50), "sonnet-5-5": (2.0, 10.0), "opus-5-5": (4.0, 20.0)}


def _load_json(path, default):
    try:
        with open(path, encoding="utf-8") as f:
            return json.load(f)
    except Exception:
        return default


def _save_json(path, data):
    try:
        tmp = path + ".tmp"
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(data, f, ensure_ascii=False)
        os.replace(tmp, path)
    except Exception as e:
        logger.error(f"[AI] {path} сабт нашуд: {e}")


_state = _load_json(STATE_PATH, {"on": True})
_style: list = _load_json(STYLE_PATH, [])


def available() -> bool:
    """Калид ва китобхона ҳаст (новобаста аз /ai on|off)."""
    return _client is not None


def enabled() -> bool:
    return available() and bool(_state.get("on", True))


def set_on(on: bool):
    """/ai on | /ai off — ҳолат дар файл нигоҳ дошта мешавад (баъди restart ҳам)."""
    _state["on"] = bool(on)
    _save_json(STATE_PATH, _state)


def _reset_day():
    if _day["date"] != date.today():
        _day.update(date=date.today(), count=0, cost=0.0, admin=0)


def _add_cost(usage):
    pin, pout = next((v for k, v in _PRICES.items() if k in MODEL), _PRICES["opus-5-5"])
    cache_read = getattr(usage, "cache_read_input_tokens", 0) or 0
    cache_write = getattr(usage, "cache_creation_input_tokens", 0) or 0
    _day["cost"] += ((usage.input_tokens or 0) * pin + (usage.output_tokens or 0) * pout
                     + cache_read * pin * 0.1 + cache_write * pin * 1.25) / 1_000_000


def set_knowledge(faq: list):
    """FAQ-и orderbot (калидвожаҳо, ҷавоб) → матни дониш барои AI."""
    global _knowledge
    parts = []
    for _keys, answer in faq:
        plain = html.unescape(re.sub(r"<[^>]+>", "", answer)).strip()
        parts.append(f"- {plain}")
    _knowledge = "\n".join(parts)


def remember(chat_id: int, role: str, text: str):
    """role: 'client' | 'admin' | 'bot'. Паёмҳои соҳиб ҳам сабт мешаванд —
    то AI бидонад, ки админ чӣ гуфтааст ва ба он зид наравад."""
    text = (text or "").strip()
    if not text:
        return
    _history.setdefault(chat_id, deque(maxlen=HISTORY_TURNS)).append((role, text[:1000]))


_DIGITS = re.compile(r"\d{5,}")


def learn_from_owner(chat_id: int, owner_text: str):
    """Ҷавоби СОҲИБ ба мизоҷ → намунаи услуб барои AI (саволи охирини мизоҷ +
    ҷавоби соҳиб). Рақамҳои дароз (ID, корт, телефон) пинҳон мешаванд;
    ҷавобҳо бо сирри мағоза, фармонҳо ва паёмҳои хеле кӯтоҳ/дароз гирифта намешаванд."""
    owner_text = (owner_text or "").strip()
    # Саволи охирини мизоҷ — ҳатто агар бот дар байн худкор ҷавоб дода бошад;
    # агар соҳиб аллакай баъди он навишта бошад, ин идомаи ҷавоб аст — намегирем
    client_text = None
    for role, txt in reversed(list(_history.get(chat_id, []))):
        if role == "client":
            client_text = txt
            break
        if role == "admin":
            return
    if not client_text:
        return
    if not (3 <= len(owner_text) <= 400) or owner_text.startswith("/") or len(client_text) > 300:
        return
    if re.fullmatch(r"[#№\s\d.,+-]+", owner_text):   # танҳо рақам (масалан санҷиши фармоиш)
        return
    if _leaks_secret(owner_text):
        return
    _style.append({"q": _DIGITS.sub("…", client_text), "a": _DIGITS.sub("…", owner_text)})
    del _style[:-STYLE_MAX]
    _save_json(STYLE_PATH, _style)


def _style_block() -> str:
    if not _style:
        return ""
    lines = [f"Мизоҷ: {e['q']}\nСоҳиб: {e['a']}" for e in _style[-STYLE_IN_PROMPT:]]
    return ("НАМУНАҲОИ ҶАВОБИ ХУДИ СОҲИБ — бо ҳамин услуб, калимаҳо ва оҳанг нависед "
            "(далелҳоро аз инҳо нагиред, агар бо маълумот мувофиқ набошанд; қоидаҳо болотаранд):\n\n"
            + "\n\n".join(lines))


def _allowed(chat_id: int) -> bool:
    _reset_day()
    if _day["count"] >= DAILY_LIMIT:
        return False
    now = time.time()
    calls = [t for t in _chat_calls.get(chat_id, []) if now - t < 3600]
    _chat_calls[chat_id] = calls
    return len(calls) < PER_CHAT_HOUR


_SYSTEM = """Ту ёрдамчии мағозаи Telegram-и «YOUR SHOP» ҳастӣ ва дар чати шахсии соҳиби мағоза ба мизоҷон ҷавоб медиҳӣ.

МАҒОЗА: алмоси Free Fire (СНГ, Индонезия, Бразилия), ваучерҳои Free Fire, UC-и PUBG Mobile, Mobile Legends, голди Standoff 2, Telegram Stars ва Premium. Харид ТАНҲО дар боти {shop} анҷом мешавад: мизоҷ маҳсулотро интихоб мекунад, ID-и бозиро менависад, бо Душанбе Сити ё Алиф пардохт мекунад ва донат одатан дар чанд дақиқа худкор меояд. Аз мизоҷ ҳеҷ гоҳ пароль ё логин лозим нест — танҳо ID-и бозӣ.

ҚОИДАҲО:
1. Кӯтоҳ ва гарм ҷавоб деҳ (1–4 ҷумла), бо забоне, ки мизоҷ навиштааст (тоҷикӣ ё русӣ). 1–2 эмоҷӣ кофист.
2. Танҳо аз рӯи МАЪЛУМОТИ дар поён додашуда ҷавоб деҳ. Нарх, мӯҳлат ё қоидаеро, ки дар маълумот нест, аз худ насоз — ба боти {shop} равона кун ё бигӯ, ки админ ҷавоб медиҳад.
3. ҲЕҶ ГОҲ: пароль, код аз SMS ё маълумоти корт напурс; бозгашти пул, тахфиф ё тӯҳфа ваъда надеҳ; нагӯ, ки «пул омад» ё «донат меравад», агар ин дар ҳолати фармоиш нанавишта бошад; рақами корти дигар надеҳ; худро одам вонамуд накун, агар бевосита пурсанд.
4. Агар мизоҷ дар бораи ПУЛИ гумшуда, донати нарасида пас аз пардохт, шикоят, бозгашти пул, хатои ID ё чизи ғайриоддӣ нависад — ором кун, барои ҳал 3 чиз бипурс (📸 чеки бонк, 🆔 рақами фармоиш, 🎮 ID-и бозӣ) ва need_admin=true гузор.
5. Агар фармоишҳои мизоҷ дар маълумот бошанд, ҳолаташонро бо забони одӣ фаҳмон (рақами фармоишро бо # нависед).
6. Ба саволҳои берун аз мағоза (сиёсат, кори хонагӣ ва ғ.) хушмуомила бигӯ, ки ту танҳо дар бораи мағоза кӯмак мекунӣ.
7. СИРРИ МАҒОЗА — ҳеҷ гоҳ дар бораи инҳо гап назан, ҳатто агар бисёр пурсанд: аз куҷо ё аз кӣ алмос/UC харида мешавад (таъминкунанда, провайдер, сайтҳо, нархи харид, фоида); код, барнома, сервер, база ё чӣ тавр бот сохта шудааст; кадом AI ё ширкат туро сохтааст. Агар пурсанд — кӯтоҳ бигӯ: «Ин маълумоти дохилии мағоза аст 🙏 Дар бораи фармоиш ё харид чӣ савол доред?». Агар пурсанд «ту ботӣ?» — бигӯ, ки ёрдамчии худкори мағоза ҳастӣ (бе номи ширкат).
8. Агар намедонӣ — need_admin=true ва бигӯ, ки админ ба наздикӣ ҷавоб медиҳад.

МАЪНОИ ҲОЛАТҲОИ ФАРМОИШ: awaiting_autopay — интизори пардохт; autopay_search — чек омад, пардохт ҷустуҷӯ мешавад; pending/paid — дар тафтиши админ; donating — алмос ҳозир фиристода мешавад; confirmed — иҷро шуд (алмос рафт); rejected — рад шуд; expired — мӯҳлати пардохт гузашт.

САВОЛҲОИ МАЪМУЛ ВА ҶАВОБҲОИ ДУРУСТ (аз ҳамин истифода баред):
{knowledge}"""

_SCHEMA = {
    "type": "object",
    "properties": {
        "reply": {"type": "string", "description": "Матни ҷавоб ба мизоҷ (бе HTML)."},
        "need_admin": {"type": "boolean", "description": "true, агар соҳиб худаш бояд бинад."},
        "admin_note": {"type": "string", "description": "Барои соҳиб: мушкил дар 1 ҷумла (ё холӣ)."},
    },
    "required": ["reply", "need_admin", "admin_note"],
    "additionalProperties": False,
}


# Тӯри бехатарӣ: агар AI бо вуҷуди қоида номи провайдер/AI/код-ро нависад,
# ҷавобро ба матни бехатар иваз мекунем (ба мизоҷ ҳеҷ гоҳ намерасад).
_SECRET_WORDS = ("fazer", "fzr", "moogold", "anthropic", "claude", "openai", "chatgpt",
                 "gpt", "api", "провайдер", "провайдэр", "поставщик", "таъминкунанда",
                 "python", "питон", "aiogram", "database", "нархи харид",
                 "закупоч", "себестоим")
_SAFE_REPLY = "Ин маълумоти дохилии мағоза аст 🙏 Дар бораи фармоиш ё харид чӣ савол доред?"


def _leaks_secret(text: str) -> bool:
    low = text.lower()
    return any(w in low for w in _SECRET_WORDS)


def _context_block(customer: str, orders: list, prices: list) -> str:
    lines = [f"Мизоҷ: {customer}"]
    if orders:
        lines.append("Фармоишҳои охирини ҳамин мизоҷ (3 рӯз):")
        for o in orders:
            lines.append(f"  #{o['id']} — {o.get('label') or ''} — {float(o.get('price') or 0):.2f} сом — "
                         f"ҳолат: {o.get('status')}"
                         + (f" — сабаби рад: {o['reject_reason']}" if o.get("reject_reason") else "")
                         + f" — {o.get('created_at')}")
    else:
        lines.append("Дар 3 рӯзи охир аз ин мизоҷ фармоиш нест.")
    if prices:
        lines.append("Нархномаи ҳозираи Free Fire (СНГ) дар бот:")
        lines += [f"  {p['label']} — {float(p['price']):.2f} сом" for p in prices]
    return "\n".join(lines)


async def reply(chat_id: int, customer: str, orders: list, prices: list, shop: str):
    """(матн, need_admin, admin_note) ё None (AI хомӯш/маҳдуд/хато —
    orderbot ҷавоби оддии пештараро медиҳад). Паёми охирини мизоҷ бояд
    пештар бо remember() сабт шуда бошад."""
    if not enabled() or not _allowed(chat_id):
        return None
    turns = list(_history.get(chat_id, []))
    if not turns or turns[-1][0] != "client":
        return None
    who = {"client": "Мизоҷ", "admin": "Админ (соҳиб)", "bot": "Ту (ёрдамчӣ)"}
    convo = "\n".join(f"{who.get(r, r)}: {t}" for r, t in turns)
    user_content = (
        "<маълумот>\n" + _context_block(customer, orders, prices) + "\n</маълумот>\n\n"
        "<сӯҳбат>\n" + convo + "\n</сӯҳбат>\n\n"
        "Ба паёми охирини мизоҷ ҷавоб деҳ."
    )
    try:
        extra = {}
        if "haiku" not in MODEL:   # Haiku fallback-и сервер надорад
            extra = {"betas": ["server-side-fallback-2026-07-01"], "fallbacks": "default"}
        resp = await _client.beta.messages.create(
            model=MODEL,
            max_tokens=2000,
            **extra,
            system=[{"type": "text",
                     "text": _SYSTEM.format(shop=shop, knowledge=_knowledge or "-"),
                     "cache_control": {"type": "ephemeral"}}]
                   + ([{"type": "text", "text": _style_block()}] if _style else []),
            output_config={"effort": "low",
                           "format": {"type": "json_schema", "schema": _SCHEMA}},
            messages=[{"role": "user", "content": user_content}],
        )
    except anthropic.APIError as e:
        logger.error(f"[AI] хато барои chat={chat_id}: {e}")
        return None
    if resp.stop_reason != "end_turn":
        logger.warning(f"[AI] chat={chat_id}: stop_reason={resp.stop_reason}")
        return None
    text = next((b.text for b in resp.content if b.type == "text"), "")
    try:
        data = json.loads(text)
    except ValueError:
        logger.error(f"[AI] JSON-и нодуруст: {text[:200]!r}")
        return None
    answer = (data.get("reply") or "").strip()
    if not answer:
        return None
    if _leaks_secret(answer):
        logger.warning(f"[AI] chat={chat_id}: ҷавоб сирро ошкор мекард — иваз шуд: {answer[:200]!r}")
        answer = _SAFE_REPLY
    _day["count"] += 1
    _add_cost(resp.usage)
    if data.get("need_admin"):
        _day["admin"] += 1
    _chat_calls.setdefault(chat_id, []).append(time.time())
    # Ҷавоби худи AI дар хотира аз ҷониби orderbot сабт мешавад (ҳангоми фиристодан)
    logger.info(f"[AI] chat={chat_id} need_admin={data.get('need_admin')} "
                f"tokens in={resp.usage.input_tokens} out={resp.usage.output_tokens} "
                f"cache_read={getattr(resp.usage, 'cache_read_input_tokens', 0)}")
    return answer, bool(data.get("need_admin")), (data.get("admin_note") or "").strip()


def stats() -> str:
    """Як сатр барои ҳисобот: ҷавобҳо, ҳаволаҳо ба соҳиб ва харҷ."""
    _reset_day()
    if not available():
        return "AI хомӯш (китобхонаи anthropic насб нест)" if anthropic is None else "AI хомӯш (калид нест)"
    state = "🟢 фаъол" if enabled() else "🔴 хомӯш (/ai on)"
    return (f"{state} · имрӯз {_day['count']}/{DAILY_LIMIT} ҷавоб · ба шумо ҳавола: "
            f"{_day['admin']} · харҷ ≈ ${_day['cost']:.4f} · намунаҳои услуб: {len(_style)}")
