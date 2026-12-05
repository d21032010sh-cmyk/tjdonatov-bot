package tj.dilovar.dcnotifier

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private lateinit var tvStatus: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val refresher = object : Runnable {
        override fun run() {
            updateStatus()
            handler.postDelayed(this, 3000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val etToken = findViewById<EditText>(R.id.etToken)
        val etChatId = findViewById<EditText>(R.id.etChatId)
        val etSecret = findViewById<EditText>(R.id.etSecret)
        val etPackages = findViewById<EditText>(R.id.etPackages)
        tvStatus = findViewById(R.id.tvStatus)
        // Версия аз худи барнома — то сарлавҳа ҳеҷ гоҳ кӯҳна намонад
        val ver = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { null }
        findViewById<TextView>(R.id.tvTitle).text = "DC Notifier v${ver ?: "?"}"

        val prefs = Cfg.prefs(this)
        etToken.setText(Cfg.token(this))
        etChatId.setText(Cfg.chatId(this))
        etSecret.setText(Cfg.secret(this))
        etPackages.setText(prefs.getString("packages", Cfg.DEFAULT_PACKAGES))

        val swAutoClear = findViewById<SwitchCompat>(R.id.swAutoClear)
        swAutoClear.isChecked = Cfg.autoClear(this)
        swAutoClear.setOnCheckedChangeListener { _, on ->
            prefs.edit().putBoolean("auto_clear", on).apply()
            // Фаъол шуд — хабарҳои аллакай фиристодашударо ҳозир пок мекунем
            if (on) DcListenerService.kick(this)
        }

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }

        KeepAliveService.start(this)
        KeepAliveAlarmReceiver.schedule(applicationContext)

        findViewById<Button>(R.id.btnSave).setOnClickListener {
            val token = etToken.text.toString().trim()
            val chatId = etChatId.text.toString().trim()
            val secret = etSecret.text.toString().trim().lowercase()
            val pkgs = etPackages.text.toString().trim().ifEmpty { Cfg.DEFAULT_PACKAGES }
            val err = when {
                !Regex("^\\d{6,}:[A-Za-z0-9_-]{30,}$").matches(token) -> "Токен нодуруст аст"
                !Regex("^-?\\d{5,}$").matches(chatId) -> "Chat ID нодуруст аст (масалан -1001234567890)"
                !Regex("^[0-9a-f]{16,64}$").matches(secret) -> "Калиди махфӣ нодуруст аст (аз панели админ нусха кунед)"
                else -> null
            }
            if (err != null) {
                Toast.makeText(this, "❌ $err", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            etSecret.setText(secret)
            prefs.edit()
                .putString("token", token)
                .putString("chat_id", chatId)
                .putString("secret", secret)
                .putString("packages", pkgs)
                .putString("last_error", "")
                .apply()
            Toast.makeText(this, "Сабт шуд ✅", Toast.LENGTH_SHORT).show()
            KeepAliveService.start(this)
            Sender.pingIfDue(this, force = true)
            updateStatus()
        }

        findViewById<Button>(R.id.btnTest).setOnClickListener {
            if (!Cfg.isConfigured(this)) {
                Toast.makeText(this, "Аввал ҳамаи майдонҳоро пур карда, «Сабт»-ро пахш кунед!", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            val token = Cfg.token(this)
            val chatId = Cfg.chatId(this)
            val secret = Cfg.secret(this)
            thread {
                val ts = System.currentTimeMillis() / 1000
                val body = "ping"
                val text = "${Sender.KIND_PING} $ts ${Sender.sign(secret, ts, body)}\n$body"
                val (result, info) = TelegramSender.send(token, chatId, text)
                runOnUiThread {
                    val msg = when (result) {
                        TelegramSender.Result.OK ->
                            "✅ Фиристода шуд! Дар панели админ «🤖 Автопардохт»-ро кушоед — " +
                                    "«Охирин хабари телефон» бояд «ҳозир» бошад."
                        TelegramSender.Result.CONFIG_ERROR -> "❌ Токен ё Chat ID нодуруст: $info"
                        else -> "❌ Нашуд (интернет?): $info"
                    }
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    updateStatus()
                }
            }
        }

        findViewById<Button>(R.id.btnNotifAccess).setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }

        findViewById<Button>(R.id.btnBattery).setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                })
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }

        findViewById<Button>(R.id.btnExactAlarm).setOnClickListener {
            if (Build.VERSION.SDK_INT >= 31) {
                try {
                    startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                        data = Uri.parse("package:$packageName")
                    })
                } catch (e: Exception) {
                    Toast.makeText(this, "Ин телефон чунин танзим надорад — лозим нест", Toast.LENGTH_LONG).show()
                }
            } else {
                Toast.makeText(this, "Дар ин версияи Android лозим нест ✅", Toast.LENGTH_SHORT).show()
            }
        }

        findViewById<Button>(R.id.btnAppSettings).setOnClickListener {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:$packageName")
            })
        }
    }

    override fun onResume() {
        super.onResume()
        KeepAliveAlarmReceiver.schedule(applicationContext)
        handler.post(refresher)
    }

    override fun onPause() {
        handler.removeCallbacks(refresher)
        super.onPause()
    }

    private fun fmt(ms: Long): String =
        if (ms > 0) SimpleDateFormat("dd.MM HH:mm:ss", Locale.getDefault()).format(Date(ms)) else "—"

    private fun updateStatus() {
        val p = Cfg.prefs(this)
        val hasAccess = NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val batteryOk = pm.isIgnoringBatteryOptimizations(packageName)
        val exactOk = KeepAliveAlarmReceiver.canExact(this)
        val installed = Cfg.packages(this).filter {
            try { packageManager.getPackageInfo(it, 0); true } catch (e: Exception) { false }
        }
        val queue = Sender.queueSize(this)
        val lastError = p.getString("last_error", "") ?: ""
        val moneyPkgs = try {
            val arr = JSONArray(p.getString("money_pkgs", "[]"))
            (0 until arr.length()).map { arr.optString(it) }
        } catch (e: Exception) { emptyList() }

        val allOk = Cfg.isConfigured(this) && hasAccess && installed.isNotEmpty() && lastError.isEmpty()
        tvStatus.text = buildString {
            append(if (allOk) "🟢 ҲАМА ЧИЗ ДУРУСТ АСТ\n\n" else "🔴 ЧИЗЕ ЛОЗИМ АСТ (поёнро бинед)\n\n")
            append(if (Cfg.isConfigured(this@MainActivity)) "✅ Танзимот пур аст\n" else "❌ Токен / Chat ID / Калид — пур кунед\n")
            append(if (hasAccess) "✅ Иҷозати notification\n" else "❌ Иҷозати notification ЛОЗИМ\n")
            append(if (DcListenerService.isConnected()) "✅ Шунаванда пайваст аст\n" else "⏳ Шунаванда ҳанӯз пайваст нашуд\n")
            append(if (installed.isNotEmpty()) "✅ Барномаи DC ёфт шуд: ${installed.joinToString()}\n"
                   else "❌ Барномаи DC дар телефон ёфт нашуд (пакетҳоро санҷед)\n")
            append(if (batteryOk) "✅ Сарфаи батарея хомӯш\n" else "⚠️ Сарфаи батарея фаъол — хомӯш кунед\n")
            append(if (exactOk) "✅ Alarm-и дақиқ\n" else "⚠️ Alarm-и дақиқ иҷозат надорад (тавсия мешавад)\n")
            val today = Monitor.stat(this@MainActivity)
            append("\n${Monitor.todayLine(this@MainActivity)} (ДС дид: ${today.optInt("seen")})\n")
            append("📤 Пардохтҳо фиристода шуд (ҳама вақт): ${p.getInt("sent_count", 0)}\n")
            append("🕒 Охирин алоқа бо Telegram: ${fmt(p.getLong("last_sent_at", 0))}\n")
            append("📦 Дар навбат: $queue\n")
            append(if (Cfg.autoClear(this@MainActivity)) "🧹 Пок кардани худкор: ФАЪОЛ\n" else "🧹 Пок кардани худкор: хомӯш\n")
            if (lastError.isNotEmpty()) {
                append("\n⚠️ Хатои охирин (${fmt(p.getLong("last_error_at", 0))}):\n$lastError\n")
            }
            if (moneyPkgs.isNotEmpty()) {
                append("\nℹ️ Барномаҳои дигар бо хабари пулӣ (фиристода намешаванд): ${moneyPkgs.joinToString()}\n")
            }
            append("\n📜 Пардохтҳои охирин (✅ фиристода шуд · ⏳ дар навбат · ❌ рад шуд):\n")
            append(Monitor.historyText(this@MainActivity))
        }
    }
}
