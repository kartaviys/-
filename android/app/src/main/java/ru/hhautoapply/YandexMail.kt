package ru.hhautoapply

import android.content.Context
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

/** Обычная веб-сессия Яндекса в том же WebView, что у остальных агентов. */
class YandexMail(private val ctx: Context, private val browser: BrowserAgent, private val status: (String) -> Unit) {
    companion object { const val HOME = "https://mail.yandex.ru/" }
    enum class Result { SENT, DRAFT, DRAFT_TEXT, ALREADY, UNAVAILABLE, UNCONFIRMED }

    var issue = ""
        private set
    private val script = ctx.assets.open("yandex-mail.js").bufferedReader().use { it.readText() }

    private fun unavailable(reason: String): Result {
        issue = "Яндекс Почта — $reason"
        return Result.UNAVAILABLE
    }

    suspend fun prepare(
        address: String, subject: String, text: String, files: List<String>,
        sendNow: Boolean, verifyOnly: Boolean, reserve: () -> Boolean,
    ): Result {
        val data = JSONObject().put("to", address).put("subject", subject).put("text", text)
            .put("files", JSONArray(files)).put("sendNow", sendNow && !verifyOnly)
        suspend fun step(action: String) = browser.call("($script)('$action', $data)")
        suspend fun waitFor(action: String, times: Int): String {
            repeat(times) {
                val state = step(action)
                if (state !in setOf("wait", "null")) return state
                delay(600)
            }
            return "timeout"
        }

        // Содержимое редактора до перезагрузки и нажатие «Готово» не доказывают сохранение.
        suspend fun verifyDraft(): Result {
            status("Яндекс Почта — проверяю письмо для $address в «Черновиках»")
            browser.load("about:blank")
            if (browser.currentUrl() != "about:blank") return Result.UNCONFIRMED
            if (!browser.open(HOME + "#drafts")) return Result.UNCONFIRMED
            if (waitFor("openDraft", 15) != "opened") {
                if (verifyOnly || !browser.requestHelp("В папке «Черновики» откройте письмо для $address с темой «$subject» и нажмите «Готово». Я сверю адрес и текст.")) {
                    return Result.UNCONFIRMED
                }
            }
            return when (waitFor("verifyDraft", 18)) {
                "verified" -> Result.DRAFT
                "verified-text" -> Result.DRAFT_TEXT
                else -> Result.UNCONFIRMED
            }
        }

        suspend fun saveDraft(): Result {
            status("Яндекс Почта — сохраняю черновик для $address")
            when (waitFor("saveDraft", 40)) {
                "saving" -> delay(2500)
                "autosave" -> delay(7000)
                else -> return Result.UNCONFIRMED
            }
            return verifyDraft()
        }

        suspend fun manual(reason: String): Result {
            val url = browser.currentUrl()
            if (!url.startsWith(HOME) && !url.startsWith("https://mail.yandex.com/")) return Result.UNCONFIRMED
            val request = AgentEngine.Prompt.Mail(address, subject, text, reason)
            if (!AgentEngine.manualMail(ctx, request)) return Result.UNCONFIRMED
            delay(3000)
            return verifyDraft()
        }

        if (verifyOnly) return verifyDraft()
        if (!browser.open(HOME)) return unavailable("не удалось открыть почту")
        var state = waitFor("inbox", 15)
        if (state == "login" || state == "timeout") {
            if (!browser.requestHelp("Войдите в Яндекс Почту в этом окне. Когда откроются «Входящие», нажмите «Готово».")) {
                return unavailable("нужен вход через сайт")
            }
            state = waitFor("inbox", 15)
        }
        if (state == "draft") {
            if (step("check") != "ready") return unavailable("уже открыто другое письмо. Закройте его и запустите снова.")
            if (!reserve()) return Result.ALREADY
            return saveDraft()
        }
        if (state != "opened") return unavailable("не найдена кнопка «Написать». Проверьте вход.")
        // Яндекс начинает автосохранение сразу при вводе.
        if (!reserve()) return Result.ALREADY
        status("Яндекс Почта — заполняю письмо для $address")
        when (waitFor("fill", 18)) {
            "filled" -> Unit
            "draft" -> return unavailable("закройте ранее открытый черновик")
            else -> return manual("Не удалось распознать форму")
        }
        delay(900)
        when (waitFor("check", 8)) {
            "ready" -> Unit
            "wrong-address" -> return Result.UNCONFIRMED
            else -> return manual("Не удалось проверить поля")
        }
        if (files.isNotEmpty()) {
            status("Яндекс Почта — прикрепляю PDF")
            if (step("attach") != "uploading") return saveDraft()
            delay(1800)
        }
        if (!sendNow) return saveDraft()
        when (waitFor("ready", 45)) {
            "ready" -> Unit
            "wrong-address" -> return Result.UNCONFIRMED
            else -> return saveDraft()
        }
        if (step("send") == "clicked" && waitFor("sent", 40) == "sent") return Result.SENT
        return verifyDraft()
    }
}
