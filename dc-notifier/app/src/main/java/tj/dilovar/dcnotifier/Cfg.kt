package tj.dilovar.dcnotifier

import android.content.Context
import android.content.SharedPreferences

/** Ҳамаи танзимоти барнома дар як ҷо. */
object Cfg {
    /** Пакетҳои барномаи DC Next (версияҳои гуногун). */
    const val DEFAULT_PACKAGES = "tj.dc.next,tj.dc.next1"

    fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences("cfg", Context.MODE_PRIVATE)

    fun token(ctx: Context) = prefs(ctx).getString("token", "")?.trim() ?: ""
    fun chatId(ctx: Context) = prefs(ctx).getString("chat_id", "")?.trim() ?: ""
    fun secret(ctx: Context) = prefs(ctx).getString("secret", "")?.trim() ?: ""

    fun packages(ctx: Context): Set<String> =
        (prefs(ctx).getString("packages", DEFAULT_PACKAGES) ?: DEFAULT_PACKAGES)
            .split(",", " ", "\n").map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    /** Хабари ДС баъди бомуваффақият фиристодан аз панели телефон пок шавад. */
    fun autoClear(ctx: Context) = prefs(ctx).getBoolean("auto_clear", true)

    fun isConfigured(ctx: Context) =
        token(ctx).isNotEmpty() && chatId(ctx).isNotEmpty() && secret(ctx).isNotEmpty()
}
