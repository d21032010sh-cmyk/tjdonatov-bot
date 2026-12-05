package tj.dilovar.dcnotifier

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * Ҳар ~3 дақиқа телефонро "бедор" мекунад — ҳатто агар система хизмати
 * доимиро мунҷамид (freeze) карда бошад. Навбатро мефиристад, шунавандаро
 * месанҷад, набз мефиристад ва хизмати доимиро аз нав сар мекунад.
 */
class KeepAliveAlarmReceiver : BroadcastReceiver() {
    companion object {
        private const val INTERVAL_MS = 3 * 60 * 1000L
        private const val REQUEST_CODE = 9911

        fun canExact(ctx: Context): Boolean {
            if (Build.VERSION.SDK_INT < 31) return true
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            return am.canScheduleExactAlarms()
        }

        fun schedule(ctx: Context) {
            try {
                val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                val pi = PendingIntent.getBroadcast(
                    ctx, REQUEST_CODE, Intent(ctx, KeepAliveAlarmReceiver::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val triggerAt = System.currentTimeMillis() + INTERVAL_MS
                // Бе иҷозати «alarm-и дақиқ» Android 12+ хато медиҳад — пас
                // дар он ҳолат alarm-и ғайридақиқ (каме дертар, вале бехато)
                if (canExact(ctx)) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
                } else {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
                }
            } catch (e: Exception) {}
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        try {
            DcListenerService.kick(context)
            Sender.pingIfDue(context)
            KeepAliveService.start(context)
            Monitor.check(context)
        } catch (e: Exception) {}
        schedule(context)
    }
}
