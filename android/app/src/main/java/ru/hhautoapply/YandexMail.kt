package ru.hhautoapply

import android.content.Context
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

/** Браузерная сессия Яндекса. Подтверждаем черновик только чтением из папки после перезагрузки. */
internal class YandexMail(private val page: Page, private val status: (String) -> Unit) {
    companion object { const val HOME = "https://mail.yandex.ru/" }
    enum class Result {
        SENT, DRAFT, DRAFT_TEXT, ALREADY, UNAVAILABLE, UNCONFIRMED, NO_LOGIN;
        val stopQueue get() = this == NO_LOGIN
    }
    enum class Choice { CHECK, CREATE, SKIP }

    interface Page {
        suspend fun open(url: String): Boolean
        suspend fun step(action: String, data: JSONObject): String
        suspend fun readSeparate(data: JSONObject): String?
        suspend fun login(): Boolean
        suspend fun help(data: JSONObject, reason: String, recover: Boolean): Choice
        suspend fun pause(ms: Long) = delay(ms)
    }

    constructor(ctx: Context, browser: BrowserAgent, status: (String) -> Unit) : this(object : Page {
        private val script = ctx.assets.open("yandex-mail.js").bufferedReader().use { it.readText() }
        override suspend fun open(url: String): Boolean {
            if (url != "about:blank") return browser.open(url)
            browser.load(url)
            return browser.currentUrl() == url
        }
        override suspend fun step(action: String, data: JSONObject) = browser.call("($script)('$action', $data)")
        override suspend fun readSeparate(data: JSONObject) = browser.readMailDraft(script, data)
        override suspend fun login() =
            browser.requestHelp("Войдите в Яндекс Почту в этом окне и нажмите «Готово», когда откроется почта.")
        override suspend fun help(data: JSONObject, reason: String, recover: Boolean): Choice {
            val url = browser.currentUrl()
            if (!url.startsWith(HOME) && !url.startsWith("https://mail.yandex.com/")) return Choice.SKIP
            val p = AgentEngine.Prompt.Mail(data.getString("to"), data.getString("subject"), data.getString("text"), reason, recover)
            if (!AgentEngine.manualMail(ctx, p)) return Choice.SKIP
            return if (recover && p.create) Choice.CREATE else Choice.CHECK
        }
    }, status)

    var issue = ""
        private set

    suspend fun prepare(
        address: String, subject: String, text: String, files: List<String>,
        sendNow: Boolean, verifyOnly: Boolean, reserve: () -> Boolean,
    ): Result {
        issue = ""
        // У старой попытки уже есть бронь. Повтор может восстановить только черновик.
        val canSend = sendNow && !verifyOnly
        val data = JSONObject().put("to", address).put("subject", subject).put("text", text)
            .put("files", JSONArray(files)).put("sendNow", canSend)
        var claimed = verifyOnly
        fun claim(): Boolean {
            if (!claimed) claimed = reserve()
            return claimed
        }
        fun problem(reason: String, login: Boolean = false): Result {
            issue = "Яндекс Почта — $reason"
            return when {
                login -> Result.NO_LOGIN
                claimed -> Result.UNCONFIRMED
                else -> Result.UNAVAILABLE
            }
        }
        suspend fun step(action: String) = page.step(action, data)
        suspend fun waitFor(action: String, times: Int): String {
            repeat(times) {
                val state = step(action)
                if (state !in setOf("wait", "null", "navigating")) return state
                page.pause(600)
            }
            return "timeout"
        }

        fun verified(state: String?): Result? = when (state) {
            "verified" -> Result.DRAFT
            "verified-text" -> Result.DRAFT_TEXT
            else -> null
        }

        suspend fun readDraft() = verified(waitFor("verifyDraft", 14))

        // null означает, что пользователь явно выбрал создание недостающего черновика.
        suspend fun verify(recover: Boolean): Result? {
            status("Яндекс Почта — ищу письмо для $address в «Черновиках»")
            if (!page.open("about:blank") || !page.open(HOME + "#drafts")) return problem("не удалось открыть «Черновики»")
            var folder = waitFor("folder", 12)
            if (folder == "login") {
                if (!page.login() || !page.open(HOME + "#drafts")) return problem("нужен вход", true)
                folder = waitFor("folder", 12)
            }
            if (folder == "login") return problem("вход не выполнен", true)
            val found = if (folder == "folder") waitFor("openDraft", 18) else "wrong-folder"
            if (found == "opened") {
                readDraft()?.let { return it }
            }
            val reason = when (found) {
                "opened" -> "Поля открытого черновика не совпали"
                "occupied" -> "Уже открыт редактор"
                "ambiguous" -> "Несколько писем с этой темой"
                "wrong-folder" -> "Откройте «Черновики»"
                else -> "Письмо не найдено в «Черновиках»"
            }
            // Никогда не предлагаем новый экземпляр поверх уже открытого или неоднозначного письма.
            val allowCreate = recover && (found == "timeout" || (found == "wrong-folder" && step("mailbox") == "idle"))
            when (page.help(data, reason, allowCreate)) {
                Choice.CREATE -> if (allowCreate) return null
                Choice.CHECK -> readDraft()?.let { return it }
                Choice.SKIP -> Unit
            }
            return problem(reason)
        }

        suspend fun verifySaved(): Result = checkNotNull(verify(false))

        suspend fun manual(reason: String): Result {
            if (!claim()) return Result.ALREADY
            val hint = if (reason.startsWith("Сохраните")) reason else "$reason. Сохраните письмо вручную и нажмите «Проверить»"
            if (page.help(data, hint, false) != Choice.CHECK) return problem(reason)
            return verifySaved()
        }

        suspend fun save(): Result {
            status("Яндекс Почта — жду сохранения черновика для $address")
            // Проверяем поля ещё раз после загрузки файлов. Долгая загрузка не должна закрывать редактор.
            val state = when (val saving = waitFor("saveDraft", 55)) {
                "saving", "autosave" -> waitFor("saved", 17)
                else -> saving
            }
            return when (state) {
                "saved", "closed" -> verifySaved()
                "wrong-address" -> problem("проверьте получателя и копии")
                "error" -> manual("Яндекс сообщил об ошибке сохранения")
                else -> {
                    status("Яндекс Почта — проверяю «Черновики» во второй вкладке")
                    verified(page.readSeparate(data)) ?: manual("Сохраните и закройте письмо, затем нажмите «Проверить»")
                }
            }
        }

        if (verifyOnly) {
            verify(true)?.let { return it }
            status("Яндекс Почта — восстанавливаю только черновик для $address")
        }
        if (!page.open(HOME)) return problem("не удалось открыть почту")
        var state = waitFor("inbox", 16)
        if (state == "login") {
            if (!page.login()) return problem("нужен вход", true)
            state = waitFor("inbox", 18)
            if (state == "login") return problem("вход не выполнен", true)
        }
        if (state == "draft") {
            if (step("check") != "ready") return problem("открыто другое письмо, закройте его")
            if (!claim()) return Result.ALREADY
            return save()
        }
        if (state != "opened" || waitFor("editor", 10) == "timeout") {
            if (step("mailbox") == "idle" && !page.open(HOME + "#compose")) return problem("не найден редактор письма")
        }
        status("Яндекс Почта — заполняю адрес для $address")
        if (!claim()) return Result.ALREADY
        val fields = listOf("address" to "поле «Кому»", "subject" to "адрес получателя", "body" to "тему", "check" to "текст")
        for ((action, field) in fields) {
            when (waitFor(action, if (action == "address") 18 else 8)) {
                "entered", "filled", "ready" -> page.pause(400)
                "wrong-address" -> return problem("неверный или лишний адрес в письме")
                "multiple", "draft" -> return manual("Проверьте открытый редактор. Чужой текст не изменён")
                else -> return manual("Не удалось проверить $field")
            }
        }
        if (files.isNotEmpty()) {
            status("Яндекс Почта — прикрепляю PDF")
            if (step("attach") != "uploading") return save()
            page.pause(1800)
        }
        if (!canSend) return save()
        when (waitFor("ready", 45)) {
            "ready" -> Unit
            "wrong-address" -> return problem("неверный или лишний адрес")
            else -> return save()
        }
        if (step("send") == "clicked" && waitFor("sent", 40) == "sent") return Result.SENT
        return verifySaved()
    }
}
