package tj.dilovar.dcnotifier

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Баъд аз бозоғозии телефон ё навсозии барнома ҳама чизро худкор сар мекунад. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            KeepAliveService.start(context)
            KeepAliveAlarmReceiver.schedule(context)
            Sender.pingIfDue(context, force = true)
        }
    }
}
