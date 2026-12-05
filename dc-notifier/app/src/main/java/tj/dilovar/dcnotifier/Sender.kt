package tj.dilovar.dcnotifier

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Навбати фиристодан. Ҳама корҳо (илова, фиристодан, дедупликатсия) дар
 * ЯК риштаи алоҳида иҷро мешаванд — на дар риштаи асосӣ, то барнома
 * ҳангоми интернети суст "ях" накунад, ва бе race байни риштаҳо.
 *
 * Паёми пардохт ҲЕҶ ГОҲ аз сабаби набудани интернет партофта намешавад —
 * танҳо агар Telegram худи паёмро нодуруст гӯяд (HTTP 400).
 *
 * Формати паём (сервер ҳамин тавр месанҷад):
 *   <KIND> <unix_ts> <hmac_hex>\n<матн>
 *   hmac = HMAC-SHA256(калид, "<unix_ts>\n" + norm(матн))
 * norm() ҳамаи фосилаҳо ва аломатҳои ноаёнро хориҷ мекунад — то агар
 * Telegram фосилаҳоро каме иваз кунад, имзо вайрон нашавад.
 */
object Sender {

    const val KIND_NOTIF = "DCNOTIF2"
    const val KIND_PING = "DCPING2"
    const val KIND_STAT = "DCSTAT2"

    private const val MAX_BODY_LEN = 3500
    private const val MAX_QUEUE = 500
    private const val PING_EVERY_MS = 15 * 60 * 1000L
    private const val SEEN_TTL_MS = 48 * 3600 * 1000L
    private const val SEEN_MAX = 500

    private val worker = Executors.newSingleThreadExecutor()

    // ---------- API (аз ҳар ришта даъват кардан мумкин) ----------

    /** notifKey — калиди notification дар панел (барои пок кардан баъди фиристодан). */
    fun enqueueNotification(ctx: Context, dedupKey: String, body: String, notifKey: String? = null,
                            payment: Boolean = false, amount: Double? = null) {
        val app = ctx.applicationContext
        worker.execute {
            try {
                if (markSeen(app, dedupKey)) {
                    val hid = Monitor.onNewDcNotification(app, payment, amount)
                    add(app, KIND_NOTIF, body, notifKey, hid)
                    flush(app)
                } else if (notifKey != null && !queueHasNotif(app, notifKey)) {
                    // Аллакай фиристода шуда буд, вале ҳанӯз дар панел аст — пок мекунем
                    DcListenerService.clear(app, notifKey)
                }
            } catch (e: Exception) {
                setError(app, "enqueue: ${e.message}")
            }
        }
    }

    fun pingIfDue(ctx: Context, force: Boolean = false) {
        val app = ctx.applicationContext
        worker.execute {
            try {
                val p = Cfg.prefs(app)
                val now = System.currentTimeMillis()
                if (force || now - p.getLong("last_ping_queued_at", 0) >= PING_EVERY_MS) {
                    if (!queueHasPing(app)) add(app, KIND_PING, "ping")
                    p.edit().putLong("last_ping_queued_at", now).apply()
                }
                flush(app)
            } catch (e: Exception) {
                setError(app, "ping: ${e.message}")
            }
        }
    }

    /** Омори ҳаррӯза ба бот (DCSTAT2). */
    fun enqueueStat(ctx: Context, body: String) {
        val app = ctx.applicationContext
        worker.execute {
            try {
                add(app, KIND_STAT, body)
                flush(app)
            } catch (e: Exception) {
                setError(app, "stat: ${e.message}")
            }
        }
    }

    /** Синни кӯҳнатарин пардохти дар навбат монда (мс); 0 — агар нест. */
    fun oldestNotifAgeMs(ctx: Context): Long {
        val arr = try { JSONArray(Cfg.prefs(ctx).getString("queue", "[]")) } catch (e: Exception) { return 0 }
        val now = System.currentTimeMillis() / 1000
        var oldest = 0L
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (o.optString("k") != KIND_NOTIF) continue
            val age = now - o.optLong("t")
            if (age > oldest) oldest = age
        }
        return oldest * 1000
    }

    fun flushAsync(ctx: Context) {
        val app = ctx.applicationContext
        worker.execute {
            try { flush(app) } catch (e: Exception) { setError(app, "flush: ${e.message}") }
        }
    }

    fun queueSize(ctx: Context): Int =
        try { JSONArray(Cfg.prefs(ctx).getString("queue", "[]")).length() } catch (e: Exception) { 0 }

    // ---------- имзо ----------

    fun norm(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s) {
            if (Character.isWhitespace(c) || Character.isSpaceChar(c) || c == '\u0085') continue
            if (Character.getType(c) == Character.FORMAT.toInt()) continue
            sb.append(c)
        }
        return sb.toString()
    }

    fun sign(secret: String, ts: Long, body: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val raw = mac.doFinal("$ts\n${norm(body)}".toByteArray(Charsets.UTF_8))
        return raw.joinToString("") { "%02x".format(it) }
    }

    // ---------- дохилӣ (танҳо дар worker) ----------

    /** true = ин notification ҳанӯз дар навбат аст (фиристода нашудааст). */
    fun queueHasNotif(ctx: Context, notifKey: String): Boolean {
        val arr = try { JSONArray(Cfg.prefs(ctx).getString("queue", "[]")) } catch (e: Exception) { return false }
        for (i in 0 until arr.length()) if (arr.getJSONObject(i).optString("n") == notifKey) return true
        return false
    }

    private fun add(ctx: Context, kind: String, body: String, notifKey: String? = null, historyId: Long? = null) {
        val p = Cfg.prefs(ctx)
        val clean = body.replace("\r\n", "\n").replace('\r', '\n').trim()
        val safe = if (clean.length > MAX_BODY_LEN) clean.take(MAX_BODY_LEN) else clean
        val arr = try { JSONArray(p.getString("queue", "[]")) } catch (e: Exception) { JSONArray() }
        val item = JSONObject().put("k", kind).put("t", System.currentTimeMillis() / 1000).put("b", safe)
        if (notifKey != null) item.put("n", notifKey)
        if (historyId != null) item.put("h", historyId)
        arr.put(item)
        // Агар навбат аз ҳад калон шавад — аввал пингҳои кӯҳнаро мепартоем, на пардохтро
        while (arr.length() > MAX_QUEUE) {
            var removed = false
            for (i in 0 until arr.length()) {
                if (arr.getJSONObject(i).optString("k") == KIND_PING) { arr.remove(i); removed = true; break }
            }
            if (!removed) arr.remove(0)
        }
        p.edit().putString("queue", arr.toString()).commit()
    }

    private fun queueHasPing(ctx: Context): Boolean {
        val arr = try { JSONArray(Cfg.prefs(ctx).getString("queue", "[]")) } catch (e: Exception) { return false }
        for (i in 0 until arr.length()) if (arr.getJSONObject(i).optString("k") == KIND_PING) return true
        return false
    }

    /** true = нав аст (бояд фиристод), false = аллакай фиристода шуда буд. */
    private fun markSeen(ctx: Context, key: String): Boolean {
        val p = Cfg.prefs(ctx)
        val now = System.currentTimeMillis()
        val obj = try { JSONObject(p.getString("seen", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
        if (obj.has(key) && now - obj.optLong(key) < SEEN_TTL_MS) return false
        val fresh = JSONObject()
        val entries = mutableListOf<Pair<String, Long>>()
        val it = obj.keys()
        while (it.hasNext()) {
            val k = it.next()
            val t = obj.optLong(k)
            if (now - t < SEEN_TTL_MS) entries.add(Pair(k, t))
        }
        entries.sortByDescending { it.second }
        for ((k, t) in entries.take(SEEN_MAX - 1)) fresh.put(k, t)
        fresh.put(key, now)
        p.edit().putString("seen", fresh.toString()).commit()
        return true
    }

    private fun setError(ctx: Context, msg: String) {
        Cfg.prefs(ctx).edit()
            .putString("last_error", msg.take(300))
            .putLong("last_error_at", System.currentTimeMillis())
            .apply()
    }

    private fun flush(ctx: Context) {
        val p = Cfg.prefs(ctx)
        val token = Cfg.token(ctx)
        val chatId = Cfg.chatId(ctx)
        val secret = Cfg.secret(ctx)
        if (token.isEmpty() || chatId.isEmpty() || secret.isEmpty()) return

        var arr = try { JSONArray(p.getString("queue", "[]")) } catch (e: Exception) { JSONArray() }
        while (arr.length() > 0) {
            val item = arr.getJSONObject(0)
            val kind = item.optString("k", KIND_NOTIF)
            val ts = item.optLong("t")
            val body = item.optString("b")
            val text = "$kind $ts ${sign(secret, ts, body)}\n$body"
            val (result, info) = TelegramSender.send(token, chatId, text)
            when (result) {
                TelegramSender.Result.OK -> {
                    arr.remove(0)
                    p.edit()
                        .putString("queue", arr.toString())
                        .putInt("sent_count", p.getInt("sent_count", 0) + if (kind == KIND_NOTIF) 1 else 0)
                        .putLong("last_sent_at", System.currentTimeMillis())
                        .putString("last_error", "")
                        .commit()
                    // Танҳо БАЪДИ фиристодани бомуваффақият хабарро аз панел пок мекунем
                    val notifKey = item.optString("n")
                    if (notifKey.isNotEmpty()) DcListenerService.clear(ctx, notifKey)
                    if (item.has("h")) Monitor.onPaymentResult(ctx, item.optLong("h"), 1)
                }
                TelegramSender.Result.BAD_MESSAGE -> {
                    arr.remove(0)
                    p.edit().putString("queue", arr.toString()).commit()
                    setError(ctx, "Паём рад шуд ва партофта шуд: $info")
                    if (item.has("h")) Monitor.onPaymentResult(ctx, item.optLong("h"), 2)
                }
                TelegramSender.Result.CONFIG_ERROR -> {
                    setError(ctx, "Токен ё Chat ID нодуруст: $info")
                    return
                }
                TelegramSender.Result.RETRY -> {
                    setError(ctx, "Интернет/Telegram: $info")
                    return
                }
            }
            arr = try { JSONArray(p.getString("queue", "[]")) } catch (e: Exception) { JSONArray() }
        }
    }
}
