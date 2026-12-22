package ru.hhautoapply

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

/** Ручные запуски работают с сайтом. Ежедневное обновление ленты только сохраняет посты. */
object Ods {
    private val postRe = Regex("data-post=\"(odsjobs/(\\d+))\"")
    private val textRe = Regex("class=\"tgme_widget_message_text[^\"]*\"[^>]*>(.*?)</div>", RegexOption.DOT_MATCHES_ALL)
    private val linkRe = Regex("href=\"(https://ods\\.ai/jobs/[^\"]+)\"")
    private val dateRe = Regex("<time datetime=\"([^\"]+)\"")
    const val JOBS = "https://ods.ai/jobs"
    private val jobUrl = Regex("https://ods\\.ai/jobs/[a-zA-Z0-9_-]+")
    private val junior = Regex("\\b(junior|intern|стажер|стажёр)", RegexOption.IGNORE_CASE)
    private val telegramPrefix = Regex("^(?:https?://)?(?:www\\.)?(?:t\\.me|telegram\\.me)/", RegexOption.IGNORE_CASE)
    private val linkedInPrefix = Regex("^(?:https?://)?(?:[\\w-]+\\.)?linkedin\\.com/in/", RegexOption.IGNORE_CASE)

    private fun handle(value: String, prefix: Regex) =
        value.trim().replaceFirst(prefix, "").removePrefix("@").substringBefore('?').substringBefore('#').trimEnd('/').lowercase()

    private fun phoneKey(value: String): String {
        val digits = value.filter(Char::isDigit)
        return if (digits.length == 11 && digits.startsWith('8')) "7" + digits.drop(1) else digits
    }

    data class Saved(val added: Int, val seen: Int)

    /** Обновить: читает свежие посты, при первом запуске — до `pages` страниц истории (по ~20 постов). */
    fun refresh(ctx: Context, pages: Int = 10, log: (String) -> Unit = {}): Saved {
        val net = Net()
        return Db(ctx).use { db ->
            val known = db.list("channel = 'ods'").mapTo(mutableSetOf()) { it.url.trimEnd('/') }
            val include = Prefs.list(ctx, "title_include")
            val exclude = Prefs.list(ctx, "title_exclude")
            var before: String? = null
            var added = 0
            var seen = 0
            pages@ for (p in 0 until pages) {
                val html = net.get("https://t.me/s/odsjobs" + (before?.let { "?before=$it" } ?: ""), "text/html")
                val starts = postRe.findAll(html).toList()
                if (starts.isEmpty()) break
                var oldInPage = 0
                for ((i, m) in starts.withIndex()) {
                    val chunk = html.substring(m.range.first, if (i + 1 < starts.size) starts[i + 1].range.first else html.length)
                    val textHtml = textRe.find(chunk)?.groupValues?.get(1) ?: continue
                    val text = Text.stripHtmlKeepLines(textHtml)
                    val title = text.lines().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty().take(140)
                    val url = linkRe.find(textHtml)?.groupValues?.get(1) ?: "https://t.me/${m.groupValues[1]}"
                    val id = "ods:${m.groupValues[2]}"
                    seen++
                    if (db.status(id) != null || !known.add(url.trimEnd('/'))) { oldInPage++; continue }
                    val ok = db.passes(id, title, url, "ods", when {
                        junior.containsMatchIn(title) -> "Начальная позиция или стажировка"
                        Text.isCvHeavy(text) -> "Компьютерное зрение"
                        else -> Text.titleRejection(title, include, exclude)
                    })
                    if (!ok) { db.record(id, title, "", url, url, "", "hidden", "ods"); continue } // не подходит — помним, чтобы не смотреть снова
                    val date = dateRe.find(chunk)?.groupValues?.get(1)?.take(10).orEmpty()
                    // Компания/зарплата/формат — вторая-третья строки поста; описание — остальное
                    val details = text.lines().drop(1).map { it.trim() }.filter { it.isNotEmpty() }
                        .filterNot { it.startsWith("⚠") || it.contains("мошенники", true) }
                        .joinToString("\n")
                    db.record(id, title, details.lines().firstOrNull().orEmpty().take(80), url, url, Text.detectLanguage(text),
                        "saved", "ods", details, if (date.isNotBlank()) "опубликовано $date" else "")
                    added++
                }
                // Вся страница уже была сохранена ранее — дальше в историю не идём
                if (oldInPage == starts.size) break@pages
                before = starts.first().groupValues[2]
            }
            log("ODS: просмотрено $seen постов, сохранено новых вакансий: $added")
            Saved(added, seen)
        }
    }

    data class Scan(val vacancies: List<Application>, val summary: String)

    private suspend fun jobs(browser: BrowserAgent): Map<String, String> {
        if (!browser.open(JOBS)) return emptyMap()
        val jobs = linkedMapOf<String, String>()
        for (step in 0..5) {
            val before = jobs.size
            val raw = browser.call("window.__ag.odsJobs(${step < 5 && before < 100})")
            val page = runCatching { JSONArray(raw) }.getOrNull() ?: break
            for (i in 0 until page.length()) {
                val item = page.getJSONObject(i)
                val url = item.getString("url")
                if (jobUrl.matches(url) && url != "$JOBS/create") jobs[url] = item.getString("title")
            }
            if (jobs.size >= 100 || (step >= 2 && jobs.size == before)) break
            delay(1400)
        }
        return jobs
    }

    private suspend fun read(browser: BrowserAgent, url: String): JSONObject? {
        if (!browser.open(url)) return null
        val expected = JSONObject.quote(url)
        var clicked = false
        repeat(20) {
            val raw = browser.call("window.__ag.contacts($expected)")
            val page = runCatching { JSONObject(raw) }.getOrNull()
            when (page?.optString("state")) {
                "ready", "login" -> return page
                "hidden" -> if (!clicked) clicked = browser.call("window.__ag.contactsReveal($expected)") == "true"
            }
            delay(500)
        }
        return null
    }

    // Только полученные в этом проходе контакты попадают в очередь. Старые карточки нужны для истории.
    suspend fun scan(ctx: Context, browser: BrowserAgent, progress: (String) -> Unit): Scan = Db(ctx).use { db ->
        progress("ODS: открываю ленту вакансий на ods.ai")
        val jobs = jobs(browser)
        if (jobs.isEmpty()) return Scan(emptyList(), "ODS: лента не загрузилась или нет вакансий. Проверьте вход на ODS.")
        val include = Prefs.list(ctx, "title_include")
        val exclude = Prefs.list(ctx, "title_exclude")
        val saved = db.list("channel = 'ods'").groupBy { it.url.substringBefore('?').trimEnd('/') }
        val todo = jobs.entries.filter { (url, title) ->
            saved[url].orEmpty().none { it.status != "saved" || OdsOutreach.isProtected(it) } &&
                db.passes("ods:filter:$url", title, url, "ods", if (junior.containsMatchIn(title))
                    "Начальная позиция или стажировка" else Text.titleRejection(title, include, exclude))
        }.sortedBy { saved[it.key]?.firstOrNull()?.note?.startsWith("контакты:") == true }.take(40)
        val myEmail = Prefs.get(ctx, "email").trim()
        val myTg = handle(Prefs.get(ctx, "telegram"), telegramPrefix)
        val myPhone = phoneKey(Prefs.get(ctx, "phone"))
        val myLinkedIn = handle(Prefs.get(ctx, "linkedin"), linkedInPrefix)
        val fresh = mutableListOf<Application>()
        var unavailable = 0
        var sites = 0
        for ((i, job) in todo.withIndex()) {
            val (url, title) = job
            progress("ODS: ищу контакты ${i + 1}/${todo.size} — $title")
            var page = read(browser, url)
            if (page?.optString("state") == "login") {
                if (browser.requestHelp("Войдите на ODS в окне агента и нажмите «Готово». Затем я снова открою вакансию.")) {
                    page = read(browser, url)
                }
                if (page?.optString("state") == "login") return Scan(emptyList(), "ODS: для показа контактов нужен вход. Запустите снова после входа.")
            }
            if (page == null || page.optString("title") != title) {
                unavailable++
                continue
            }
            val c = page
            val details = c.optString("details")
            if (Text.isCvHeavy(details)) {
                db.passes("ods:filter:$url", title, url, "ods", "Компьютерное зрение")
                continue
            }
            fun arr(k: String) = c.optJSONArray(k)?.let { j -> (0 until j.length()).map { j.getString(it) } }.orEmpty()
            val emails = arr("emails").filterNot { it.equals(myEmail, ignoreCase = true) }.distinctBy { it.lowercase() }
            val tgs = arr("telegrams").filterNot { handle(it, telegramPrefix) == myTg }
            val phones = arr("phones").filterNot { phoneKey(it) == myPhone }.distinctBy(::phoneKey)
            val li = arr("linkedin").filterNot { handle(it, linkedInPrefix) == myLinkedIn }
            val apply = arr("apply")
            if (apply.isNotEmpty()) sites++
            val lines = buildList {
                if (tgs.isNotEmpty()) add("Telegram: " + tgs.joinToString(", ") { "@" + handle(it, telegramPrefix) })
                if (emails.isNotEmpty()) add("Email: " + emails.joinToString(", "))
                if (phones.isNotEmpty()) add("Телефон: " + phones.joinToString(", "))
                if (li.isNotEmpty()) add("LinkedIn: " + li.joinToString(", "))
                if (apply.isNotEmpty()) add("Отклик: " + apply.joinToString(", "))
            }
            val primary = tgs.firstOrNull() ?: emails.firstOrNull()?.let { "mailto:$it" } ?: apply.firstOrNull()
                ?: li.firstOrNull() ?: phones.firstOrNull()?.let { Uri.fromParts("tel", it, null).toString() } ?: url
            val letter = if (lines.isEmpty()) details else "📇 Контакты HR:\n" + lines.joinToString("\n") + "\n\n" + details
            val old = saved[url]?.firstOrNull()
            val id = old?.vacancyId ?: "ods:web:" + url.substringAfterLast('/')
            val company = c.optString("company").ifBlank { old?.employer.orEmpty() }
            val note = if (lines.isEmpty()) "контакты: не найдены" else "контакты: найдены"
            val item = Application(id, title, company, url, primary, Text.detectLanguage(details), "saved", "ods", letter, "", note)
            if (old == null) db.record(id, title, company, url, primary, item.language, "saved", "ods", letter, note)
            else db.updateDetails(id, letter, primary, note)
            if (tgs.isNotEmpty() || emails.isNotEmpty()) fresh.add(item)
        }
        // Для старых попыток разрешена проверка и ручное восстановление черновика без отправки.
        val pending = jobs.keys.flatMap { saved[it].orEmpty() }.filter { it.status == "saved" && OdsOutreach.needsCheck(it) }
        Scan(fresh + pending, "ODS: в ленте ${jobs.size}, отобрано ${todo.size}, с Telegram или почтой ${fresh.size}, с сайтом $sites, не удалось прочитать $unavailable.")
    }
}
