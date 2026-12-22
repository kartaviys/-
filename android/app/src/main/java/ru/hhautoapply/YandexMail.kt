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
        fun trace(stage: String) {}
        suspend fun pause(ms: Long) = delay(ms)
    }

    constructor(ctx: Context, browser: BrowserAgent, status: (String) -> Unit) : this(object : Page {
        override fun trace(stage: String) = DailyLog.event(ctx, "ODS · Почта", stage)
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
        var recovering = false
        var sendAttempted = false
        var asked = false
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

        suspend fun help(reason: String, allowCreate: Boolean): Choice {
            if (asked) return Choice.SKIP
            asked = true
            page.trace("Запрошена помощь · $reason")
            return page.help(data, reason, allowCreate)
        }

        // Перепроверяем до конца окна синхронизации. Непрочитанная папка не равна пустой.
        suspend fun findDraft(): String {
            var missing = 0
            repeat(18) { index ->
                if (index > 0) page.pause(600)
                when (val state = step("openDraft")) {
                    "missing" -> missing++
                    "wait", "null", "navigating" -> missing = 0
                    else -> return state
                }
            }
            return if (missing >= 3) "missing" else "timeout"
        }

        // null разрешает один переход к написанию черновика. Отправлять при этом запрещено.
        suspend fun verify(): Result? {
            status("Яндекс Почта — ищу письмо для $address в «Черновиках»")
            if (!page.open("about:blank") || !page.open(HOME + "#drafts")) return problem("не удалось открыть «Черновики»")
            var folder = waitFor("folder", 12)
            if (folder == "login") {
                if (!page.login() || !page.open(HOME + "#drafts")) return problem("нужен вход", true)
                folder = waitFor("folder", 12)
            }
            if (folder == "login") return problem("вход не выполнен", true)
            val found = if (folder == "folder") findDraft() else "wrong-folder"
            page.trace("Проверка папки · " + when (found) {
                "missing" -> "письмо отсутствует"
                "opened" -> "письмо открыто"
                "occupied" -> "открыт редактор"
                "partial" -> "совпал адрес"
                "ambiguous" -> "несколько совпадений"
                "wrong-folder" -> "не удалось перейти в папку"
                else -> "список не распознан"
            })
            val allowRetry = !recovering && !sendAttempted
            if (found == "opened") readDraft()?.let { return it }
            if (found == "missing") {
                if (allowRetry) return null
                return problem(if (sendAttempted) "нет подтверждения отправки, повтор заблокирован"
                    else "после повторного сохранения письма нет в «Черновиках»")
            }
            val reason = when (found) {
                "opened" -> "Поля открытого черновика не совпали"
                "occupied" -> "Уже открыт редактор"
                "ambiguous" -> "Несколько писем с этой темой"
                "wrong-folder" -> "Откройте «Черновики»"
                "partial" -> "У адресата уже есть черновик с другой темой"
                else -> "Не удалось прочитать список черновиков"
            }
            // Никогда не предлагаем новый экземпляр поверх уже открытого или неоднозначного письма.
            val allowCreate = allowRetry && found in setOf("timeout", "wrong-folder") && step("mailbox") == "idle"
            when (help(reason, allowCreate)) {
                Choice.CREATE -> if (allowCreate) return null
                Choice.CHECK -> readDraft()?.let { return it }
                Choice.SKIP -> Unit
            }
            return problem(reason)
        }

        suspend fun manual(reason: String): Result? {
            if (!claim()) return Result.ALREADY
            val hint = if (reason.startsWith("Сохраните")) reason else "$reason. Сохраните письмо вручную и нажмите «Проверить»"
            if (help(hint, false) != Choice.CHECK) return problem(reason)
            return verify()
        }

        suspend fun save(): Result? {
            status("Яндекс Почта — жду сохранения черновика для $address")
            // Проверяем поля ещё раз после загрузки файлов. Долгая загрузка не должна закрывать редактор.
            val state = when (val saving = waitFor("saveDraft", 55)) {
                "saving", "autosave" -> waitFor("saved", 17)
                else -> saving
            }
            page.trace(when (state) {
                "saved" -> "Яндекс сообщил о сохранении"
                "closed" -> "Редактор закрылся"
                "error" -> "Ошибка сохранения"
                else -> "Нет подтверждения сохранения"
            })
            return when (state) {
                "saved", "closed" -> verify()
                "wrong-address" -> problem("проверьте получателя и копии")
                "error" -> manual("Яндекс сообщил об ошибке сохранения")
                else -> {
                    status("Яндекс Почта — проверяю «Черновики» во второй вкладке")
                    verified(page.readSeparate(data))?.let { return it }
                    if (step("mailbox") == "idle") verify()
                    else manual("Сохраните и закройте письмо, затем нажмите «Проверить»")
                }
            }
        }

        fun editorProblem(state: String) = when (state) {
            "multiple" -> "Открыто несколько редакторов"
            "subject-present" -> "Уже указана тема письма"
            "recipient-present" -> "Уже указан получатель или копия"
            "body-present" -> "В редакторе уже есть текст или изображение"
            "files-present" -> "К письму уже приложен файл"
            else -> "Не удалось проверить поля редактора"
        }

        suspend fun compose(): Result? {
            // При восстановлении «Написать» доступно прямо в «Черновиках».
            if (!recovering && !page.open(HOME)) return problem("не удалось открыть почту")
            var state = waitFor("inbox", 16)
            if (state == "login") {
                if (!page.login()) return problem("нужен вход", true)
                state = waitFor("inbox", 18)
                if (state == "login") return problem("вход не выполнен", true)
            }
            val existing = state == "draft"
            if (existing) {
                // Уже открытый редактор используем только для черновика, без прямой отправки.
                data.put("sendNow", false)
                if (step("check") == "ready") {
                    if (!claim()) return Result.ALREADY
                    return save()
                }
            } else if (state != "opened" || waitFor("editor", 10) == "timeout") {
                if (step("mailbox") == "idle" && !page.open(HOME + "#compose")) return problem("не найден редактор письма")
            }
            val contents = waitFor("inspect", 12)
            if (contents != "empty") {
                val reason = editorProblem(contents)
                page.trace("Проверка редактора · $reason")
                return if (existing) problem("$reason. Закройте это письмо") else manual("$reason. Письмо оставлено без изменений")
            }
            page.trace("Заполнение полей письма")
            status("Яндекс Почта — заполняю адрес для $address")
            if (!claim()) return Result.ALREADY
            val fields = listOf("address" to "поле «Кому»", "subject" to "адрес получателя", "body" to "тему", "check" to "текст")
            for ((action, field) in fields) {
                val result = waitFor(action, if (action == "address") 18 else 8)
                val name = when (action) {
                    "address" -> "Ввод адреса"
                    "subject" -> "Ввод темы"
                    "body" -> "Ввод текста"
                    else -> "Сверка полей"
                }
                val accepted = result in setOf("entered", "filled", "ready")
                page.trace("$name · " + if (accepted) "готово" else "остановка")
                when (result) {
                    "entered", "filled", "ready" -> page.pause(400)
                    "wrong-address" -> return problem("неверный или лишний адрес в письме")
                    "multiple", "draft" -> return manual("$name. Поля изменились во время заполнения")
                    else -> return manual("Не удалось проверить $field")
                }
            }
            if (files.isNotEmpty()) {
                status("Яндекс Почта — прикрепляю PDF")
                if (step("attach") != "uploading") return save()
                page.pause(1800)
            }
            if (!canSend || recovering || existing) return save()
            when (waitFor("ready", 45)) {
                "ready" -> Unit
                "wrong-address" -> return problem("неверный или лишний адрес")
                else -> return save()
            }
            sendAttempted = true
            if (step("send") == "clicked" && waitFor("sent", 40) == "sent") return Result.SENT
            return verify()
        }

        val first = if (verifyOnly) verify() else compose()
        if (first != null) return first
        recovering = true
        data.put("sendNow", false)
        page.trace("Создаю недостающий черновик без отправки")
        status("Яндекс Почта — создаю черновик для $address без отправки")
        return checkNotNull(compose())
    }
}
