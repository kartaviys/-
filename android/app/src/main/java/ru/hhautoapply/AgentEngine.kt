package ru.hhautoapply

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.content.FileProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import kotlin.coroutines.coroutineContext

/**
 * Движок агента — живёт в процессе приложения, а не в окне. Его запускает фоновая задача (RunWorker),
 * поэтому он работает и при выключенном экране. Окно «Агент» только показывает его браузер и отвечает на вопросы.
 */
object AgentEngine {
    sealed class Prompt {
        data class Human(val reason: String) : Prompt()
        data class Confirm(val question: String, val positive: String = "Отправить") : Prompt()
        data class Mail(
            val address: String, val subject: String, val body: String, val reason: String, val recover: Boolean,
        ) : Prompt() {
            var create = false
        }
    }

    val status = MutableStateFlow("Агент не запущен")
    val running = MutableStateFlow(false)
    /** Какой агент сейчас работает: "hh" или "linkedin" ("" — никакой). */
    val target = MutableStateFlow("")
    val prompt = MutableStateFlow<Prompt?>(null)
    private var answer: CompletableDeferred<Boolean>? = null

    @Volatile var web: WebView? = null
        private set
    private var agent: BrowserAgent? = null
    @Volatile private var resumeLang = "ru"

    /** Ответ пользователя на текущий вопрос (Готово/Пропустить, Отправить/Нет). */
    fun answer(v: Boolean) { answer?.complete(v) }

    // ---------- браузер ----------
    @SuppressLint("SetJavaScriptEnabled")
    fun resumeFiles(app: Context): List<File> {
        // копии с понятными именами — так их и увидит HR: «Имя — резюме RU.pdf», «Name — CV EN.pdf»
        val dir = File(app.filesDir, "tg").apply { mkdirs() }
        val who = Prefs.get(app, "name").replace(Regex("[\\\\/:*?\"<>|]"), "").trim()
        return listOf("ru", "en").mapNotNull { lang ->
            val src = File(app.filesDir, "resume_$lang.pdf").takeIf { it.exists() } ?: return@mapNotNull null
            val nice = (if (who.isNotBlank()) "$who — " else "") + if (lang == "ru") "резюме RU.pdf" else "CV EN.pdf"
            File(dir, nice).also { src.copyTo(it, overwrite = true) }
        }
    }

    /** PDF для Telegram Web и Яндекс Почты. */
    @Volatile var attachBoth = false

    suspend fun ensureWeb(ctx: Context): WebView = withContext(Dispatchers.Main) {
        web ?: WebView(ctx.applicationContext).also { w ->
            w.settings.javaScriptEnabled = true
            w.settings.domStorageEnabled = true
            w.settings.userAgentString = Text.chromeUa(ctx)
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
            w.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                    request.url.scheme != "http" && request.url.scheme != "https"
                override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                    agent?.sjPage?.starting()
                }
                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceResponse) {
                    agent?.sjPage?.response(request.isForMainFrame, request.url.toString(), error.statusCode)
                }
                override fun onPageFinished(view: WebView, url: String) { agent?.onPageFinished() }
            }
            w.webChromeClient = object : WebChromeClient() {
                override fun onCreateWindow(view: WebView, dialog: Boolean, gesture: Boolean, result: android.os.Message): Boolean =
                    agent?.superJobPopup?.create(view, result) == true

                override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                    val app = view.context.applicationContext

                    if (target.value == "ods_tg" || target.value == "ods_scan") {
                        val uri = Uri.parse(view.url.orEmpty())
                        if (!attachBoth || uri.scheme != "https" || uri.host !in setOf("mail.yandex.ru", "mail.yandex.com", "web.telegram.org")) {
                            callback.onReceiveValue(null)
                            return true
                        }
                        val files = resumeFiles(app)
                        val pick = if (params.mode == FileChooserParams.MODE_OPEN_MULTIPLE) files else files.take(1)
                        callback.onReceiveValue(pick.map { FileProvider.getUriForFile(app, "${app.packageName}.files", it) }.toTypedArray().takeIf { it.isNotEmpty() })
                        return true
                    }
                    val file = listOf(File(app.filesDir, "resume_$resumeLang.pdf"), File(app.filesDir, "resume_ru.pdf")).firstOrNull { it.exists() }
                    callback.onReceiveValue(file?.let { arrayOf(FileProvider.getUriForFile(app, "${app.packageName}.files", it)) })
                    return true
                }
            }
            keepSize(w)
            web = w
        }
    }

    /** Когда окно агента закрыто, браузер живёт без экрана — задаём ему размер телефона, чтобы страницы верстались. */
    fun keepSize(w: WebView) {
        val dm = w.context.resources.displayMetrics
        w.measure(View.MeasureSpec.makeMeasureSpec(dm.widthPixels, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(dm.heightPixels, View.MeasureSpec.EXACTLY))
        w.layout(0, 0, dm.widthPixels, dm.heightPixels)
    }

    fun attach(container: ViewGroup) {
        val w = web ?: return
        (w.parent as? ViewGroup)?.removeView(w)
        container.addView(w, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    fun detach() {
        val w = web ?: return
        (w.parent as? ViewGroup)?.removeView(w)
        keepSize(w)
    }

    // ---------- вопросы к человеку ----------
    suspend fun manualMail(ctx: Context, request: Prompt.Mail) =
        ask(ctx, request, "Яндекс Почта — проверьте письмо в окне агента")

    private suspend fun ask(ctx: Context, p: Prompt, text: String): Boolean {
        val d = CompletableDeferred<Boolean>()
        answer = d
        prompt.value = p
        // статистика: сколько раз агент просил помощи (капча, вход, подтверждение…) — по ресурсу
        val fallback = when (target.value) { "hh" -> "hh_site"; "habr" -> "habr_agent"; "linkedin" -> "linkedin_agent"; "single" -> "single"; else -> target.value }
        Timing.addHelp(ctx, fallback, Timing.helpKind(text, p is Prompt.Confirm))
        if (target.value == "hh") DailyLog.event(ctx,"hh", if (p is Prompt.Confirm) "Ожидание подтверждения" else "Ожидание помощи до 15 мин")
        RunWorker.attention(ctx, text)
        RunLog.add(ctx, "  ✋ $text")
        try {
            // Ждём до 15 минут; если никто не ответил — пропускаем и идём дальше
            return withTimeoutOrNull(15 * 60_000L) { d.await() } ?: false.also {
                RunLog.add(ctx, "  нет ответа 15 минут — пропуск"); Timing.helpMissed(ctx, fallback)
            }
        } finally {
            // и при отмене (например, капча исчезла сама) убираем вопрос и уведомление
            if (target.value == "hh") DailyLog.event(ctx,"hh", if (d.isCompleted) "Ответ пользователя получен" else "Тайм-аут или отмена ожидания")
            if (answer === d) { prompt.value = null; answer = null }
            RunWorker.clearAttention(ctx)
        }
    }

    // ---------- сессия ----------
    private fun statusOf(o: Outcome) = when (o) {
        Outcome.DONE, Outcome.HUMAN_DONE -> "applied"
        Outcome.SKIPPED -> "manual"
        Outcome.FAILED -> "failed"
    }

    private fun needConfirm(ctx: Context, sourceKey: String) =
        when (sourceKey) { "linkedin" -> Prefs.bool(ctx, "linkedin_confirm"); "ods_tg" -> Prefs.bool(ctx, "ods_tg_confirm"); else -> Prefs.bool(ctx, "agent_confirm") }

    private suspend fun letterFor(ctx: Context, llm: Llm, title: String, employer: String, description: String, lang: String): String =
        withContext(Dispatchers.IO) {
            val v = JSONObject().put("name", title).put("employer", JSONObject().put("name", employer)).put("description", description)
            val resume = Prefs.get(ctx, if (lang == "en") "en_resume_text" else "ru_resume_text").ifBlank { Prefs.get(ctx, "ru_resume_text") }
            Letters.write(llm, v, lang, resume, Prefs.get(ctx, if (lang == "en") "name_en" else "name"),
                Prefs.get(ctx, "en_cv_url"), Prefs.coverLetterTemplate(ctx, lang))
        }

    /** Подходит ли вакансия под целевые роли (нейросеть). Не подходит — пишем в журнал как «пропущена» с причиной. */
    private suspend fun fits(ctx: Context, llm: Llm, db: Db, id: String, title: String, company: String, url: String,
                             desc: String, channel: String): Boolean {
        status.value = "Проверяю, подходит ли «$title»…"
        val resume = Prefs.get(ctx, "ru_resume_text").ifBlank { Prefs.get(ctx, "en_resume_text") }
        val (ok, reason) = withContext(Dispatchers.IO) { Letters.assess(llm, title, desc, Prefs.get(ctx, "target_roles"), resume) }
        Timing.assessed(ctx, channel, ok)
        if (!ok) {
            db.record(id, title, company, url, url, "", "skipped", channel, error = "не подходит: $reason")
            RunLog.add(ctx, "  ✗ $title — не подходит: $reason")
        }
        return ok
    }

    private suspend fun pause(ctx: Context, linkedin: Boolean = false) {
        val lo = if (linkedin) maxOf(30, Prefs.int(ctx, "linkedin_delay_min")) else maxOf(15, Prefs.int(ctx, "delay_min"))
        val hi = maxOf(lo, Prefs.int(ctx, if (linkedin) "linkedin_delay_max" else "delay_max"))
        val sec = (lo..hi).random()
        if (target.value == "hh") DailyLog.event(ctx, "hh", "Плановая пауза $sec с")
        status.value = "Пауза $sec с, чтобы не выглядеть как бот…"
        delay(sec * 1000L)
    }

    /**
     * Запуск агента. single=true — один отклик на странице, которая сейчас открыта в браузере агента.
     * Возвращает краткий итог.
     */
    suspend fun run(ctx: Context, single: Boolean, source: String = "", target: String = "hh"): String {
        if (!running.compareAndSet(expect = false, update = true)) {
            val name = when (this.target.value) { "linkedin" -> "LinkedIn"; "habr" -> "Хабр Карьера"; "ods_tg", "ods_scan" -> "ODS → HR"; "hh" -> "hh"; else -> Sites.byKey(this.target.value)?.name ?: "hh" }
            val msg = "Уже работает агент $name — сначала остановите его"
            RunLog.add(ctx, msg)
            return msg
        }
        this.target.value = if (single) "single" else target
        val logKey = this.target.value.takeIf { it.matches(Regex("[a-z_]{1,32}")) } ?: "agent"
        DailyLog.event(ctx, logKey, "Старт агента")
        try {
            val llm by lazy { Llm(ctx) { RunLog.add(ctx, it) } }
            val w = ensureWeb(ctx)
            val a = BrowserAgent(ctx, w, { llm }, { status.value = it },
                { reason -> ask(ctx, Prompt.Human(reason), reason) },
                { q -> ask(ctx, Prompt.Confirm(q), q) })
            agent = a
            return when {
                single -> runSingle(ctx, a, llm, source)
                target == "linkedin" -> try { a.desktopMode(true); runLinkedIn(ctx, a, llm) } finally { a.desktopMode(false) }
                target == "habr" -> runHabr(ctx, a, llm)
                target == "ods_tg" || target == "ods_scan" -> runOdsOutreach(ctx, a, target == "ods_scan", source == "ods_send")
                Sites.byKey(target) != null -> runSite(ctx, a, llm, Sites.byKey(target)!!)
                else -> runSession(ctx, a, llm)
            }
        } catch (e: StopSessionException) {
            DailyLog.event(ctx, logKey, "Остановка модели · ${e.javaClass.simpleName}")
            status.value = "⛔ ${e.message}"
            RunLog.add(ctx, "⛔ ${e.message}")
            RunWorker.notify(ctx, "Агент остановлен", e.message.orEmpty())
            return e.message.orEmpty()
        } catch (e: kotlinx.coroutines.CancellationException) {
            DailyLog.event(ctx, logKey, "Фоновая задача отменена")
            throw e
        } catch (e: Exception) {
            DailyLog.event(ctx, logKey, "Ошибка · ${e.javaClass.simpleName}")
            throw e
        } finally {
            DailyLog.event(ctx, logKey, "Конец сеанса")
            Timing.end(ctx, applied = false) // последняя вакансия, если сессию прервали
            agent = null
            this.target.value = ""
            prompt.value = null
            running.value = false
        }
    }

    private suspend fun runSingle(ctx: Context, a: BrowserAgent, llm: Llm, source: String): String {
        status.value = "Читаю вакансию и пишу письмо…"
        Timing.begin(ctx, source.ifBlank { "single" })
        val initial = a.currentUrl()
        if (source == "superjob" && !a.employerLogin(initial, restore = true)) return "SuperJob · вход не завершён"
        if (source == "superjob" && a.superJobUnavailable()) return "SuperJob · ${a.superJobIssue}"
        val title = withContext(Dispatchers.Main) { web?.title.orEmpty() }
        val text = a.call("window.__ag.bodyText()")
        val lang = Text.detectLanguage("$title $text").also { resumeLang = it }
        val letter = letterFor(ctx, llm, title, "", text, lang)
        val goal = AgentGoal(title, "", letter, lang)
        val outcome = if (source == "superjob") a.superJobApply(goal, needConfirm(ctx, source), initial)
            else a.runGoal(goal, needConfirm(ctx, source), hh = source == "hh")
        val url = if (source == "superjob") initial.substringBefore('?').substringBefore('#') else a.currentUrl()
        val st = statusOf(outcome)
        val id = if (source == "superjob") Sites.byKey("superjob")?.link?.find(url)?.groupValues?.get(1) else null
        Db(ctx).use { it.record("$source:${id ?: url.hashCode()}", title, "", url, url, lang, st, source, letter, a.superJobIssue) }
        val msg = "Готово: ${Db.STATUS_RU[st]} — $title (${Timing.dur(Timing.end(ctx, st == "applied"))})"
        status.value = "$msg. Можно открыть следующую вакансию и снова нажать «Старт»."
        return msg
    }

    /** Название содержит все слова запроса (дефис = пробел): Хабр ищет и по описанию, а нам нужно по названию. */
    private fun titleMatches(title: String, query: String): Boolean {
        val norm = { x: String -> x.lowercase().replace('-', ' ').replace('ё', 'е') }
        val t = norm(title)
        return norm(query).split(' ').filter { it.isNotBlank() }.all { t.contains(it) }
    }

    /** Общий агент сайта (SuperJob, сайты компаний, США, ОАЭ, Европа): поиск → вакансия → проверка → письмо → отклик. */
    private suspend fun runSite(ctx: Context, a: BrowserAgent, llm: Llm, def: SiteDef): String = Db(ctx).use { db ->
        val limit = Sites.limit(ctx, def).coerceAtLeast(1)
        val dailyCap = Prefs.int(ctx, "site_daily_limit").coerceAtLeast(1)
        val include = Prefs.list(ctx, "title_include")
        val exclude = Prefs.list(ctx, "title_exclude")
        val maxPages = if (def.paged) Prefs.int(ctx, "max_pages").coerceIn(1, 40) else 1
        var done = 0
        val sj = def.key == "superjob"
        var attempts = 0
        fun logSj(message: String) { if (sj) DailyLog.event(ctx, "superjob", message) }
        RunLog.add(ctx, "Агент ${def.name}: старт, лимит $limit (в сутки $dailyCap)")
        fun capReached(): Boolean {
            if (done >= limit) return true
            if (db.appliedTodayIn(def.key) >= dailyCap) { RunLog.add(ctx, "${def.name}: дневной лимит ($dailyCap) достигнут"); return true }
            return false
        }
        val handled = mutableSetOf<String>()
        val queries = if (def.noQuery) listOf("") else Sites.queries(ctx, def)
        queries@ for (query in queries) {
            val pageSeen = mutableSetOf<String>()
            for (page in 0 until maxPages) {
                coroutineContext.ensureActive()
                if (capReached()) break@queries
                val links = a.siteSearch(def, query, page, llm)
                if (links == null) {
                    logSj("Поиск прерван · не удалось загрузить страницу или завершить проверку")
                    break@queries
                }
                if (links.isEmpty()) {
                    logSj("Страница ${page+1} · ссылки на вакансии не найдены")
                    if (page == 0) RunLog.add(ctx, "${def.name}: нет карточек по запросу «$query». Проверьте вход и фильтры.")
                    break
                }
                if (links.count { pageSeen.add(it.id) } == 0) break
                links.filter { it.applied }.forEach {
                    db.markAppliedElsewhere("${def.key}:${it.id}", it.title, it.url, def.key)
                }
                val unique = links.filter { !it.applied && handled.add(it.id) }
                val unseen = unique.filter { !db.seenOnSite(def.key, it.id) }
                val fresh = unseen.filter { it.title.isBlank() || Text.titleOk(it.title, include, exclude) }
                if (sj) {
                    val prev = links.count { it.applied }
                    logSj("Стр. ${page+1} · всего ${links.size} · откликались $prev · повторы ${links.size-prev-unique.size} · в истории ${unique.size-unseen.size} · фильтр названия ${unseen.size-fresh.size} · новых ${fresh.size}")
                }
                Timing.listing(ctx, def.key, unseen.map { it.id to (it in fresh) })
                RunLog.add(ctx, "${def.name} ${if (query.isBlank()) "лента" else "«$query»"}, стр. ${page + 1}: вакансий ${links.size}, новых подходящих ${fresh.size}")
                for (v in fresh) {
                    coroutineContext.ensureActive()
                    if (capReached()) break@queries
                    val id = "${def.key}:${v.id}"
                    logSj("Вакансия #${v.id} · проверка карточки")
                    Timing.begin(ctx, def.key)
                    status.value = "${def.name}: «${v.title.ifBlank { "вакансия" }}» (откликов $done из $limit)"
                    if (!a.open(v.url)) { db.record(id, v.title, "", v.url, v.url, "", "manual", def.key, error = "не открылась"); continue }
                    if (def.key == "superjob" && !a.employerLogin(v.url, restore = true)) {
                        db.record(id, v.title, "", v.url, v.url, "", "manual", def.key, error = "Требуется вход или регистрация")
                        continue
                    }
                    if (def.key == "superjob" && a.superJobUnavailable()) {
                        db.record(id, v.title, "", v.url, v.url, "", "manual", def.key, error = a.superJobIssue)
                        Timing.end(ctx, false)
                        continue
                    }
                    val job = a.siteJob(def, v)
                    if (job == null) {
                        RunLog.add(ctx, "${def.name}: не удалось подтвердить карточку «${v.title}». Проверьте вход на сайт.")
                        Timing.end(ctx, false)
                        continue
                    }
                    val (title, company, desc) = job
                    if (if (def.key == "superjob") a.call("window.__ag.sjStage()") == "sent" else a.pageApplied()) { db.markAppliedElsewhere(id, title, v.url, def.key); continue }
                    if (!Text.titleOk(title, if (!def.strict && v.title.isBlank()) emptyList() else include, exclude)) {
                        db.record(id, title, company, v.url, v.url, "", "skipped", def.key, error = "не подходит по названию"); continue
                    }
                    if (Text.isCvHeavy(desc)) { db.record(id, title, company, v.url, "", "", "skipped", def.key, error = "computer vision"); continue }
                    if (!fits(ctx, llm, db, id, title, company, v.url, desc, def.key)) {
                        logSj("#${v.id} · не прошла проверку соответствия")
                        continue
                    }
                    val lang = Text.detectLanguage("$title $desc").also { resumeLang = it }
                    status.value = "${def.name}: пишу письмо — «$title»"
                    val letter = try { letterFor(ctx, llm, title, company, desc, lang) }
                    catch (e: StopSessionException) { throw e }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: Exception) {
                        logSj("#${v.id} · не удалось подготовить письмо")
                        RunLog.add(ctx, "  ! письмо не сгенерировано: ${e.message}"); continue
                    }
                    if (def.strict && !def.accepts(a.currentUrl(), v.id)) continue
                    val goal = AgentGoal(title, company, letter, lang, def.english)
                    attempts++
                    logSj("#${v.id} · начинаю отклик")
                    val outcome = if (def.key == "superjob") a.superJobApply(goal, needConfirm(ctx, def.key), v.url)
                        else a.runGoal(goal, needConfirm(ctx, def.key))
                    val uncertain = def.strict && statusOf(outcome) == "applied" && !a.pageApplied()
                    val st = if (uncertain) "manual" else statusOf(outcome)
                    db.record(id, title, company, v.url, v.url, lang, st, def.key, letter,
                        if (def.key == "superjob" && a.superJobIssue.isNotEmpty()) a.superJobIssue
                        else if (uncertain || (def.key == "superjob" && st == "manual")) "Нет подтверждения отправки. Проверьте отклик на сайте." else "")
                    logSj("#${v.id} · результат $st")
                    val ms = Timing.end(ctx, st == "applied")
                    RunLog.add(ctx, "• [${def.name}] [$lang] $title → ${Db.STATUS_RU[st]} (${Timing.dur(ms)})")
                    if (uncertain) {
                        val message = "${def.name}: отправка «$title» не подтверждена. Проверьте её на сайте."
                        RunLog.add(ctx, message)
                        status.value = message
                        return@use message
                    }
                    if (st == "applied") { done++; pause(ctx) }
                }
            }
        }
        val summary = if (sj) "SuperJob · попыток $attempts · подтверждено откликов $done."
            else "Агент ${def.name} закончил: откликов $done."
        logSj(summary)
        RunLog.add(ctx, summary)
        status.value = "$summary Подробности — в «Журнале»."
        summary
    }

    private suspend fun runOdsOutreach(ctx: Context, browser: BrowserAgent, preview: Boolean, sendNow: Boolean): String {
        val scan = Ods.scan(ctx, browser) { status.value = it }
        RunLog.add(ctx, scan.summary)
        status.value = scan.summary
        if (preview || scan.vacancies.isEmpty()) return scan.summary
        attachBoth = true
        try {
            return OdsOutreach.run(ctx, browser, scan.vacancies, sendNow, status = { status.value = it }) { question ->
                !needConfirm(ctx, "ods_tg") || ask(ctx, Prompt.Confirm(question, if (sendNow) "Отправить" else "Подготовить"), question)
            }
        } finally {
            attachBoth = false
        }
    }

    /** Агент Хабр Карьеры: ваш список «Что искать» → все страницы → вакансия → письмо → «Откликнуться». */
    private suspend fun runHabr(ctx: Context, a: BrowserAgent, llm: Llm): String {
        val db = Db(ctx)
        val net = Net()
        val limit = Prefs.int(ctx, "habr_limit").coerceAtLeast(1)
        val dailyCap = Prefs.int(ctx, "habr_daily_limit").coerceAtLeast(1)
        val exclude = Prefs.list(ctx, "title_exclude")
        val include = Prefs.list(ctx, "title_include")
        val maxPages = Prefs.int(ctx, "max_pages").coerceIn(1, 40)
        var done = 0
        RunLog.add(ctx, "Агент Хабр Карьеры: старт, лимит $limit (в сутки $dailyCap)")
        fun capReached(): Boolean {
            if (done >= limit) return true
            if (db.appliedTodayIn("habr_agent") >= dailyCap) { RunLog.add(ctx, "Хабр: дневной лимит ($dailyCap) достигнут"); return true }
            return false
        }
        if (!a.habrEnsureLogin()) { RunLog.add(ctx, "Хабр: вход не выполнен"); return "Хабр: вход не выполнен" }
        queries@ for (query in Prefs.list(ctx, "habr_queries", Regex("\n"))) {
            var page = 0
            while (page < maxPages) {
                coroutineContext.ensureActive()
                if (capReached()) break@queries
                status.value = "Хабр: ищу «$query», стр. ${page + 1}"
                val (list, totalPages) = try { withContext(Dispatchers.IO) { Sources.habrPage(net, query, page) } } catch (e: Exception) {
                    RunLog.add(ctx, "Хабр: ошибка поиска — ${e.message}"); break
                }
                if (list.isEmpty()) break
                val fresh = list.filter {
                    !it.junior && (titleMatches(it.title, query) || Text.titleOk(it.title, include, emptyList())) &&
                        Text.titleOk(it.title, emptyList(), exclude) && !db.seen("habr:${it.id}")
                }
                Timing.listing(ctx, "habr_agent", list.filter { !db.seen("habr:${it.id}") }.map { it.id to (it in fresh) })
                RunLog.add(ctx, "Хабр «$query», стр. ${page + 1}/$totalPages: вакансий ${list.size}, новых подходящих ${fresh.size}")
                for (v in fresh) {
                    coroutineContext.ensureActive()
                    if (capReached()) break@queries
                    val id = "habr:${v.id}"
                    Timing.begin(ctx, "habr_agent")
                    status.value = "Хабр: «${v.title}» (откликов $done из $limit)"
                    val (company0, desc) = a.habrOpen(v.id)
                    val company = company0.ifBlank { v.company }
                    if (a.habrApplied()) { db.markAppliedElsewhere(id, v.title, v.url, "habr_agent"); continue } // отклик уже есть
                    if (Text.isCvHeavy(desc)) { db.record(id, v.title, company, v.url, "", "", "skipped", "habr_agent", error = "computer vision"); continue }
                    if (!fits(ctx, llm, db, id, v.title, company, v.url, desc, "habr_agent")) continue
                    val lang = Text.detectLanguage("${v.title} $desc").also { resumeLang = it }
                    status.value = "Хабр: пишу письмо — «${v.title}»"
                    val letter = try { letterFor(ctx, llm, v.title, company, desc, lang) } catch (e: StopSessionException) { throw e } catch (e: Exception) {
                        RunLog.add(ctx, "  ! письмо не сгенерировано: ${e.message}"); continue
                    }
                    val (outcome, note) = a.habrApply(AgentGoal(v.title, company, letter, lang), needConfirm(ctx, "habr"))
                    val st = if (outcome == Outcome.FAILED && note.isNotBlank()) "skipped" else statusOf(outcome)
                    db.record(id, v.title, company, v.url, v.url, lang, st, "habr_agent", letter, note)
                    val ms = Timing.end(ctx, st == "applied" && note.isBlank())
                    RunLog.add(ctx, "• [Хабр] [$lang] ${v.title} — $company → ${Db.STATUS_RU[st]}${if (note.isNotBlank()) " ($note)" else ""} (${Timing.dur(ms)})")
                    if (st == "applied" && note.isBlank()) { done++; pause(ctx) }
                }
                page++
                if (page >= totalPages) break
            }
        }
        val summary = "Агент Хабр Карьеры закончил: откликов $done."
        RunLog.add(ctx, summary)
        status.value = "$summary Подробности — в «Журнале»."
        return summary
    }

    /** LinkedIn-агент: поиск (Easy Apply) → вакансия → письмо → шаги Easy Apply. Отдельные лимиты и паузы. */
    private suspend fun runLinkedIn(ctx: Context, a: BrowserAgent, llm: Llm): String = Db(ctx).use { db ->
        val limit = Prefs.int(ctx, "linkedin_limit").coerceAtLeast(1)
        val dailyCap = Prefs.int(ctx, "linkedin_daily_limit").coerceIn(1, 30)
        val exclude = Prefs.list(ctx, "title_exclude")
        val include = Prefs.list(ctx, "title_include")
        var done = 0
        var stopReason = ""
        val handled = mutableSetOf<String>()
        RunLog.add(ctx, "LinkedIn-агент: старт, лимит $limit (в сутки $dailyCap)")
        fun capReached(): Boolean {
            if (done >= limit || stopReason.isNotBlank()) return true
            if (db.appliedTodayIn("linkedin_agent") + db.linkedinPendingToday() >= dailyCap) {
                stopReason = "Дневной лимит LinkedIn ($dailyCap) достигнут."
                return true
            }
            return false
        }
        if (!a.liEnsureLogin()) {
            val message = "LinkedIn: не удалось проверить вход. Откройте LinkedIn в приложении и проверьте аккаунт."
            RunLog.add(ctx, message)
            status.value = message
            return@use message
        }
        val maxPages = Prefs.int(ctx, "linkedin_pages").coerceIn(1, 40)

        fun alreadySent(v: BrowserAgent.HhVacancy, url: String) {
            val id = "li:${v.id}"
            if (db.status(id) == "needs_review") db.setStatus(id, "applied")
            else db.markAppliedElsewhere(id, v.title, url, "linkedin_agent")
        }

        suspend fun applyAll(list: List<BrowserAgent.HhVacancy>, label: String) {
            list.filter { it.applied }.forEach { alreadySent(it, "https://www.linkedin.com/jobs/view/${it.id}/") }
            val unseen = list.filter { !it.applied && it.id !in handled && !db.seen("li:${it.id}") }
            val fresh = unseen.filter { Text.titleOk(it.title, include, exclude) }
            Timing.listing(ctx, "linkedin_agent", unseen.map { it.id to (it in fresh) })
            RunLog.add(ctx, "LinkedIn $label: вакансий ${list.size}, новых ${fresh.size}")
            for (v in fresh) {
                coroutineContext.ensureActive()
                if (capReached()) return
                if (!handled.add(v.id)) continue
                val id = "li:${v.id}"
                val url = "https://www.linkedin.com/jobs/view/${v.id}/"
                Timing.begin(ctx, "linkedin_agent")
                status.value = "LinkedIn: «${v.title}» (откликов $done из $limit)"
                val job = a.liOpen(v.id)
                if (job == null) {
                    RunLog.add(ctx, "LinkedIn: не удалось прочитать вакансию «${v.title}»")
                    Timing.end(ctx, false)
                    continue
                }
                when (job.state) {
                    "applied" -> {
                        alreadySent(v, url)
                        Timing.end(ctx, false)
                        continue
                    }
                    "external" -> {
                        RunLog.add(ctx, "LinkedIn: «${v.title}» — отклик на внешнем сайте")
                        Timing.end(ctx, false)
                        continue
                    }
                }
                val title = job.title.ifBlank { v.title }
                val company = job.company
                val desc = job.description
                if (Text.isCvHeavy(desc)) {
                    db.record(id, title, company, url, "", "", "skipped", "linkedin_agent", error = "computer vision")
                    Timing.end(ctx, false)
                    continue
                }
                if (!Text.titleOk(title, include, exclude) || !fits(ctx, llm, db, id, title, company, url, desc, "linkedin_agent")) {
                    Timing.end(ctx, false)
                    continue
                }
                val lang = Text.detectLanguage("$title $desc").also { resumeLang = it }
                val letter = ApplicationLetter {
                    status.value = "LinkedIn: пишу письмо — «$title»"
                    letterFor(ctx, llm, title, company, desc, lang)
                }
                val outcome = try {
                    if (!llm.economy) letter.get()
                    a.liApply(v.id, AgentGoal(title, company, letter.text, lang), needConfirm(ctx, "linkedin"), letter) {
                        db.record(id, title, company, url, url, lang, "needs_review", "linkedin_agent", letter.text)
                    }
                } catch (e: StopSessionException) { throw e }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) {
                    // Если сбой произошёл после фиксации попытки, не затираем неопределённый статус.
                    if (db.status(id) == "needs_review") BrowserAgent.LiApply.PENDING
                    else {
                        RunLog.add(ctx, "LinkedIn: ошибка отклика — ${e.message}")
                        BrowserAgent.LiApply.FAILED
                    }
                }
                if (outcome == BrowserAgent.LiApply.ALREADY) {
                    alreadySent(v, url)
                    Timing.end(ctx, false)
                    continue
                }
                if (outcome == BrowserAgent.LiApply.LIMIT) {
                    stopReason = "LinkedIn сообщил о лимите Easy Apply."
                    Timing.end(ctx, false)
                    return
                }
                val st = when (outcome) {
                    BrowserAgent.LiApply.SENT -> "applied"
                    BrowserAgent.LiApply.PENDING -> "needs_review"
                    BrowserAgent.LiApply.SKIPPED -> "manual"
                    else -> "failed"
                }
                db.record(id, title, company, url, url, lang, st, "linkedin_agent", letter.text)
                val ms = Timing.end(ctx, st == "applied")
                RunLog.add(ctx, "• [LinkedIn] [$lang] $title — $company → ${Db.STATUS_RU[st]} (${Timing.dur(ms)})")
                if (outcome == BrowserAgent.LiApply.PENDING) {
                    stopReason = "LinkedIn не подтвердил отправку. Проверьте последнюю вакансию в журнале."
                    return
                }
                if (st == "applied") { done++; pause(ctx, linkedin = true) }
            }
        }

        // 1. Рекомендации LinkedIn (берём только вакансии с Easy Apply)
        val pageSeen = mutableSetOf<String>()
        recs@ for (page in 0 until maxPages) {
            coroutineContext.ensureActive()
            if (capReached()) break@recs
            val list = a.liRecommendedPage(page) ?: break@recs
            if (list.isEmpty()) break
            // Страница не принесла ничего нового (сайт повторяет последнюю) — дальше не листаем
            if (list.count { pageSeen.add(it.id) } == 0) break
            applyAll(list, "рекомендации, стр. ${page + 1}")
        }
        // 2. Ваши запросы (поиск только Easy Apply), все страницы
        queries@ for (query in Prefs.list(ctx, "linkedin_queries", Regex("\n"))) {
            val pageSeen = mutableSetOf<String>()
            for (page in 0 until maxPages) {
                coroutineContext.ensureActive()
                if (capReached()) break@queries
                val list = a.liSearchPage(query, page)
                if (list == null) {
                    stopReason = "Не удалось открыть поиск LinkedIn. Проверьте вход и соединение."
                    break@queries
                }
                if (list.isEmpty()) break
                // Страница не принесла ничего нового (сайт повторяет последнюю) — дальше не листаем
                if (list.count { pageSeen.add(it.id) } == 0) break
                applyAll(list, "«$query», стр. ${page + 1}")
            }
        }
        val summary = "LinkedIn: подтверждено откликов $done." + if (stopReason.isNotBlank()) " $stopReason" else ""
        RunLog.add(ctx, summary)
        status.value = "$summary Подробности — в «Журнале»."
        summary
    }

    private suspend fun runSession(ctx: Context, a: BrowserAgent, llm: Llm): String {
        val db = Db(ctx)
        val limit = Prefs.int(ctx, "agent_limit").coerceAtLeast(1)
        val dailyCap = Prefs.int(ctx, "daily_limit")
        var done = 0
        RunLog.add(ctx, "Агент: старт, лимит $limit откликов")

        fun capReached(): Boolean {
            if (done >= limit) return true
            if (db.appliedToday() >= dailyCap) { RunLog.add(ctx, "Дневной лимит откликов ($dailyCap) достигнут"); return true }
            return false
        }

        // 1. hh.ru через сайт: рекомендации по резюме и запросы по кругу, по hh_batch (30) вакансий на каждый.
        val hh = Sources.byKey("hh")
        if (hh != null && Sources.isOn(ctx, hh) && !HhMode.useApi(ctx)) {
            DailyLog.event(ctx, "hh", "Проверяю вход · за запуск $limit, за сутки $dailyCap")
            if (a.ensureHhLogin()) {
                DailyLog.event(ctx, "hh", "Вход пройден, начинаю поиск")
                val include = Prefs.list(ctx, "title_include")
                val exclude = Prefs.list(ctx, "title_exclude")

                val handled = mutableSetOf<String>() // вакансия может встретиться и в рекомендациях, и в поиске
                val maxPages = Prefs.int(ctx, "max_pages").coerceIn(1, 40)
                val batch = Prefs.int(ctx, "hh_batch").coerceAtLeast(1)

                suspend fun applyOne(v: BrowserAgent.HhVacancy) {
                    Timing.begin(ctx, "hh_site")
                    status.value = "hh: «${v.title}» (откликов $done из $limit)"
                    val url = "https://hh.ru/vacancy/${v.id}"
                    val logId = "hh #${v.id}"
                    val vacancy = a.hhOpen(v.id)
                    if (vacancy == null) {
                        DailyLog.event(ctx, logId, "Не удалось прочитать карточку")
                        db.record(v.id, v.title, "", url, "", "", "failed", "hh_site", error = "Не удалось открыть карточку вакансии")
                        Timing.end(ctx, false)
                        return
                    }
                    val (employer, desc, archived) = vacancy
                    if (archived) { DailyLog.event(ctx, logId, "Архив"); db.record(v.id, v.title, employer, url, "", "", "skipped", "hh_site", error = "Вакансия в архиве"); return }
                    if (a.hhApplied()) { DailyLog.event(ctx, logId, "Уже откликались"); db.markAppliedElsewhere(v.id, v.title, url, "hh_site"); return } // отклик уже есть — письмо не пишем
                    if (Text.isCvHeavy(desc)) { db.record(v.id, v.title, employer, url, "", "", "skipped", "hh_site", error = "computer vision"); return }
                    DailyLog.event(ctx, logId, "Проверка соответствия")
                    if (!fits(ctx, llm, db, v.id, v.title, employer, url, desc, "hh_site")) {
                        DailyLog.event(ctx, logId, "Не подходит")
                        return
                    }
                    DailyLog.event(ctx, logId, "Подготовка письма")
                    val lang = Text.detectLanguage("${v.title} $desc").also { resumeLang = it }
                    status.value = "hh: пишу письмо — «${v.title}»"
                    val letter = try { letterFor(ctx, llm, v.title, employer, desc, lang) } catch (e: StopSessionException) { throw e } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                        DailyLog.event(ctx, logId, "Ошибка подготовки письма · ${e.javaClass.simpleName}")
                        val reason = "Письмо не подготовлено: ${e.message.orEmpty()}"
                        db.record(v.id, v.title, employer, url, "", lang, "failed", "hh_site", error = reason)
                        RunLog.add(ctx, "  ! $reason")
                        Timing.end(ctx, false)
                        return
                    }
                    DailyLog.event(ctx, logId, "Письмо подготовлено")
                    val outcome = a.hhApply(AgentGoal(v.title, employer, letter, lang), needConfirm(ctx, "hh"))
                    val st = statusOf(outcome)
                    DailyLog.event(ctx, logId, "Результат $st")
                    val note = when (outcome) {
                        Outcome.FAILED -> "Агент не завершил отклик"
                        Outcome.SKIPPED -> "Отклик пропущен при заполнении формы"
                        else -> ""
                    }
                    db.record(v.id, v.title, employer, url, url, lang, st, "hh_site", letter, note)
                    val ms = Timing.end(ctx, st == "applied")
                    RunLog.add(ctx, "• [hh] [$lang] ${v.title} — $employer → ${Db.STATUS_RU[st]} (${Timing.dur(ms)})")
                    if (st == "applied") { done++; pause(ctx) }
                }

                /** Поток вакансий: рекомендации под резюме или один поисковый запрос; листается по страницам по мере надобности. */
                class Stream(val label: String, val useInclude: Boolean, val fetch: suspend (Int) -> List<BrowserAgent.HhVacancy>?) {
                    var page = 0; var finished = false
                    val buf = ArrayDeque<BrowserAgent.HhVacancy>(); val pageSeen = mutableSetOf<String>()
                }
                var searchIndex = 0
                fun streamsLabel(label: String) = if (label == "рекомендации") "Рекомендации" else "Запрос №$searchIndex"
                var aborted = false // капча без ответа — останавливаем hh целиком
                suspend fun refill(s: Stream) {
                    var emptyPages = 0
                    while (s.buf.isEmpty() && !s.finished && !aborted) {
                        coroutineContext.ensureActive()
                        if (s.page >= maxPages) { s.finished = true; break }
                        val stream = streamsLabel(s.label)
                        DailyLog.event(ctx, "hh", "$stream · открываю страницу ${s.page+1}")
                        val list = s.fetch(s.page)
                        if (list == null) { DailyLog.event(ctx, "hh", "Прервана загрузка выдачи"); aborted = true; break }
                        // пусто или сайт повторяет последнюю страницу — поток закончился
                        if (list.isEmpty() || list.count { s.pageSeen.add(it.id) } == 0) {
                            DailyLog.event(ctx,"hh", if (list.isEmpty()) "Нет карточек в выдаче" else "Повтор страницы выдачи")
                            s.finished = true; break
                        }
                        // Отмечены в выдаче как «Вы откликнулись» — не открываем, просто запоминаем
                        list.filter { it.applied }.forEach { db.markAppliedElsewhere(it.id, it.title, "https://hh.ru/vacancy/${it.id}", "hh_site") }
                        val fresh = list.filter {
                            !it.applied && it.id !in handled && Text.titleOk(it.title, if (s.useInclude) include else emptyList(), exclude) && !db.seen(it.id)
                        }
                        Timing.listing(ctx, "hh_site", list.filter { !it.applied && !db.seen(it.id) }.map { it.id to (it in fresh) })
                        RunLog.add(ctx, "hh ${s.label}, стр. ${s.page + 1}: вакансий ${list.size}, новых подходящих ${fresh.size}")
                        DailyLog.event(ctx,"hh", "$stream · всего ${list.size}, новых ${fresh.size}, уже откликались ${list.count { it.applied }}")
                        s.buf.addAll(fresh)
                        s.page++
                        if (fresh.isEmpty() && ++emptyPages >= 3) {
                            DailyLog.event(ctx, "hh", "$stream · 3 страницы без новых вакансий, вернусь в следующем круге")
                            break
                        }
                    }
                }

                // Рекомендации hh под каждое резюме («Вакансии для вас»), затем каждый запрос.
                // Идём по кругу: $batch вакансий из рекомендаций → $batch по первому запросу → … → снова рекомендации, следующие $batch.
                val streams = Prefs.list(ctx, "hh_resume_hashes").map { hash -> Stream("рекомендации", true) { p -> a.hhRecommendedPage(hash, p) } } +
                    Prefs.list(ctx, "queries", Regex("\n")).map { q -> Stream("«$q»", false) { p -> a.hhSearchPage(q, p) } } // hh уже нашёл запрос в названии
                rounds@ while (!aborted && streams.any { !it.finished || it.buf.isNotEmpty() }) {
                    searchIndex = 0
                    for (s in streams) {
                        if (!s.useInclude) searchIndex++
                        var n = 0
                        while (n < batch) {
                            coroutineContext.ensureActive()
                            if (capReached()) break@rounds
                            refill(s)
                            if (aborted) break@rounds
                            val v = s.buf.removeFirstOrNull() ?: break
                            if (!handled.add(v.id) || db.seen(v.id)) continue
                            applyOne(v); n++
                        }
                        if (n > 0) RunLog.add(ctx, "hh ${s.label}: просмотрено $n — переключаюсь на следующий запрос")
                    }
                }
            } else {
                DailyLog.event(ctx, "hh", "Вход не пройден")
                RunLog.add(ctx, "hh: вход не выполнен — пропускаю")
            }
        }

        // 2. Очередь «Анкеты» (Хабр, GetMatch, Telegram, удалёнка…). Hacker News — письмом на email, это вручную.
        val queue = db.pendingBrowser().filter { it.channel != "hn" }
        if (queue.isNotEmpty() && !capReached()) RunLog.add(ctx, "Очередь «Анкеты»: ${queue.size}")
        for (app in queue) {
            coroutineContext.ensureActive()
            if (capReached()) break
            val src = Sources.byKey(app.channel)?.name ?: app.channel
            Timing.begin(ctx, app.channel)
            status.value = "$src: «${app.title}» (откликов $done из $limit)"
            resumeLang = app.language.ifBlank { "ru" }
            if (!Text.titleOk(app.title, emptyList(), Prefs.list(ctx, "title_exclude"))) {
                db.setStatus(app.vacancyId, "skipped"); continue
            }
            if (!a.open(app.formUrl)) { db.setStatus(app.vacancyId, "manual"); continue }
            val goal = AgentGoal(app.title, app.employer, app.letter, resumeLang)
            val outcome = if (app.channel == "superjob") a.superJobApply(goal, needConfirm(ctx, app.channel), app.url)
                else a.runGoal(goal, needConfirm(ctx, app.channel), hh = app.channel == "hh")
            val st = statusOf(outcome)
            if (app.channel == "superjob" && a.superJobIssue.isNotEmpty()) {
                db.record(app.vacancyId, app.title, app.employer, app.url, app.formUrl, app.language, st, app.channel, app.letter, a.superJobIssue)
            } else db.setStatus(app.vacancyId, st)
            val ms = Timing.end(ctx, st == "applied")
            RunLog.add(ctx, "• [$src] ${app.title} → ${Db.STATUS_RU[st]} (${Timing.dur(ms)})")
            if (st == "applied") { done++; pause(ctx) }
        }

        DailyLog.event(ctx, "hh", "Выполнено за запуск $done · за день ${db.appliedToday()} из $dailyCap")
        db.close()
        val summary = "Агент закончил: откликов $done."
        RunLog.add(ctx, summary)
        status.value = "$summary Подробности — в «Журнале»."
        return summary
    }
}
