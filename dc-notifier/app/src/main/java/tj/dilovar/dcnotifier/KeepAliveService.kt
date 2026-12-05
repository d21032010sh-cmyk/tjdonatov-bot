package tj.dilovar.dcnotifier

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper

/**
 * Хизмати доимии foreground — то Android барномаро "хоб" накунад.
 * Ҳар 60 сония: навбатро мефиристад, шунавандаро месанҷад ва агар вақташ
 * расида бошад, «набз» (ping) ба сервер мефиристад.
 */
class KeepAliveService : Service() {

    companion object {
        private const val NOTIF_ID = 1
        private const val CH_ID = "dcnotifier_alive"

        /** Сатри доимӣ дар панел: «✅ Имрӯз 14 пардохт · 780 с.» */
        fun buildNotif(ctx: Context): Notification {
            val open = PendingIntent.getActivity(
                ctx, 0, Intent(ctx, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val builder = if (Build.VERSION.SDK_INT >= 26) {
                Notification.Builder(ctx, CH_ID)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(ctx)
            }
            return builder
                .setContentTitle(Monitor.todayLine(ctx))
                .setContentText("DC Notifier фаъол — пардохтҳо назорат мешаванд")
                .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build()
        }

        fun refresh(ctx: Context) {
            try {
                (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                    .notify(NOTIF_ID, buildNotif(ctx.applicationContext))
            } catch (e: Exception) {}
        }

        fun start(ctx: Context) {
            try {
                val svc = Intent(ctx, KeepAliveService::class.java)
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(svc) else ctx.startService(svc)
            } catch (e: Exception) {
                // Android баъзан аз пасзамина иҷозат намедиҳад — alarm баъдтар кӯшиш мекунад
            }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            try {
                DcListenerService.kick(applicationContext)
                Sender.pingIfDue(applicationContext)
                Monitor.check(applicationContext)
            } catch (e: Exception) {}
            handler.postDelayed(this, 60_000)
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(CH_ID, "DC Notifier", NotificationManager.IMPORTANCE_MIN)
            ch.setShowBadge(false)
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(ch)
        }
        val notif = buildNotif(this)
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(1, notif)
        }
        handler.post(tick)
        KeepAliveAlarmReceiver.schedule(applicationContext)
        Sender.pingIfDue(applicationContext, force = true)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
