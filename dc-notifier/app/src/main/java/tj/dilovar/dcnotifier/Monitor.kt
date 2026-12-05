package tj.dilovar.dcnotifier

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * v6: назорат ва омор.
 *  - Таърихи 50 пардохти охирин (маблағ, вақт, фиристода шуд ё не).
 *  - Омори рӯз: чанд пардохт ДС дид, чандтоаш фиристода шуд, ҷамъи маблағ.
 *  - Огоҳиҳои бо садо:
 *      101 — иҷозати notification канда шуд / шунаванда пайваст нест;
 *      102 — ДС дар вақти кор 3 соат хабар намефиристад;
 *      103 — пардохтҳо 10+ дақиқа дар навбат мондаанд (ба бот намераванд).
 *  - Гузориши ҳаррӯза ба бот (DCSTAT2): рӯзи гузашта — дид / фиристод / маблағ.
 *
 * Ҳамаи функсияҳо кӯтоҳанд ва аз ҳар ришта даъват кардан мумкин аст.
 */
object Monitor {

    private const val CH_ALERT = "dcnotifier_alert"
    private const val HISTORY_MAX = 50

    private const val ID_ACCESS = 101
    private const val ID_DC_SILENT = 102
    private const val ID_STUCK = 103

    private const val DC_SILENT_MS = 3 * 3600 * 1000L
    private const val WORK_FROM_HOUR = 10
    private const val WORK_TO_HOUR = 23          // то 23:00
    private const val DISCONNECT_GRACE_MS = 5 * 60 * 1000L
    private const val STUCK_MS = 10 * 60 * 1000L
    private const val ALERT_REPEAT_ACCESS_MS = 30 * 60 * 1000L
    private const val ALERT_REPEAT_SILENT_MS = 60 * 60 * 1000L
    private const val ALERT_REPEAT_STUCK_MS = 30 * 60 * 1000L

    private val amountRe = Regex("""summa\s*([\d]+(?:[.,]\d+)?)""", RegexOption.IGNORE_CASE)
    private val lock = Any()

    // ---------- шинохтани пардохт ----------

    /** Хабари воридоти пул («Zachislenie … Summa 55.92 TJS»)? */
    fun isIncomingPayment(text: String): Boolean {
        val l = text.lowercase()
        if (l.contains("снятие") || l.contains("spisan") || l.contains("списан")) return false
        return l.contains("summa") && (l.contains("zachisl") || l.contains("зачисл") || l.contains("поступ"))
    }

    fun parseAmount(text: String): Double? =
        amountRe.find(text)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()

    private fun day(ms: Long = System.currentTimeMillis()): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(ms))

    // ---------- омор ва таърих ----------

    /** Хабари НАВИ ДС омад (дар worker-и Sender даъват мешавад).
     *  Барои пардохт — id-и таърих, вагарна null. */
    fun onNewDcNotification(ctx: Context, payment: Boolean, amount: Double?): Long? {
        val p = Cfg.prefs(ctx)
        val now = System.currentTimeMillis()
        p.edit().putLong("last_dc_at", now).apply()
        cancel(ctx, ID_DC_SILENT)
        if (!payment) return null
        synchronized(lock) {
            bumpStat(ctx, day(now), "seen", 1, 0.0)
            val arr = history(ctx)
            arr.put(JSONObject().put("id", now).put("t", now).put("a", amount ?: 0.0).put("s", 0))
            while (arr.length() > HISTORY_MAX) arr.remove(0)
            p.edit().putString("history", arr.toString()).commit()
        }
        return now
    }

    /** status: 1 = фиристода шуд, 2 = Telegram рад кард. */
    fun onPaymentResult(ctx: Context, historyId: Long, status: Int) {
        synchronized(lock) {
            val p = Cfg.prefs(ctx)
            val arr = history(ctx)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                if (o.optLong("id") == historyId && o.optInt("s") == 0) {
                    o.put("s", status)
                    if (status == 1) bumpStat(ctx, day(o.optLong("t")), "sent", 1, o.optDouble("a", 0.0))
                    break
                }
            }
            p.edit().putString("history", arr.toString()).commit()
        }
        KeepAliveService.refresh(ctx)
    }

    fun history(ctx: Context): JSONArray =
        try { JSONArray(Cfg.prefs(ctx).getString("history", "[]")) } catch (e: Exception) { JSONArray() }

    private fun bumpStat(ctx: Context, d: String, field: String, n: Int, sum: Double) {
        val p = Cfg.prefs(ctx)
        val o = stat(ctx, d)
        o.put(field, o.optInt(field) + n)
        if (sum != 0.0) o.put("sum", Math.round((o.optDouble("sum", 0.0) + sum) * 100) / 100.0)
        p.edit().putString("stat_$d", o.toString()).apply()
        // Омори аз 10 рӯз кӯҳнатарро тоза мекунем
        val old = day(System.currentTimeMillis() - 10 * 24 * 3600 * 1000L)
        val e = p.edit()
        for (k in p.all.keys) if (k.startsWith("stat_") && k.substring(5) < old) e.remove(k)
        e.apply()
    }

    fun stat(ctx: Context, d: String = day()): JSONObject =
        try { JSONObject(Cfg.prefs(ctx).getString("stat_$d", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }

    /** «✅ Имрӯз 14 пардохт · 780.50 с.» — барои панели телефон. */
    fun todayLine(ctx: Context): String {
        val s = stat(ctx)
        return "✅ Имрӯз ${s.optInt("sent")} пардохт · ${"%.2f".format(Locale.US, s.optDouble("sum", 0.0))} с."
    }

    fun historyText(ctx: Context): String {
        val arr = history(ctx)
        if (arr.length() == 0) return "—"
        val fmt = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault())
        val sb = StringBuilder()
        for (i in arr.length() - 1 downTo 0) {
            val o = arr.getJSONObject(i)
            val mark = when (o.optInt("s")) { 1 -> "✅"; 2 -> "❌"; else -> "⏳" }
            sb.append("$mark ${fmt.format(Date(o.optLong("t")))}  ${"%.2f".format(Locale.US, o.optDouble("a", 0.0))} с.\n")
        }
        return sb.toString().trimEnd()
    }

    // ---------- санҷиши даврӣ (ҳар 1–3 дақиқа) ----------

    fun check(ctx: Context) {
        try { checkAccess(ctx) } catch (e: Exception) {}
        try { checkDcSilent(ctx) } catch (e: Exception) {}
        try { checkStuck(ctx) } catch (e: Exception) {}
        try { sendDailyStatIfDue(ctx) } catch (e: Exception) {}
        try { KeepAliveService.refresh(ctx) } catch (e: Exception) {}
    }

    private fun checkAccess(ctx: Context) {
        val p = Cfg.prefs(ctx)
        val now = System.currentTimeMillis()
        val hasAccess = NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)
        val ok = hasAccess && DcListenerService.isConnected()
        if (ok) {
            p.edit().putLong("disc_since", 0).apply()
            cancel(ctx, ID_ACCESS)
            return
        }
        var since = p.getLong("disc_since", 0)
        if (since == 0L) { since = now; p.edit().putLong("disc_since", now).apply() }
        if (hasAccess && now - since < DISCONNECT_GRACE_MS) return   // шояд ҳоло пайваст мешавад
        alert(
            ctx, ID_ACCESS, "last_alert_access", ALERT_REPEAT_ACCESS_MS,
            "⚠️ DC Notifier хабарҳоро НАМЕХОНАД",
            if (hasAccess) "Шунаванда пайваст нест. Пахш кунед → DC Notifier-ро хомӯш ва боз фаъол кунед."
            else "Иҷозати notification гирифта шуд. Пахш кунед → DC Notifier-ро фаъол кунед.",
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        )
    }

    private fun checkDcSilent(ctx: Context) {
        val p = Cfg.prefs(ctx)
        val now = System.currentTimeMillis()
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        if (hour < WORK_FROM_HOUR || hour >= WORK_TO_HOUR) return
        val dcPkg = Cfg.packages(ctx).firstOrNull {
            try { ctx.packageManager.getPackageInfo(it, 0); true } catch (e: Exception) { false }
        } ?: return
        // Аз лаҳзаи оғози назорат ҳисоб мекунем — то баъди насб фавран огоҳ накунад
        var started = p.getLong("monitor_started_at", 0)
        if (started == 0L) { started = now; p.edit().putLong("monitor_started_at", now).apply() }
        val last = maxOf(p.getLong("last_dc_at", 0), started)
        if (now - last < DC_SILENT_MS) { cancel(ctx, ID_DC_SILENT); return }
        val open = ctx.packageManager.getLaunchIntentForPackage(dcPkg) ?: Intent(ctx, MainActivity::class.java)
        alert(
            ctx, ID_DC_SILENT, "last_alert_silent", ALERT_REPEAT_SILENT_MS,
            "⚠️ ДС ${(now - last) / 3600000} соат хабар намефиристад",
            "Барномаи ДС-ро кушоед ва ворид шавед. Push-и ДС-ро дар танзимот санҷед.",
            open
        )
    }

    private fun checkStuck(ctx: Context) {
        val age = Sender.oldestNotifAgeMs(ctx)
        if (age < STUCK_MS) { cancel(ctx, ID_STUCK); return }
        val err = Cfg.prefs(ctx).getString("last_error", "") ?: ""
        alert(
            ctx, ID_STUCK, "last_alert_stuck", ALERT_REPEAT_STUCK_MS,
            "⚠️ Пардохтҳо ба бот НАМЕРАВАНД",
            "${Sender.queueSize(ctx)} паём ${age / 60000} дақиқа дар навбат аст." +
                if (err.isNotEmpty()) " Хато: $err" else " Интернетро санҷед.",
            Intent(ctx, MainActivity::class.java)
        )
    }

    /** Баъди 00:05 омори рӯзи гузаштаро як бор ба бот мефиристад. */
    private fun sendDailyStatIfDue(ctx: Context) {
        val p = Cfg.prefs(ctx)
        val cal = Calendar.getInstance()
        if (cal.get(Calendar.HOUR_OF_DAY) == 0 && cal.get(Calendar.MINUTE) < 5) return
        val yesterday = day(System.currentTimeMillis() - 24 * 3600 * 1000L)
        if (p.getString("stat_sent_for", "") == yesterday) return
        if (!Cfg.isConfigured(ctx)) return
        val s = stat(ctx, yesterday)
        val body = "stat d=$yesterday seen=${s.optInt("seen")} sent=${s.optInt("sent")} " +
            "sum=${"%.2f".format(Locale.US, s.optDouble("sum", 0.0))} queue=${Sender.queueSize(ctx)} " +
            "v=${appVersion(ctx)}"
        Sender.enqueueStat(ctx, body)
        p.edit().putString("stat_sent_for", yesterday).apply()
    }

    private fun appVersion(ctx: Context): String =
        try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?" } catch (e: Exception) { "?" }

    // ---------- огоҳиҳо ----------

    private fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CH_ALERT) == null) {
                val ch = NotificationChannel(CH_ALERT, "DC Notifier — огоҳиҳо", NotificationManager.IMPORTANCE_HIGH)
                ch.enableVibration(true)
                nm.createNotificationChannel(ch)
            }
        }
    }

    private fun alert(ctx: Context, id: Int, throttleKey: String, repeatMs: Long,
                      title: String, text: String, intent: Intent) {
        val p = Cfg.prefs(ctx)
        val now = System.currentTimeMillis()
        if (now - p.getLong(throttleKey, 0) < repeatMs) return
        p.edit().putLong(throttleKey, now).apply()
        ensureChannel(ctx)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = PendingIntent.getActivity(ctx, id, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(ctx, CH_ALERT)
                else @Suppress("DEPRECATION") Notification.Builder(ctx)
                    .setPriority(Notification.PRIORITY_HIGH)
                    .setDefaults(Notification.DEFAULT_ALL)
        val n = b.setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        try {
            (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(id, n)
        } catch (e: Exception) {}
    }

    private fun cancel(ctx: Context, id: Int) {
        try { (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(id) } catch (e: Exception) {}
    }
}
