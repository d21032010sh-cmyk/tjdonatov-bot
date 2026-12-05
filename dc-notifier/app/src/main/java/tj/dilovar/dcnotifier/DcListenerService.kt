package tj.dilovar.dcnotifier

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import org.json.JSONArray

/**
 * Notification-ҳои барномаи DC Next-ро мехонад ва ба канали Telegram
 * мефиристад. Танҳо барномаҳои рӯйхати «пакетҳо» хонда мешаванд —
 * паёмҳои шахсӣ (WhatsApp, Telegram ва ғ.) ҳеҷ гоҳ фиристода намешаванд.
 *
 * Зидди гум шудан:
 *  1. onNotificationPosted — лаҳзаи омадани notification.
 *  2. rescanActive() — ҳар чанд дақиқа ҳамаи notification-ҳои дар панел
 *     бударо аз нав месанҷад (агар хизмат лаҳзае қатъ шуда бошад).
 *  3. Дедупликатсия аз рӯи калиди худи notification — ҳамон пардохт ду
 *     бор фиристода намешавад (сервер инчунин аз рӯи Kod месанҷад).
 *  4. Пок кардани худкор (v5): хабар ТАНҲО баъди фиристодани бомуваффақият
 *     аз панел пок мешавад — то он вақт мемонад ва rescanActive онро мебинад.
 */
class DcListenerService : NotificationListenerService() {

    companion object {
        @Volatile
        private var instance: DcListenerService? = null

        private val moneyWords = listOf("summa", "сумма", "tjs", "зачисл", "zachisl", "поступ")

        /** Аз KeepAlive даъват мешавад: зинда бошад — панелро месканад,
         *  набошад — аз система аз нав пайваст шуданро мехоҳад. */
        fun kick(ctx: Context) {
            val inst = instance
            if (inst != null) {
                try { inst.rescanActive() } catch (e: Exception) {}
            } else if (Build.VERSION.SDK_INT >= 24) {
                try {
                    requestRebind(ComponentName(ctx, DcListenerService::class.java))
                } catch (e: Exception) {}
            }
        }

        fun isConnected() = instance != null

        private val mainHandler = Handler(Looper.getMainLooper())

        /**
         * Хабари фиристодашударо аз панели телефон пок мекунад (агар
         * «Пок кардани худкор» фаъол бошад). Баъд сарлавҳаи гурӯҳро
         * («Зачисление средств … 9») ҳам пок мекунад, агар дар он чизе намонда бошад.
         */
        fun clear(ctx: Context, notifKey: String) {
            if (!Cfg.autoClear(ctx)) return
            val inst = instance ?: return
            try { inst.clearKey(notifKey) } catch (e: Exception) {}
            mainHandler.removeCallbacks(cleanupRunnable)
            mainHandler.postDelayed(cleanupRunnable, 1500)
        }

        private val cleanupRunnable = Runnable {
            try { instance?.cleanupSummaries() } catch (e: Exception) {}
        }

        private fun extractText(sbn: StatusBarNotification): String {
            val extras = sbn.notification.extras
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
            val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
            val big = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString() ?: ""
            val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
                ?.joinToString("\n") { it.toString() } ?: ""
            val body = listOf(big, lines, text).firstOrNull { it.isNotBlank() } ?: ""
            return "$title\n$body".trim()
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        rescanActive()
    }

    override fun onListenerDisconnected() {
        instance = null
        if (Build.VERSION.SDK_INT >= 24) {
            try { requestRebind(ComponentName(this, DcListenerService::class.java)) } catch (e: Exception) {}
        }
        super.onListenerDisconnected()
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        KeepAliveService.start(this)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        process(sbn)
    }

    fun rescanActive() {
        try {
            val active = activeNotifications ?: return
            for (sbn in active) process(sbn)
        } catch (e: Exception) {}
        Sender.flushAsync(this)
        mainHandler.removeCallbacks(cleanupRunnable)
        mainHandler.postDelayed(cleanupRunnable, 3000)
    }

    /**
     * Як хабарро пок мекунад. Сарлавҳаи гурӯҳро, ки ҳанӯз хабарҳои дигар
     * дорад, намерасонем: пок кардани он ҳамаи хабарҳои гурӯҳро якбора
     * пок мекард — ҳатто онҳоеро, ки ҳанӯз фиристода нашудаанд.
     */
    fun clearKey(notifKey: String) {
        val active = activeNotifications ?: return
        val sbn = active.firstOrNull { it.key == notifKey } ?: return
        if ((sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) {
            val hasChildren = active.any {
                it.key != sbn.key && it.groupKey == sbn.groupKey &&
                    (it.notification.flags and Notification.FLAG_GROUP_SUMMARY) == 0
            }
            if (hasChildren) return
        }
        cancelNotification(notifKey)
    }

    /** Сарлавҳаҳои гурӯҳи ДС-ро, ки хабари дигар надоранд ва фиристода шудаанд, пок мекунад. */
    fun cleanupSummaries() {
        if (!Cfg.autoClear(this)) return
        val active = activeNotifications ?: return
        val pkgs = Cfg.packages(this)
        val ours = active.filter { it.packageName in pkgs }
        for (s in ours) {
            if ((s.notification.flags and Notification.FLAG_GROUP_SUMMARY) == 0) continue
            val hasChildren = ours.any {
                it.key != s.key && it.groupKey == s.groupKey &&
                    (it.notification.flags and Notification.FLAG_GROUP_SUMMARY) == 0
            }
            if (!hasChildren && !Sender.queueHasNotif(this, s.key)) {
                try { cancelNotification(s.key) } catch (e: Exception) {}
            }
        }
    }

    private fun process(sbn: StatusBarNotification) {
        try {
            val pkg = sbn.packageName ?: return
            if (pkg == packageName) return
            val full = extractText(sbn)
            if (full.isBlank()) return

            if (pkg !in Cfg.packages(this)) {
                // Танҳо барои ташхис: номи барномае, ки хабари пулӣ дод (бе матн!)
                val lower = full.lowercase()
                if (moneyWords.any { lower.contains(it) }) rememberMoneyPackage(pkg)
                return
            }

            val key = "$pkg|${sbn.key}|${sbn.postTime}|${Sender.norm(full).hashCode()}"
            // Сарлавҳаи гурӯҳ пардохти алоҳида нест — дар омор ҳисоб намешавад
            val isSummary = (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0
            val payment = !isSummary && Monitor.isIncomingPayment(full)
            Sender.enqueueNotification(this, key, "[$pkg]\n$full", sbn.key,
                payment, if (payment) Monitor.parseAmount(full) else null)
        } catch (e: Exception) {}
    }

    private fun rememberMoneyPackage(pkg: String) {
        val p = Cfg.prefs(this)
        val arr = try { JSONArray(p.getString("money_pkgs", "[]")) } catch (e: Exception) { JSONArray() }
        for (i in 0 until arr.length()) if (arr.optString(i) == pkg) return
        arr.put(pkg)
        while (arr.length() > 8) arr.remove(0)
        p.edit().putString("money_pkgs", arr.toString()).apply()
    }
}
