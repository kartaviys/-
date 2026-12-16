package ru.hhautoapply

import android.content.Context
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

/** Обычная веб-сессия Яндекса в том же WebView, что у остальных агентов. */
class YandexMail(private val ctx: Context, private val browser: BrowserAgent, private val status: (String) -> Unit) {
    companion object { const val HOME = "https://mail.yandex.ru/" }
    enum class Result { SENT, ALREADY, UNAVAILABLE, UNCONFIRMED }

    var issue = ""
        private set
    private val script = ctx.assets.open("yandex-mail.js").bufferedReader().use { it.readText() }

    private fun unavailable(reason: String): Result {
        issue = "Яндекс Почта — $reason"
        return Result.UNAVAILABLE
    }

    suspend fun send(address: String, subject: String, text: String, files: List<String>, reserve: () -> Boolean): Result {
        val data = JSONObject().put("to", address).put("subject", subject).put("text", text).put("files", JSONArray(files))
        suspend fun step(action: String) = browser.call("($script)('$action', $data)")
        suspend fun waitFor(action: String, times: Int): String {
            repeat(times) {
                val state = step(action)
                if (state !in setOf("wait", "null")) return state
                delay(600)
            }
            return "timeout"
        }

        suspend fun manual(reason: String): Result {
            val url = browser.currentUrl()
            if (!url.startsWith(HOME) && !url.startsWith("https://mail.yandex.com/")) return unavailable(reason)
            if (!reserve()) return Result.ALREADY
            val request = AgentEngine.Prompt.Mail(address, subject, text, reason)
            return if (AgentEngine.manualMail(ctx, request)) Result.SENT else Result.UNCONFIRMED
        }

        if (!browser.open(HOME)) return unavailable("не удалось открыть почту")
        var state = waitFor("inbox", 15)
        if (state == "login" || state == "timeout") {
            if (!browser.requestHelp("Войдите в Яндекс Почту в этом окне. Когда откроются «Входящие», нажмите «Готово».")) {
                return unavailable("нужен вход через сайт")
            }
            state = waitFor("inbox", 15)
        }
        if (state == "draft") return unavailable("уже открыто письмо. Закройте черновик и запустите снова.")
        if (state != "opened") return unavailable("не найдена кнопка «Написать». Проверьте вход.")
        status("Яндекс Почта — заполняю письмо для $address")
        when (waitFor("fill", 18)) {
            "filled" -> Unit
            "draft" -> return unavailable("закройте ранее открытый черновик")
            else -> return manual("Не удалось распознать форму")
        }
        delay(900)
        when (waitFor("check", 8)) {
            "ready" -> Unit
            "wrong-address" -> return unavailable("лишний или неверный адрес в черновике")
            else -> return manual("Не удалось проверить поля")
        }
        if (files.isNotEmpty()) {
            status("Яндекс Почта — прикрепляю PDF")
            if (step("attach") != "uploading") return manual("Прикрепите PDF")
            delay(1800)
        }
        when (waitFor("ready", 45)) {
            "ready" -> Unit
            "wrong-address" -> return unavailable("лишний или неверный адрес в черновике")
            else -> return manual("Проверьте черновик и загрузку PDF")
        }
        // С этого момента даже отмена фоновой задачи оставляет запрет на повтор.
        if (!reserve()) return Result.ALREADY
        if (step("send") != "clicked") return Result.UNCONFIRMED
        return if (waitFor("sent", 40) == "sent") Result.SENT else Result.UNCONFIRMED
    }
}
