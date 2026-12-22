package ru.hhautoapply

import android.content.Context
import android.net.Uri
import android.webkit.WebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume
import kotlin.random.Random

/** Чем закончилась попытка откликнуться. */
enum class Outcome { DONE, HUMAN_DONE, SKIPPED, FAILED }

/** На что откликаемся. */
data class AgentGoal(val title: String, val employer: String, val letter: String, val language: String, val international: Boolean = false)

/**
 * Браузерный агент: управляет WebView как человек.
 * На каждом шаге берёт снимок страницы (кнопки и поля с id), спрашивает модель, что сделать, и делает.
 * Капчу, вход, SMS, оплату и паспортные данные не трогает — зовёт человека.
 */
class BrowserAgent(
    private val ctx: Context,
    private val web: WebView,
    private val llm: () -> Llm,
    private val status: (String) -> Unit,
    /** Пауза «нужен человек»: true — пользователь сделал сам, false — пропустить. */
    private val human: suspend (String) -> Boolean,
    /** Подтверждение перед отправкой: true — отправлять. */
    private val confirm: suspend (String) -> Boolean,
) {
    private val loads = MutableStateFlow(0)
    private var hhId = ""
    private fun trace(stage: String) {
        val source = AgentEngine.target.value
        if (source == "hh" || source == "superjob" || source == "geekjob" || source == "single") {
            val prefix = if (source == "hh" && hhId.isNotEmpty()) "hh #$hhId" else source
            DailyLog.event(ctx, prefix, stage)
        }
    }
    private suspend fun hhState() = call("window.__ag.hhState()").takeIf {
        it in setOf("login","validation","relocation","disabled","letter","questionnaire","dialog","page")
    } ?: "unknown"

    private val agentJs by lazy { ctx.assets.open("agent.js").bufferedReader().readText() }
    private fun stepLimit(hh: Boolean) = Prefs.int(ctx, Prefs.stepKey(hh)).coerceIn(5, 40)
    private val salary get() = Prefs.get(ctx, "salary_answer")
    private val facts get() = Prefs.get(ctx, "candidate_facts")
    private val submitRe = Regex("^\\s*(отправить|откликнуться|подтвердить|submit|apply|send|finish|отправить отклик)", RegexOption.IGNORE_CASE)

    /** Вызывать из WebViewClient.onPageFinished. */
    fun onPageFinished() { loads.value = loads.value + 1 }

    // ---------- низкий уровень ----------
    private suspend fun rawJs(code: String): String = withTimeoutOrNull(140_000L) {
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine<String> { cont -> web.evaluateJavascript(code) { if (cont.isActive) cont.resume(it ?: "null") } }
        }
    } ?: error("Нет ответа от WebView")

    var reviewReason = ""
        private set

    internal suspend fun <T : Any> watched(work: suspend () -> T): T? {
        reviewReason = ""
        val result = watchProgress({ AgentEngine.prompt.value != null }, {
            rawJs("window.__ag && window.__ag.progressKey()").takeUnless { it == "null" || it == "\"\"" }
        }, work = work)
        if (result == null) {
            reviewReason = "Две минуты без изменений формы. Отправка не подтверждена, попытка не повторяется."
            DailyLog.event(ctx, AgentEngine.target.value, reviewReason)
        }
        return result
    }

    internal suspend fun attempt(source: String, work: suspend () -> Outcome): Outcome {
        val result = watched(work)
        if (source == "geekjob" && result == Outcome.HUMAN_DONE) reviewReason = "Проверьте результат на GeekJob"
        if (result != null && reviewReason.isEmpty()) return result
        val confirmed = withTimeoutOrNull(4500L) {
            when (source) {
                "hh", "hh_site" -> hhApplied()
                "superjob" -> sjConfirmed || sjState() == "sent"
                "geekjob" -> call("window.__ag.geekStage()") == "sent"
                "habr", "habr_agent" -> habrApplied()
                else -> call("window.__ag.sjStage()") == "sent"
            }
        } == true
        trace(if (confirmed) "Отправка подтверждена повторной проверкой" else "Нет подтверждения, перехожу дальше")
        if (confirmed) reviewReason = ""
        return if (confirmed) Outcome.DONE else Outcome.SKIPPED
    }

    /** Выполняет выражение с помощниками агента и возвращает строку. */
    suspend fun call(expr: String): String {
        rawJs(agentJs)
        val raw = rawJs(expr)
        return try { JSONTokener(raw).nextValue() as? String ?: raw } catch (_: Exception) { raw }
    }

    suspend fun load(url: String) {
        val before = loads.value
        withContext(Dispatchers.Main) { web.loadUrl(url) }
        val loaded = withTimeoutOrNull(35_000) { loads.first { it > before } }
        if (loaded == null) trace("Загрузка страницы дольше 35 с")
        delay(1800 + Random.nextLong(1200))
    }

    /**
     * Капча и антибот-проверки. Автопроверку (Cloudflare «Just a moment») просто ждём,
     * настоящую капчу решает человек. true — можно продолжать, false — пропустить.
     */
    suspend fun passBlockers(): Boolean {
        repeat(6) {
            when (call("window.__ag.blocker()")) {
                "auto" -> { status("Сайт проверяет браузер, жду…"); delay(4000) }
                "human" -> {
                    trace("Капча, ожидание пользователя")
                    RunLog.add(ctx, "  капча — жду человека")
                    // Ждём либо кнопку, либо пока капча исчезнет сама (тогда продолжаем без нажатия «Готово»)
                    return coroutineScope {
                        val solved = async {
                            do { delay(3000) } while (call("window.__ag.blocker()") != "")
                            true
                        }
                        val manual = async { human("Капча: решите её в окне ниже — агент продолжит сам, как только она исчезнет") }
                        val r = select<Boolean> {
                            solved.onAwait { it }
                            manual.onAwait { it }
                        }
                        solved.cancel(); manual.cancel()
                        r
                    }
                }
                else -> return true
            }
        }
        return human("Сайт долго проверяет браузер. Если видите капчу — решите её и нажмите «Готово»")
    }

    /** Открыть страницу и пройти антибот-проверку. */
    suspend fun open(url: String): Boolean { load(url); return passBlockers() }

    suspend fun requestHelp(reason: String) = human(reason)

    suspend fun currentUrl(): String = withContext(Dispatchers.Main) { web.url.orEmpty() }

    private fun q(s: String) = JSONObject.quote(s)

    // ---------- универсальный агент ----------
    private fun systemPrompt(resumeTitle: String, international: Boolean) = """
Ты — агент, который управляет браузером, чтобы откликнуться на вакансию от лица кандидата.
Каждый шаг тебе дают: цель, профиль кандидата, письмо, историю твоих действий и снимок страницы
(список интерактивных элементов с id, у некоторых есть data-qa в поле qa, и видимый текст).
Выбери ОДНО следующее действие и верни JSON:
{"action": "click"|"type"|"select"|"scroll"|"back"|"wait"|"done"|"human"|"fail", "id": "e12", "text": "...", "why": "кратко, по-русски"}
Правила:
- Цель — отправить отклик именно на эту вакансию: нажать «Откликнуться»/«Apply», выбрать резюме «$resumeTitle»
  (если предлагают выбор), вставить сопроводительное письмо, ответить на вопросы анкеты и отправить.
- Чтобы вставить письмо целиком, используй type с text "{{LETTER}}" — оно подставится само.
- Ответы на вопросы анкеты — только факты из резюме и профиля, коротко, от первого лица.
- ${if (international) "Для вопросов о зарплате, валюте, визе и разрешении на работу вызывай human. Не выбирай ответы наугад." else "Любой вопрос о зарплате или ожиданиях по доходу: строго \"$salary\"."}
- Всегда помни о кандидате (используй в ответах на вопросы анкеты): $facts
  Вопрос про военный билет / воинский учёт — ответ «да, военный билет есть». Вопрос про формат работы (офис, гибрид,
  удалёнка, график) — кандидат готов к любому формату; выбирай вариант, который предлагает работодатель, или «любой».
- Поле загрузки резюме/CV (input type=file): действие click по нему — файл прикрепится автоматически.
- Вход/регистрация, капча, код из SMS/почты, оплата, паспорт, номер карты — action "human" с объяснением.
- Видимость резюме у кандидата уже «Видно всем работодателям» — подсказки и предупреждения о видимости резюме
  игнорируй и не проси человека её менять: просто продолжай отклик («Откликнуться» / «Отправить»).
  Если hh пишет, что видимость нужно сменить, — значит выбрано не то резюме: выбери резюме «$resumeTitle» и продолжай.
- Не нажимай рекламу, другие вакансии, «В избранное», соцсети, «Скачать приложение».
- Видишь подтверждение («Отклик отправлен», «Резюме доставлено», «Вы откликнулись», «Application submitted»,
  «Thank you for applying») — "done".
- Вакансия в архиве/закрыта или откликнуться невозможно — "fail".
- Нужного элемента нет на экране — "scroll" с text "down" или "up".
- Не повторяй одно и то же действие больше двух раз подряд: если не помогает — "human".
""".trimIndent()

    private fun userPrompt(g: AgentGoal, snap: JSONObject, history: List<String>): String {
        val resume = Prefs.get(ctx, if (g.language == "en") "en_resume_text" else "ru_resume_text")
            .ifBlank { Prefs.get(ctx, "ru_resume_text") }
        // Стабильный префикс помогает провайдеру повторно использовать профиль и резюме.
        val compact = llm().economy
        val cover = if (compact) "Письмо подставляется по команде {{LETTER}}."
            else "СОПРОВОДИТЕЛЬНОЕ ПИСЬМО (начало): ${g.letter.take(600)}"
        return "ПРОФИЛЬ КАНДИДАТА: ${Prefs.profileJson(ctx)}\n\n" +
            "РЕЗЮМЕ (кратко): ${resume.take(3000)}\n\n" +
            "ЦЕЛЬ: откликнуться на вакансию «${g.title}»${if (g.employer.isNotBlank()) " — ${g.employer}" else ""}\n\n" +
            "$cover\n\nИСТОРИЯ ДЕЙСТВИЙ:\n${history.takeLast(if (compact) 4 else 8).joinToString("\n").ifBlank { "(пока ничего)" }}\n\n" +
            "СНИМОК СТРАНИЦЫ:\n$snap"
    }

    private fun element(snap: JSONObject, id: String): JSONObject? {
        val arr = snap.optJSONArray("elements") ?: JSONArray()
        return (0 until arr.length()).map { arr.getJSONObject(it) }.firstOrNull { it.optString("id") == id }
    }

    private fun describe(e: JSONObject?) = e?.let { (it.optString("text").ifBlank { it.optString("qa") }).take(50) }.orEmpty()

    internal val sjPage = SuperJobPage()
    private var sjConfirmed = false
    var superJobIssue = ""
        private set

    private suspend fun sjState(): String {
        val url = currentUrl()
        val code = sjPage.code(url)
        val state = if (code != null) "unavailable" else call("window.__ag.sjStage()")
        // Уведомление об отправке может исчезнуть до повторной проверки.
        if (state == "sent") sjConfirmed = true
        if (state == "unavailable" && superJobIssue.isEmpty()) {
            val host = EmployerSites.host(url).orEmpty()
            superJobIssue = "Страница вакансии или анкеты недоступна" + (code?.let { " · HTTP $it" } ?: "")
            trace("$superJobIssue · $host")
            status("SuperJob — $superJobIssue. Пропускаю.")
        }
        return state
    }

    suspend fun superJobUnavailable(): Boolean = sjState() == "unavailable"

    private suspend fun portalHelp(text: String) = sjPage.waitForHelp(::superJobUnavailable) { human(text) }

    /** Вход не завершает отклик. До исчезновения формы входа её снимок не уходит в модель. */
    suspend fun employerLogin(job: String, restore: Boolean = false): Boolean {
        if (restore) superJobIssue = ""
        repeat(3) {
            if (sjState() != "auth") return true
            val domain = EmployerSites.host(currentUrl()) ?: return false
            EmployerSites.remember(ctx, domain, job, "Нужен вход")
            trace("Нужен вход или регистрация")
            if (!human("Нужен вход или регистрация на $domain. Войдите в окне агента, затем нажмите «Готово» для продолжения отклика.")) return false
            delay(1100)
            val after = sjState()
            if (after in setOf("sent", "form", "page")) {
                EmployerSites.remember(ctx, domain, job, "Вход пройден")
                if (restore && after == "page" && Sites.byKey("superjob")!!.link.containsMatchIn(job) &&
                    currentUrl().substringBefore('?') != job.substringBefore('?')) {
                    if (!open(job) || sjState() == "auth") return false
                }
                trace("Форма входа закрыта, продолжаю отклик")
                return true
            }
        }
        return false
    }

    suspend fun superJobApply(g: AgentGoal, confirmSubmit: Boolean, job: String): Outcome {
        superJobIssue = ""
        sjConfirmed = false
        val outcome = runGoal(g, confirmSubmit, superJobUrl = job)
        if (outcome != Outcome.DONE && outcome != Outcome.HUMAN_DONE) return outcome
        if (sjConfirmed) return Outcome.DONE
        repeat(5) {
            if (sjState() == "sent") return Outcome.DONE
            delay(700)
        }
        trace("Нет подтверждения от работодателя")
        return Outcome.SKIPPED
    }

    internal var superJobPopup: SuperJobPopup? = null
        private set

    /** Вызываем только из проверенной карточки. Внешнюю анкету открываем в рабочем окне. */
    private suspend fun openSuperJobGate(origin: String, initial: String): Boolean {
        val transition = PortalTransition()
        var destination: String? = null
        var changed = false
        status("SuperJob — открываю анкету на сайте работодателя…")
        trace("Внешняя анкета · найдена инструкция работодателя")
        try {
            withContext(Dispatchers.Main) {
                if (web.url == origin) {
                    superJobPopup = SuperJobPopup(web, origin)
                    superJobPopup?.start()
                }
            }
            if (currentUrl() != origin) return true
            if (initial == "external") {
                if (call("window.__ag.sjGate(true)") == "ok") trace("Внешняя анкета · нажал кнопку")
            }
            var changes = 0
            while (true) {
                delay(500)
                if (currentUrl() != origin) { changed = true; break }
                destination = withContext(Dispatchers.Main) { superJobPopup?.destination }
                if (destination != null) break
                val state = call("window.__ag.sjGate()")
                if (state == "changed" && superJobUnavailable()) return false
                // Пока React меняет разметку, исчезновение кнопки не доказывает переход.
                changes = if (state == "changed") changes + 1 else 0
                when (transition.poll(if (changes == 1) "pending" else state)) {
                    PortalTransition.Decision.NEXT -> { changed = true; break }
                    PortalTransition.Decision.WAIT -> continue
                    PortalTransition.Decision.HELP -> break
                    PortalTransition.Decision.RETRY -> {
                        if (currentUrl() != origin) { changed = true; break }
                        if (call("window.__ag.sjGate(true)") == "ok") trace("Внешняя анкета · повтор перехода")
                    }
                }
            }
        } finally {
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main) {
                superJobPopup?.close()
                superJobPopup = null
            }
        }
        if (changed || currentUrl() != origin) {
            trace("Внешняя анкета · страница изменилась")
            delay(1200)
            return true
        }
        destination?.let {
            trace("Внешняя анкета · открываю ссылку из нового окна")
            return open(it)
        }
        trace("Внешняя анкета · переход не подтверждён")
        if (!portalHelp("SuperJob не открыл сайт работодателя. Откройте анкету в этом окне и нажмите «Готово», чтобы продолжить заполнение.")) return false
        // После ручного нажатия переход может завершиться позже ответа пользователя.
        repeat(16) {
            delay(500)
            if (currentUrl() != origin || call("window.__ag.sjGate()") == "changed") return true
        }
        trace("После помощи всё ещё открыта карточка SuperJob")
        return false
    }

    private suspend fun awaitPortal(url: String, id: String, allowRetry: Boolean): Boolean {
        val transition = PortalTransition()
        status("Жду открытия анкеты работодателя…")
        trace("Ожидание перехода после нажатия")
        while (true) {
            delay(500)
            if (currentUrl() != url) return true
            val state = call("window.__ag.portalButton(${q(id)})")
            when (transition.poll(state)) {
                PortalTransition.Decision.NEXT -> return true
                PortalTransition.Decision.WAIT -> continue
                PortalTransition.Decision.RETRY -> {
                    if (!allowRetry) break
                    if (currentUrl() != url) return true
                    // Повторно сверяем кнопку и предупреждение сайта непосредственно перед нажатием.
                    if (call("window.__ag.portalButton(${q(id)},true)") == "ok") {
                        trace("Повторное открытие внешней анкеты")
                        status("Повторно открываю анкету работодателя…")
                    }
                }
                PortalTransition.Decision.HELP -> break
            }
        }
        trace("Переход к анкете не подтверждён")
        val hint = "Анкета не открылась. Откройте её в этом окне и нажмите «Готово», чтобы агент продолжил."
        return if (EmployerSites.host(url)?.let(EmployerSites::superJob) == true) portalHelp(hint) else human(hint)
    }

    /**
     * Доводит отклик до конца на текущей странице.
     * @param guard проверка перед каждым шагом (со 2-го): вернула результат — агент останавливается.
     *   Нужна, чтобы агент не бродил по сайту после отправки (например, Хабр открывает «Ваш отклик»).
     */
    suspend fun runGoal(g: AgentGoal, confirmSubmit: Boolean, guard: (suspend () -> Outcome?)? = null,
                        superJobUrl: String? = null, hh: Boolean = false, geek: Boolean = false): Outcome {
        val history = mutableListOf<String>()
        val maxSteps = stepLimit(hh)
        val progress = StepProgress()
        val employers = mutableSetOf<String>()
        var followed = false
        var returnedToJob = false
        var manualTransition = false
        val submitted = mutableSetOf<String>()
        val sj = superJobUrl != null
        val openedPortals = mutableSetOf<String>()
        val resumeTitle = Prefs.get(ctx, if (g.language == "en") "en_title" else "ru_title")
        for (step in 1..maxSteps) {
            if (!passBlockers()) return Outcome.SKIPPED
            if (step > 1 && guard != null) guard()?.let { return it }
            if (hh && hhApplied()) return Outcome.DONE
            if (sj) {
                val domain = EmployerSites.host(currentUrl()) ?: return Outcome.SKIPPED
                if (!EmployerSites.superJob(domain) && employers.add(domain)) {
                    EmployerSites.remember(ctx, domain, superJobUrl!!)
                    status("SuperJob → $domain · продолжаю отклик")
                    trace("Переход на сайт работодателя")
                }
                val stage = sjState()
                when (stage) {
                    "unsafe", "unavailable" -> return Outcome.SKIPPED
                    "sent" -> return Outcome.DONE
                    "auth" -> {
                        if (!employerLogin(superJobUrl!!)) return Outcome.SKIPPED
                        if (!returnedToJob && sjState() == "page" && Uri.parse(currentUrl()).path?.trim('/') in setOf("", "profile", "account", "dashboard", "cabinet", "applicant")) {
                            returnedToJob = true
                            followed = false
                            if (!open(superJobUrl)) return Outcome.SKIPPED
                        }
                        continue
                    }
                    "page", "form" -> if (EmployerSites.superJob(domain)) {
                        val origin = currentUrl()
                        val jobPattern = Sites.byKey("superjob")!!.link
                        val jobId = jobPattern.find(superJobUrl!!)?.groupValues?.get(1)
                        val pageId = jobPattern.find(origin)?.groupValues?.get(1)
                        if (pageId != null && jobId != null && pageId != jobId) return Outcome.SKIPPED
                        if (pageId != null) {
                            val gate = call("window.__ag.sjGate()")
                            if (gate == "unsafe") return Outcome.SKIPPED
                            if (gate in setOf("external", "busy", "pending")) {
                                if (followed) {
                                    trace("Внешняя анкета · остались на той же карточке, пропускаю")
                                    return Outcome.SKIPPED
                                }
                                if (confirmSubmit && !confirm("Открыть анкету работодателя для «${g.title}»?")) return Outcome.SKIPPED
                                followed = true
                                if (!openSuperJobGate(origin, gate)) return Outcome.SKIPPED
                                continue
                            }
                        }
                        if (!followed && pageId != null) {
                            val external = call("window.__ag.sjExternal()")
                            if (EmployerSites.host(external) != null) {
                                if (confirmSubmit && !confirm("Открыть анкету работодателя для «${g.title}»?")) return Outcome.SKIPPED
                                trace("Переход по ссылке на анкету работодателя")
                                followed = true
                                if (!open(external)) return Outcome.SKIPPED
                                continue
                            }
                        }
                    }
                    else -> { delay(800); continue }
                }
            }
            if (geek) {
                when (call("window.__ag.geekStage()")) {
                    "sent" -> return Outcome.DONE
                    "auth" -> {
                        if (!human("Войдите на GeekJob и вернитесь к форме отклика.")) return Outcome.SKIPPED
                        continue
                    }
                    "page", "form" -> Unit
                    "wait" -> { delay(700); continue }
                    else -> return Outcome.SKIPPED
                }
            }
            if (hh && hhState() == "login") {
                if (!human("Войдите на hh.ru и нажмите «Готово», чтобы продолжить отклик.")) return Outcome.SKIPPED
                continue
            }
            if (!g.international) call("window.__ag.fillSalary(${q(salary)})")
            val snapshot = when {
                sj -> "sjSnapshot"
                geek -> "geekSnapshot"
                hh -> "hhSnapshot"
                else -> "snapshot"
            }
            val snap = try { JSONObject(call("window.__ag.$snapshot()")) } catch (e: org.json.JSONException) {
                trace("Шаг $step · снимок без данных, жду страницу")
                delay(2000); continue
            }
            if (sj || geek) {
                when (if (sj) sjState() else call("window.__ag.geekStage()")) {
                    "auth" -> continue
                    "unavailable" -> return Outcome.SKIPPED
                    "sent" -> return Outcome.DONE
                }
                if (!snap.has("elements")) { delay(500); continue }
                snap.put("url", snap.optString("url").substringBefore('?').substringBefore('#'))
                val controls = snap.optJSONArray("elements")
                if (controls != null) for (i in 0 until controls.length()) {
                    val field = controls.getJSONObject(i)
                    if (field.has("href")) field.put("href", field.optString("href").substringBefore('?').substringBefore('#'))
                    if (field.has("value")) field.put("value", if (field.optString("value").isBlank()) "" else "(заполнено)")
                }
            }
            val stage = if (hh) hhState() else if ((sj || geek) && snap.optBoolean("dialog")) "dialog" else "form"
            trace("Шаг $step/$maxSteps · $stage · элементов ${snap.optJSONArray("elements")?.length()} · жду модель")
            val d = try {
                runInterruptible(Dispatchers.IO) { llm().completeJson(systemPrompt(resumeTitle, g.international), userPrompt(g, snap, history), 1500) }
            } catch (e: StopSessionException) { throw e }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) {
                trace("Ошибка модели: ${e.javaClass.simpleName}")
                status("Нейросеть не ответила: ${e.message}"); return Outcome.FAILED
            }
            val action = d.optString("action")
            val id = d.optString("id")
            val text = d.optString("text")
            val why = d.optString("why")
            val el = element(snap, id)
            status("Шаг $step/$maxSteps: $action ${describe(el)} — $why")
            RunLog.add(ctx, "  агент: $action ${describe(el)} — $why")

            val actionLog = action.takeIf { it in setOf("type","click","select","back","scroll","wait","human","done","fail") } ?: "unknown"
            val qa = el?.optString("qa")?.takeIf { it.matches(Regex("[a-zA-Z_-]{1,60}")) }.orEmpty()
            val elementId = id.takeIf { it.matches(Regex("e[0-9]{1,5}")) }.orEmpty()
            trace("Шаг $step · $actionLog $elementId $qa")
            if (sj) {
                when (sjState()) {
                    "auth" -> continue
                    "sent" -> return Outcome.DONE
                    "page", "form" -> if (currentUrl().substringBefore('?').substringBefore('#') != snap.optString("url")) continue
                    else -> return Outcome.SKIPPED
                }
            }
            val control = if ((sj || geek) && action in setOf("click", "type", "select")) {
                if (el == null || elementId.isBlank()) continue
                val current = if (geek) call("window.__ag.geekTarget(${q(id)})") else call("window.__ag.sjTarget(${q(id)},${snap.optBoolean("dialog")})")
                if (current !in setOf("ready", "submit")) {
                    trace("Элемент изменился, читаю форму заново")
                    continue
                }
                current
            } else ""
            if (progress.repeated(snap, action, el, text)) {
                trace("Стоп · одно и то же действие без прогресса · $stage · $actionLog $qa")
                if (hh || geek || submitted.isNotEmpty()) {
                    reviewReason = "Повтор действия $actionLog без изменения формы. Проверьте результат на сайте."
                    return Outcome.SKIPPED
                }
                if (sj && action == "click" && !manualTransition) {
                    manualTransition = true
                    if (!portalHelp("Переход не сработал. Откройте следующий экран анкеты и нажмите «Готово». Я продолжу заполнение.")) return Outcome.SKIPPED
                    delay(1000)
                    continue
                }
                if (!human("Страница не меняется после $actionLog. Проверьте обязательные поля и завершите отклик вручную.")) return Outcome.SKIPPED
                return if (hh && !hhApplied()) Outcome.SKIPPED else Outcome.HUMAN_DONE
            }

            val result = when (action) {
                "done" -> {
                    if (geek || hh && !hhApplied()) {
                        reviewReason = "Модель закончила заполнение без подтверждения отправки сайтом"
                        trace(reviewReason)
                        return Outcome.SKIPPED
                    }
                    return Outcome.DONE
                }
                "fail" -> { RunLog.add(ctx, "  агент: отклик невозможен — $why"); return Outcome.FAILED }
                "human" -> {
                    if (!human(why.ifBlank { "Нужна ваша помощь" })) return Outcome.SKIPPED
                    if (sj || hh || geek) continue
                    return Outcome.HUMAN_DONE
                }
                "click" -> {
                    if (confirmSubmit && (control == "submit" || submitRe.containsMatchIn(el?.optString("text").orEmpty()))) {
                        if (!confirm("Агент хочет нажать «${describe(el)}» и отправить отклик на «${g.title}». Отправить?")) {
                            return Outcome.SKIPPED
                        }
                    }
                    if ((hh || sj || geek) && (control == "submit" || qa.contains("submit") || Regex("^(отправить|submit|send)",RegexOption.IGNORE_CASE).containsMatchIn(el?.optString("text").orEmpty()))) {
                        val key = currentUrl().substringBefore('?') + "|" + qa + "|" + describe(el)
                        if (!submitted.add(key)) {
                            reviewReason = "Повторная отправка предотвращена. Проверьте результат на сайте."
                            trace(reviewReason)
                            return Outcome.SKIPPED
                        }
                    }
                    val url = currentUrl()
                    val portal = EmployerSites.host(url)?.let { host ->
                        (sj && EmployerSites.superJob(host)) || host == "geekjob.ru" || host.endsWith(".geekjob.ru")
                    } == true
                    val state = if (portal) call("window.__ag.portalButton(${q(id)})") else ""
                    if (state == "busy") {
                        if (!awaitPortal(url, id, false)) return Outcome.SKIPPED
                        continue
                    }
                    val external = state == "external"
                    if (external && !openedPortals.add(url.substringBefore('?').substringBefore('#'))) {
                        trace("Повторный цикл перехода заблокирован")
                        return Outcome.SKIPPED
                    }
                    if (sj && call("window.__ag.sjTarget(${q(id)},${snap.optBoolean("dialog")})") != control) continue
                    if (geek && call("window.__ag.geekTarget(${q(id)})") != control) continue
                    val clicked = call("window.__ag.click(${q(id)}, ${sj || geek || external})")
                    if (hh && qa == "vacancy-response-submit-popup" && clicked != "missing") {
                        repeat(8) {
                            delay(600)
                            if (hhApplied()) return Outcome.DONE
                        }
                        if (hhState() !in setOf("validation","questionnaire","login")) {
                            reviewReason = "hh не подтвердил отправку в форме отклика"
                            return Outcome.SKIPPED
                        }
                    }
                    if (control == "submit" && clicked !in setOf("missing", "unsafe")) {
                        trace("Нажата отправка, проверяю подтверждение")
                        var nextForm = false
                        for (poll in 1..24) {
                            delay(500)
                            val after = if (sj) sjState() else call("window.__ag.geekStage()")
                            when (after) {
                                "sent" -> return Outcome.DONE
                                "unavailable" -> return Outcome.SKIPPED
                                "auth" -> { nextForm = true; break }
                                "form" -> if (poll >= 4 && currentUrl().substringBefore('?').substringBefore('#') !=
                                        url.substringBefore('?').substringBefore('#')) {
                                    nextForm = true
                                    break
                                }
                            }
                        }
                        if (nextForm) continue
                        trace("За 12 с подтверждение не появилось")
                        reviewReason = "После нажатия кнопки отправки сайт не подтвердил отклик."
                        return Outcome.SKIPPED
                    }
                    if (portal && clicked == "ok" && (external || call("window.__ag.portalButton(${q(id)})") == "busy")) {
                        if (!awaitPortal(url, id, external)) return Outcome.SKIPPED
                    }
                    clicked
                }
                "type" -> {
                    val label = el?.optString("text").orEmpty() + " " + el?.optString("name").orEmpty()
                    if (g.international && Text.salary.containsMatchIn(label)) {
                        return if (human("Уточните сумму и валюту на сайте и завершите отклик вручную. После отправки нажмите «Готово».")) {
                            Outcome.HUMAN_DONE
                        } else Outcome.SKIPPED
                    }
                    val value = when {
                        Text.salary.containsMatchIn(label) -> salary
                        text.contains("{{LETTER}}") -> text.replace("{{LETTER}}", g.letter)
                        else -> text
                    }
                    if (Text.forbidden.containsMatchIn(label)) {
                        return if (human("Поле «${label.trim()}» агент не заполняет — введите сами")) Outcome.HUMAN_DONE else Outcome.SKIPPED
                    }
                    call("window.__ag.type(${q(id)}, ${q(value)})")
                }
                "select" -> call("window.__ag.select(${q(id)}, ${q(text)})")
                "scroll" -> call("window.__ag.scroll(${q(text)})")
                "back" -> withContext(Dispatchers.Main) { if (web.canGoBack()) web.goBack(); "ok" }
                "wait" -> { delay(2500); "ok" }
                else -> "unknown"
            }
            trace("Шаг $step · результат " + (result.takeIf { it in setOf("ok","missing","no-option","unsafe","unknown") } ?: "нет ответа"))
            history += "$step. $action ${describe(el)}${if (action == "type") " = «${text.take(40)}»" else ""} → $result"
            delay(1200 + Random.nextLong(1500))
        }
        // На последнем шаге могла состояться отправка. Дожидаемся квитанции сайта.
        if (hh || sj) repeat(5) {
            if (hh && hhApplied()) return Outcome.DONE
            if (sj) when (sjState()) {
                "sent" -> return Outcome.DONE
                "unavailable" -> return Outcome.SKIPPED
            }
            delay(600)
        }
        trace("Стоп · исчерпаны $maxSteps шагов")
        if (hh || geek) {
            reviewReason = "За $maxSteps шагов сайт не подтвердил отклик"
            return Outcome.SKIPPED
        }
        return if (human("Агент не справился за $maxSteps шагов")) Outcome.HUMAN_DONE else Outcome.SKIPPED
    }

    // ---------- hh.ru через сайт ----------
    data class HhVacancy(val id: String, val title: String, val applied: Boolean = false)

    /** Проверка входа на hh.ru; если не вошли — просим войти. */
    suspend fun ensureHhLogin(): Boolean {
        if (!open("https://hh.ru/applicant/resumes")) return false
        val url = currentUrl()
        if (url.contains("login") || url.contains("/account/")) {
            if (!human("Войдите в свой аккаунт hh.ru в этом окне, затем нажмите «Готово»")) return false
            if (!open("https://hh.ru/applicant/resumes")) return false
        }
        importHhResumes()
        return true
    }

    /**
     * Минимальная настройка: если тексты/названия резюме не заданы, берём их прямо из профиля hh.
     * Язык резюме определяется по его тексту: русское — для русских вакансий, английское — для английских.
     */
    private suspend fun importHhResumes() {
        val list = try { JSONArray(call("window.__ag.hhResumes()")) } catch (_: Exception) { JSONArray() }
        if (list.length() == 0) { RunLog.add(ctx, "hh: резюме в профиле не найдены"); return }
        // Хэши резюме — для «рекомендованных вакансий» hh
        Prefs.set(ctx, "hh_resume_hashes", (0 until list.length()).joinToString(",") { list.getJSONObject(it).getString("id") })
        val need = listOf("ru_resume_text", "en_resume_text", "ru_title", "en_title").any { Prefs.get(ctx, it).isBlank() }
        if (!need) return
        status("Импортирую резюме из профиля hh…")
        for (i in 0 until minOf(list.length(), 4)) {
            val r = list.getJSONObject(i)
            if (!open("https://hh.ru/resume/${r.getString("id")}")) continue
            val text = call("window.__ag.bodyText()")
            val lang = Text.detectLanguage(text)
            val title = r.getString("title")
            if (Prefs.get(ctx, "${lang}_title").isBlank()) Prefs.set(ctx, "${lang}_title", title)
            if (Prefs.get(ctx, "${lang}_resume_text").isBlank()) Prefs.set(ctx, "${lang}_resume_text", text)
            RunLog.add(ctx, "hh: резюме «$title» ($lang) импортировано")
        }
    }

    fun hhSearchUrl(query: String, page: Int): String = Uri.parse("https://hh.ru/search/vacancy").buildUpon()
        .appendQueryParameter("text", query)
        .appendQueryParameter("search_field", "name")
        .apply {
            if (Prefs.bool(ctx, "experience_filter")) {
                appendQueryParameter("experience", "between3And6"); appendQueryParameter("experience", "moreThan6")
            }
            Prefs.get(ctx, "area").trim().takeIf { it.isNotEmpty() }?.let { appendQueryParameter("area", it) }
        }
        .apply { Prefs.get(ctx, "period").trim().takeIf { it.isNotEmpty() && it != "0" }?.let { appendQueryParameter("search_period", it) } }
        .appendQueryParameter("order_by", "publication_time")
        .appendQueryParameter("items_on_page", "50")
        .appendQueryParameter("page", page.toString())
        .apply { if (Prefs.bool(ctx, "remote_only")) appendQueryParameter("schedule", "remote") }
        .build().toString()

    /** Подходящие вакансии, которые hh сам рекомендует под резюме («Вакансии для вас»). */
    suspend fun hhRecommendedPage(resumeHash: String, page: Int): List<HhVacancy>? {
        hhId = ""
        status("hh: рекомендованные вакансии, стр. ${page + 1}")
        val url = "https://hh.ru/search/vacancy?resume=$resumeHash&order_by=publication_time&items_on_page=50&page=$page"
        if (!open(url)) return null
        val arr = try { JSONArray(call("window.__ag.hhLinks()")) } catch (_: Exception) { JSONArray() }
        return (0 until arr.length()).map { arr.getJSONObject(it) }.map { HhVacancy(it.getString("id"), it.getString("title"), it.optBoolean("applied")) }
    }

    /** Одна страница поиска hh. null — не удалось пройти проверку (капча без ответа). */
    suspend fun hhSearchPage(query: String, page: Int): List<HhVacancy>? {
        hhId = ""
        status("hh: ищу «${query.take(40)}», стр. ${page + 1}")
        if (!open(hhSearchUrl(query, page))) return null
        val arr = try { JSONArray(call("window.__ag.hhLinks()")) } catch (_: Exception) { JSONArray() }
        return (0 until arr.length()).map { arr.getJSONObject(it) }.map { HhVacancy(it.getString("id"), it.getString("title"), it.optBoolean("applied")) }
    }

    suspend fun hhCollect(queries: List<String>, pages: Int = 2): List<HhVacancy> {
        val out = LinkedHashMap<String, HhVacancy>()
        for (query in queries) {
            for (page in 0 until pages) {
                hhId = ""
        status("hh: ищу «${query.take(40)}…», стр. ${page + 1}")
                if (!open(hhSearchUrl(query, page))) return out.values.toList()
                val arr = try { JSONArray(call("window.__ag.hhLinks()")) } catch (_: Exception) { JSONArray() }
                if (arr.length() == 0) break
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    out.putIfAbsent(o.getString("id"), HhVacancy(o.getString("id"), o.getString("title")))
                }
                delay(1500 + Random.nextLong(2000))
            }
        }
        return out.values.toList()
    }

    /** Открывает вакансию и возвращает (работодатель, описание, в архиве?). */
    suspend fun hhOpen(id: String): Triple<String, String, Boolean>? {
        hhId = id.takeIf { it.matches(Regex("[0-9]{1,15}")) }.orEmpty()
        trace("Открываю вакансию")
        if (!open("https://hh.ru/vacancy/$id")) return null
        val route = Uri.parse(currentUrl())
        val host = route.host.orEmpty()
        if (route.scheme != "https" || (host != "hh.ru" && !host.endsWith(".hh.ru")) || route.path?.trimEnd('/') != "/vacancy/$id") return null
        val employer = call("window.__ag.textOf('[data-qa=\"vacancy-company-name\"]')")
        val body = call("window.__ag.bodyText()")
        val archived = body.contains("Вакансия в архиве", true) || body.contains("vacancy is archived", true)
        val desc = call("window.__ag.textOf('[data-qa=\"vacancy-description\"]')").ifBlank {
            if (has("[data-qa=\"vacancy-title\"]")) body else ""
        }
        if (!archived && desc.isBlank() && !hhApplied()) return null
        return Triple(employer, desc, archived)
    }

    private suspend fun has(sel: String) = call("window.__ag.has(${q(sel)})") == "true"

    /** На открытой странице вакансии hh уже есть отклик. */
    suspend fun hhApplied(): Boolean = call("window.__ag.hhReceipt()") == "true"

    /**
     * Отклик на открытой странице вакансии hh. Сначала быстрый сценарий по data-qa,
     * если что-то не нашлось или появился тест — доделывает универсальный агент.
     */
    suspend fun hhApply(g: AgentGoal, confirmSubmit: Boolean): Outcome {
        suspend fun fallback(reason: String): Outcome {
            trace("Перехожу к пошаговому заполнению · $reason · ${hhState()}")
            val outcome = runGoal(g, confirmSubmit, hh = true)
            if (outcome == Outcome.HUMAN_DONE && !hhApplied()) return Outcome.SKIPPED
            return outcome
        }
        trace("Начинаю быстрый отклик")
        if (hhApplied()) return Outcome.DONE
        val clicked = call("window.__ag.clickSel('[data-qa=\"vacancy-response-link-top\"], [data-qa=\"vacancy-response-link-bottom\"]')")
        if (clicked != "ok") return fallback("кнопка отклика не найдена")
        delay(2500)
        if (!passBlockers()) return Outcome.SKIPPED
        if (has("[data-qa=\"relocation-warning-confirm\"]")) {
            call("window.__ag.clickSel('[data-qa=\"relocation-warning-confirm\"]')"); delay(2000)
        }
        // Тест от работодателя или отдельная страница отклика — это работа агента
        if (currentUrl().contains("vacancy_response")) return fallback("анкета работодателя")

        val resumeTitle = Prefs.get(ctx, if (g.language == "en") "en_title" else "ru_title")
        val picked = call("window.__ag.pickResume(${q(resumeTitle)})")
        trace("Выбор резюме · " + (picked.takeIf { it in setOf("ok","not-found","none") } ?: "нет ответа"))
        if (picked == "not-found" && resumeTitle.isNotBlank()) return fallback("не найдено нужное резюме")
        if (has("[data-qa=\"vacancy-response-letter-toggle\"]")) {
            call("window.__ag.clickSel('[data-qa=\"vacancy-response-letter-toggle\"]')"); delay(800)
        }
        val letterOk = call("window.__ag.fillSel('[data-qa=\"vacancy-response-popup-form-letter-input\"]', ${q(g.letter)})") == "ok"
        if (!letterOk) return fallback("нет поля письма")
        call("window.__ag.fillSalary(${q(salary)})")
        if (confirmSubmit && !confirm("Отправить отклик на «${g.title}»?")) return Outcome.SKIPPED
        when (call("window.__ag.clickSel('[data-qa=\"vacancy-response-submit-popup\"]')")) {
            "missing" -> return fallback("нет кнопки отправки")
            "ok" -> trace("Нажата отправка, проверяю подтверждение")
            else -> {
                reviewReason = "hh не ответил после нажатия отправки"
                return Outcome.SKIPPED
            }
        }
        delay(3000)
        if (!passBlockers()) return Outcome.SKIPPED
        // Иногда после отклика hh просит письмо отдельной формой
        if (call("window.__ag.fillSel('[data-qa=\"vacancy-response-letter-input\"]', ${q(g.letter)})") == "ok") {
            call("window.__ag.clickSel('[data-qa=\"vacancy-response-letter-submit\"]')"); delay(2000)
        }
        if (currentUrl().contains("vacancy_response")) return fallback("анкета после отправки")
        repeat(5) {
            if (hhApplied()) return Outcome.DONE
            if (hhState() == "validation") return fallback("ошибка проверки полей")
            delay(850)
        }
        reviewReason = "Нет подтверждения hh после отправки. Проверьте отклик на сайте."
        trace("Нет подтверждения после отправки · ${hhState()} · не повторяю")
        return Outcome.SKIPPED
    }

    // ---------- LinkedIn ----------
    private val desktopUa = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"

    /** LinkedIn в мобильном браузере гонит в приложение — открываем десктопную версию. */
    suspend fun desktopMode(on: Boolean) = withContext(Dispatchers.Main) {
        web.settings.userAgentString = if (on) desktopUa else Text.chromeUa(ctx)
        web.settings.useWideViewPort = on
        web.settings.loadWithOverviewMode = on
    }

    /** Вторая вкладка с теми же cookies. Не закрываем письмо, пока автосохранение не подтверждено. */
    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    suspend fun readMailDraft(script: String, data: JSONObject): String? = withContext(Dispatchers.Main) {
        val tab = WebView(ctx.applicationContext)
        try {
            val reader = BrowserAgent(ctx, tab, llm, {}, { false }, { false })
            tab.settings.javaScriptEnabled = true
            tab.settings.domStorageEnabled = true
            reader.desktopMode(true)
            tab.webViewClient = object : android.webkit.WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest): Boolean {
                    val uri = request.url
                    return request.isForMainFrame && (uri.scheme != "https" || uri.host !in setOf("mail.yandex.ru", "mail.yandex.com"))
                }
                override fun onPageFinished(view: WebView, url: String) = reader.onPageFinished()
            }
            AgentEngine.keepSize(tab)
            withTimeoutOrNull(20_000) {
                reader.load(YandexMail.HOME + "#drafts")
                var action = "openDraft"
                repeat(24) {
                    val state = reader.call("($script)('$action', $data)")
                    when (state) {
                        "opened" -> action = "verifyDraft"
                        "verified", "verified-text" -> if (action == "verifyDraft") return@withTimeoutOrNull state
                        "wait", "null", "missing", "wrong-folder" -> Unit
                        else -> return@withTimeoutOrNull null
                    }
                    delay(500)
                }
                null
            }
        } finally {
            tab.stopLoading()
            tab.destroy()
        }
    }

    suspend fun liEnsureLogin(): Boolean {
        if (!open("https://www.linkedin.com/feed/")) return false
        if (liSession() == "login") {
            if (!human("Войдите в LinkedIn в этом окне (email и пароль), затем нажмите «Готово»")) return false
            if (!open("https://www.linkedin.com/feed/")) return false
        }
        return liSession() == "signed-in"
    }

    private suspend fun liSession(): String {
        repeat(5) {
            val state = call("window.__ag.liSession()")
            if (state == "signed-in" || state == "login") return state
            delay(800)
        }
        return "unavailable"
    }

    fun liSearchUrl(query: String, page: Int): String = Uri.parse("https://www.linkedin.com/jobs/search/").buildUpon()
        .appendQueryParameter("keywords", query)
        .appendQueryParameter("f_AL", "true")            // только Easy Apply
        .appendQueryParameter("sortBy", "DD")            // сначала свежие
        .appendQueryParameter("f_TPR", "r${Prefs.int(ctx, "linkedin_days").coerceIn(1, 30) * 86400}")
        .apply {
            Prefs.get(ctx, "linkedin_location").trim().takeIf { it.isNotEmpty() }?.let { appendQueryParameter("location", it) }
            if (Prefs.bool(ctx, "linkedin_remote")) appendQueryParameter("f_WT", "2")
            if (Prefs.bool(ctx, "linkedin_senior_only")) appendQueryParameter("f_E", "4")
            if (page > 0) appendQueryParameter("start", (page * 25).toString())
        }
        .build().toString()

    suspend fun liSearchPage(query: String, page: Int): List<HhVacancy>? {
        status("LinkedIn: ищу «${query.take(40)}», стр. ${page + 1}")
        return liListing(liSearchUrl(query, page))
    }

    /** Вакансии, которые LinkedIn рекомендует вам («Recommended for you»). */
    suspend fun liRecommendedPage(page: Int): List<HhVacancy>? {
        status("LinkedIn: рекомендованные вакансии, стр. ${page + 1}")
        val url = "https://www.linkedin.com/jobs/collections/recommended/" + if (page > 0) "?start=${page * 24}" else ""
        return liListing(url)
    }

    private suspend fun liListing(url: String): List<HhVacancy>? {
        if (!open(url) || liSession() != "signed-in") return null
        val vacancies = linkedMapOf<String, HhVacancy>()
        repeat(5) { step ->
            val raw = call("window.__ag.liLinks()")
            val items = try { JSONArray(raw) } catch (_: org.json.JSONException) { return null }
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                val id = item.optString("id")
                val title = item.optString("title")
                if (id.isBlank() || title.isBlank()) continue
                if (id !in vacancies || item.optBoolean("applied")) vacancies[id] = HhVacancy(id, title, item.optBoolean("applied"))
            }
            if (step < 4) { call("window.__ag.liScrollResults()"); delay(900) }
        }
        return vacancies.values.toList()
    }

    data class LiJob(val state: String, val title: String, val company: String, val description: String)
    enum class LiApply { SENT, ALREADY, SKIPPED, FAILED, PENDING, LIMIT }

    suspend fun liOpen(id: String): LiJob? {
        if (!open("https://www.linkedin.com/jobs/view/$id/") || liSession() != "signed-in") return null
        repeat(5) {
            val raw = call("window.__ag.liJob(${q(id)})")
            val job = try { JSONObject(raw) } catch (_: org.json.JSONException) { return null }
            if (job.optString("state") in setOf("applied", "easy", "external")) {
                return LiJob(job.getString("state"), job.optString("title"), job.optString("company"), job.optString("description"))
            }
            delay(850)
        }
        return null
    }

    suspend fun liApply(id: String, g: AgentGoal, confirmSubmit: Boolean, letter: ApplicationLetter, rememberPending: () -> Unit): LiApply {
        val job = q(id)
        suspend fun state() = call("window.__ag.liApplyState($job)")
        suspend fun verify(): LiApply {
            repeat(10) {
                if (state() == "sent") return LiApply.SENT
                delay(850)
            }
            return LiApply.PENDING
        }
        suspend fun manual(reason: String): LiApply {
            rememberPending()
            human("LinkedIn: $reason Проверьте форму вакансии «${g.title}». После проверки нажмите «Готово».")
            return verify()
        }
        when (state()) {
            "sent" -> return LiApply.ALREADY
            "limit" -> return LiApply.LIMIT
        }
        if (call("window.__ag.liEasyApply($job)") != "ok") return LiApply.FAILED
        var ready = false
        for (retry in 1..8) {
            when (state()) {
                "form" -> { ready = true; break }
                "sent" -> return LiApply.ALREADY
                "limit" -> return LiApply.LIMIT
            }
            delay(850)
        }
        if (!ready) return LiApply.FAILED
        val history = mutableListOf<String>()
        var lastAction = ""
        var repeated = 0
        val resumeTitle = Prefs.get(ctx, if (g.language == "en") "en_title" else "ru_title")
        val instructions = """
            Заполни только открытое окно Easy Apply вакансии. Верни JSON с action (click, type, select,
            scroll, wait, human), id элемента, text и кратким why. Используй только предоставленные факты.
            Не угадывай ответы, валюту, разрешение на работу или согласия. Если данных не хватает, выбери human.
            Если есть выбор резюме, используй «$resumeTitle». Для загрузки резюме нажми его input type=file.
            Для письма используй type с text "{{LETTER}}". Пройдя все обязательные поля, выбери Review.
            На проверенном последнем шаге выбери Submit application. Нажимай только элементы формы.
            Поля с пометкой «заполнено» уже содержат данные, сохраняй их при отсутствии причины менять.
        """.trimIndent()
        for (step in 1..stepLimit(false)) {
            when (state()) {
                "sent" -> return LiApply.SENT
                "limit" -> return LiApply.LIMIT
                "form" -> Unit
                else -> return LiApply.FAILED
            }
            val raw = call("window.__ag.liSnapshot($job)")
            val snap = try { JSONObject(raw) } catch (_: org.json.JSONException) { return LiApply.FAILED }
            val decision = runInterruptible(Dispatchers.IO) { llm().completeJson(instructions, userPrompt(g, snap, history), 1200, Task.LINKEDIN) }
            val action = decision.optString("action")
            val id = decision.optString("id")
            val why = decision.optString("why")
            val chosen = element(snap, id)
            val label = describe(chosen)
            val requested = decision.optString("text")
            val key = "$action|$id|$requested"
            repeated = if (key == lastAction) repeated + 1 else 0
            lastAction = key
            if (repeated >= 2 || action == "human" || action == "done") return manual("Нужна проверка полей.")
            if (action !in setOf("click", "type", "select", "scroll", "wait")) return manual("Нужна проверка шага.")
            if (action in setOf("click", "type", "select") && (chosen == null ||
                    Text.forbidden.containsMatchIn(label + " " + chosen.optString("name")))) {
                return manual("Проверьте выбранное поле.")
            }
            val value = if ("{{LETTER}}" in requested) {
                if (action != "type") return manual("Проверьте поле письма.")
                requested.replace("{{LETTER}}", letter.get())
            } else requested
            status("LinkedIn: шаг $step — $label")
            val result = if (action == "wait") "ok"
            else call("window.__ag.liFormAction($job, ${q(id)}, ${q(action)}, ${q(value)})")
            when (result) {
                "submit" -> {
                    if (confirmSubmit && !confirm("Отправить отклик на «${g.title}» в LinkedIn?")) return LiApply.SKIPPED
                    rememberPending()
                    call("window.__ag.liFormAction($job, ${q(id)}, 'submit', '')")
                    return verify()
                }
                "manual" -> return manual("Нужна проверка шага.")
            }
            history.add("$step. $action $label → $result ($why)")
            delay(1100)
        }
        return manual("Проверьте и завершите оставшиеся шаги.")
    }

    // ---------- Хабр Карьера ----------
    suspend fun habrEnsureLogin(): Boolean {
        if (!open("https://career.habr.com/")) return false
        if (call("window.__ag.habrLoggedIn()") == "true") return true
        if (!human("Войдите в Хабр Карьеру в этом окне (кнопка «Войти»), затем нажмите «Готово»")) return false
        return open("https://career.habr.com/")
    }

    /** Открывает вакансию Хабра: (компания, описание). */
    suspend fun habrOpen(id: String): Pair<String, String> {
        if (!open("https://career.habr.com/vacancies/$id")) return "" to ""
        val company = call("window.__ag.textOf('.company_name, .vacancy-company__title, .company-about__title')")
        val desc = call("window.__ag.textOf('.vacancy-description__text')").ifBlank { call("window.__ag.bodyText()") }
        return company to desc
    }

    suspend fun habrApplied(): Boolean = call("window.__ag.habrApplied()") == "true"

    /** Отклик на Хабре: «Откликнуться» → письмо/вопросы и отправку проходит универсальный агент. */
    suspend fun habrApply(g: AgentGoal, confirmSubmit: Boolean): Pair<Outcome, String> {
        val vacancyUrl = currentUrl().substringBefore("?").substringBefore("#")
        // Агент работает только на странице этой вакансии: отклик появился — готово; ушёл в отклики/чат — тоже значит отправлено;
        // ушёл куда-то ещё — останавливаемся, а не бродим по старым откликам.
        val guard: suspend () -> Outcome? = {
            val url = currentUrl()
            when {
                habrApplied() -> Outcome.DONE
                Regex("/responses|/conversations|/chats").containsMatchIn(url) -> Outcome.DONE
                !url.startsWith(vacancyUrl) -> { RunLog.add(ctx, "  агент ушёл со страницы вакансии ($url) — стоп"); Outcome.SKIPPED }
                else -> null
            }
        }
        return when (call("window.__ag.habrRespond()")) {
            "applied" -> Outcome.DONE to "уже откликались"
            "external" -> Outcome.FAILED to "отклик только на сайте компании"
            "missing" -> Outcome.FAILED to "нет кнопки «Откликнуться»" // не отдаём нейросети — иначе она уходит смотреть старые отклики
            else -> { delay(2000); runGoal(g, confirmSubmit, guard) to "" }
        }
    }

    // ---------- Telegram Web: сообщение HR ----------
    enum class TgResult { SENT, DRAFT, ALREADY, NO_LOGIN, BLOCKED, FAILED, OCCUPIED, UNCONFIRMED }

    /** Вход в Telegram Web (web.telegram.org/k). Нет входа — просим человека войти в окне агента. */
    suspend fun tgEnsureLogin(): Boolean {
        load("https://web.telegram.org/k/")
        repeat(10) { if (call("window.__ag.tgState()") != "loading") return@repeat; delay(1500) }
        if (call("window.__ag.tgState()") != "login") return true
        if (!human("Войдите в Telegram Web в этом окне (по номеру телефона — код придёт в приложение Telegram), затем нажмите «Готово»")) return false
        return call("window.__ag.tgState()") != "login"
    }

    /**
     * Открыть чат, проверить черновик или подготовить текст. Отправка доступна только при sendNow.
     * Резервируем получателя перед отправкой, когда известен постоянный идентификатор Telegram.
     */
    suspend fun tgPrepare(
        handle: String, text: String, withFiles: Boolean, marker: String, sendNow: Boolean, verifyOnly: Boolean,
        reserve: (peer: String, alreadyMessaged: Boolean) -> Boolean,
    ): TgResult {
        status("Telegram: открываю чат @$handle")
        // Переход по одному hash оставляет предыдущий чат видимым, пока Telegram ищет новый.
        load("about:blank")
        if (currentUrl() != "about:blank") return TgResult.FAILED
        load("https://web.telegram.org/k/#@$handle")
        var peer = ""
        for (attempt in 1..12) {
            when (call("window.__ag.tgState()")) {
                "login" -> return TgResult.NO_LOGIN
                "blocked" -> return TgResult.BLOCKED
            }
            peer = call("window.__ag.tgPeerFor(${q(handle)})")
            if (peer.toLongOrNull() != null) break
            delay(1500)
        }
        val peerId = peer.toLongOrNull() ?: return TgResult.FAILED
        if (peerId <= 0) return TgResult.BLOCKED
        delay(1500) // история чата догружается
        if (call("window.__ag.tgPeerFor(${q(handle)})") != peer) return TgResult.FAILED
        val already = call("window.__ag.tgWasMessaged()") == "true"
        val args = "${q(text)}, ${q(peer)}"
        suspend fun draft() = call("window.__ag.tgDraft($args, false)")
        suspend fun sent() = call("window.__ag.tgSent(${q(marker)}, ${q(peer)})") == "true"
        if (verifyOnly) {
            // Свежая загрузка чата. Повторная проверка никогда ничего не вводит.
            repeat(6) {
                if (sent()) return TgResult.SENT
                if (draft() == "match") return TgResult.DRAFT
                delay(700)
            }
            return TgResult.UNCONFIRMED
        }
        if (already) {
            reserve(peer, true)
            return TgResult.ALREADY
        }
        val existing = draft()
        if (existing == "occupied") return TgResult.OCCUPIED
        if (existing !in setOf("match", "empty")) return TgResult.FAILED
        if (!reserve(peer, false)) return TgResult.ALREADY
        if (existing == "match") return TgResult.DRAFT

        suspend fun reopen(): TgResult {
            status("Telegram: проверяю сохранение у @$handle")
            load("about:blank")
            if (currentUrl() != "about:blank") return TgResult.UNCONFIRMED
            load("https://web.telegram.org/k/#@$handle")
            repeat(16) {
                if (call("window.__ag.tgPeerFor(${q(handle)})") == peer) {
                    if (sent()) return TgResult.SENT
                    if (draft() == "match") return TgResult.DRAFT
                }
                delay(800)
            }
            return TgResult.UNCONFIRMED
        }
        if (!sendNow) {
            status("Telegram: готовлю черновик для @$handle")
            when (call("window.__ag.tgDraft($args, true)")) {
                "occupied" -> return TgResult.OCCUPIED
                "missing" -> return TgResult.FAILED
            }
            delay(5000) // дать Telegram Web сохранить текст до выхода из чата
            return reopen()
        }
        suspend fun confirmSent(): TgResult {
            repeat(15) {
                delay(1500)
                if (sent()) return TgResult.SENT
            }
            return reopen()
        }
        if (withFiles) {
            status("Telegram: прикрепляю резюме для @$handle")
            if (call("window.__ag.tgAttach()") == "ok") {
                delay(1200)
                call("window.__ag.tgPickDocument()")
                var ready = false
                for (i in 0 until 10) { delay(1000); if (call("window.__ag.tgPopupReady()") == "true") { ready = true; break } }
                if (ready) {
                    return if (call("window.__ag.tgPopupSend(${q(text)}, ${q(peer)})") == "ok") confirmSent() else TgResult.FAILED
                }
                RunLog.add(ctx, "  Telegram: окно с файлами не открылось — отправляю текст без вложений")
                rawJs("document.dispatchEvent(new KeyboardEvent('keydown', {key: 'Escape', bubbles: true}))")
                delay(800)
            } else RunLog.add(ctx, "  Telegram: кнопка-скрепка не найдена — отправляю текст без вложений")
        }
        status("Telegram: отправляю сообщение @$handle")
        return if (call("window.__ag.tgSendText(${q(text)}, ${q(peer)})") == "ok") confirmSent() else TgResult.FAILED
    }

    // ---------- Общий агент сайтов ----------
    data class SiteLink(val id: String, val url: String, val title: String, val applied: Boolean)

    private fun idOf(url: String) = Integer.toHexString(url.substringBefore("?").substringBefore("#").trimEnd('/').hashCode())

    /** Страница выдачи сайта → ссылки на вакансии. Шаблон не сработал — ссылки выбирает нейросеть. null — не открылась. */
    suspend fun siteSearch(def: SiteDef, query: String, page: Int, llm: Llm): List<SiteLink>? {
        status("${def.name}: ${if (query.isBlank()) "лента вакансий" else "ищу «${query.take(40)}»"}, стр. ${page + 1}")
        val url = def.search(query, page)
        if (SearchQueries.tooLong(url)) throw SearchTooLong(false)
        suspend fun openSearch(): Boolean {
            if (!open(url)) return false
            if (sjPage.code(currentUrl()) == 414 || call("window.__ag.searchTooLong()") == "true") throw SearchTooLong(true)
            return true
        }
        if (!openSearch()) return null
        if (def.key == "superjob" && sjState() == "auth") {
            if (!employerLogin("") || !openSearch() || sjState() == "auth") return null
        }
        repeat(4) { call("window.__ag.scroll('down')"); delay(1000) }
        val arr = try { JSONArray(call("window.__ag.siteLinks(${q(def.link.pattern)})")) } catch (_: Exception) { JSONArray() }
        val found = (0 until arr.length()).map { arr.getJSONObject(it) }.map {
            val url = it.optString("url")
            SiteLink(it.optString("id").ifBlank { idOf(url) }, url, it.optString("title"), it.optBoolean("applied"))
        }
        if (def.key == "superjob" || def.key == "geekjob" || def.strict) return found.filter { it.id.isNotBlank() && def.accepts(it.url, it.id) }
        if (found.isNotEmpty()) return found
        return pickLinksWithLlm(llm, def)
    }

    data class SiteJob(val title: String, val employer: String, val description: String)

    suspend fun siteJob(def: SiteDef, link: SiteLink): SiteJob? {
        if (!def.strict && def.key != "superjob") return SiteJob(link.title.ifBlank { pageTitle() }.take(150), "", call("window.__ag.bodyText()"))
        repeat(4) {
            if (!def.accepts(currentUrl(), link.id)) return null
            val raw = call("window.__ag.siteJob(${q(def.key)}, ${q(def.link.pattern)}, ${q(link.id)})")
            val data = try { JSONObject(raw) } catch (_: org.json.JSONException) { null }
            if (def.key == "superjob" && data != null && data.optString("title").isBlank()) data.put("title", link.title)
            if (data != null && data.optString("title").isNotBlank() && data.optString("description").isNotBlank()) {
                return SiteJob(data.getString("title"), data.optString("company"), data.getString("description"))
            }
            delay(650)
        }
        return null
    }

    private suspend fun pickLinksWithLlm(llm: Llm, def: SiteDef): List<SiteLink> {
        val all = try { JSONArray(call("window.__ag.allLinks()")) } catch (_: Exception) { JSONArray() }
        if (all.length() == 0) return emptyList()
        val items = (0 until all.length()).map { all.getJSONObject(it) }
        val listing = items.mapIndexed { i, o -> "$i. ${o.optString("title")} — ${o.optString("url").take(140)}" }.joinToString("\n")
        val sys = "Перед тобой ссылки со страницы поиска вакансий сайта ${def.name}. Выбери только ссылки, которые ведут на " +
            "страницу ОДНОЙ конкретной вакансии (не категории, не компании, не страницы поиска/пагинации, не статьи и не вход). " +
            "Ответ — JSON: {\"links\": [номера]}"
        return try {
            val o = withContext(Dispatchers.IO) { llm.completeJson(sys, listing, 600, Task.LINKS) }
            val idx = o.optJSONArray("links") ?: JSONArray()
            (0 until idx.length()).mapNotNull { items.getOrNull(idx.optInt(it, -1)) }.map {
                val url = it.optString("url")
                SiteLink(idOf(url), url, it.optString("title"), false)
            }.also { RunLog.add(ctx, "${def.name}: шаблон ссылок не сработал — нейросеть нашла вакансий: ${it.size}") }
        } catch (e: StopSessionException) { throw e } catch (_: Exception) { emptyList() }
    }

    suspend fun pageApplied(): Boolean = call("window.__ag.pageApplied()") == "true"
    suspend fun pageTitle(): String = withContext(Dispatchers.Main) { web.title.orEmpty() }
}
