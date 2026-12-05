package tj.dilovar.dcnotifier

import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

object TelegramSender {

    enum class Result {
        /** Фиристода шуд. */
        OK,
        /** Интернет/Telegram ҳозир ҷавоб надод — баъдтар аз нав. */
        RETRY,
        /** Токен ё chat_id нодуруст — то ислоҳи танзимот ҳеҷ чиз намеравад. */
        CONFIG_ERROR,
        /** Худи ҳамин паём нодуруст аст — онро партофтан мумкин. */
        BAD_MESSAGE,
    }

    /** Паёмро тавассути Bot API мефиристад ва натиҷаро бо тавзеҳ бармегардонад. */
    fun send(token: String, chatId: String, text: String): Pair<Result, String> {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL("https://api.telegram.org/bot$token/sendMessage")
            conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 15000
            conn.readTimeout = 20000
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")

            val body = "chat_id=" + URLEncoder.encode(chatId, "UTF-8") +
                    "&disable_web_page_preview=true" +
                    "&text=" + URLEncoder.encode(text, "UTF-8")
            OutputStreamWriter(conn.outputStream, "UTF-8").use { it.write(body) }

            val code = conn.responseCode
            if (code in 200..299) return Pair(Result.OK, "")
            val desc = try {
                conn.errorStream?.bufferedReader()?.use { it.readText() }?.take(300) ?: ""
            } catch (e: Exception) { "" }
            val lower = desc.lowercase()
            val result = when {
                code == 429 || code >= 500 -> Result.RETRY
                code == 401 || code == 404 || code == 403 -> Result.CONFIG_ERROR
                lower.contains("chat not found") || lower.contains("not enough rights") ||
                        lower.contains("chat_id") -> Result.CONFIG_ERROR
                code == 400 -> Result.BAD_MESSAGE
                else -> Result.RETRY
            }
            Pair(result, "HTTP $code $desc")
        } catch (e: Exception) {
            Pair(Result.RETRY, e.javaClass.simpleName + ": " + (e.message ?: ""))
        } finally {
            try { conn?.disconnect() } catch (e: Exception) {}
        }
    }
}
