package ru.hhautoapply

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Пульт агента (hh или LinkedIn — EXTRA_TARGET). Сам агент работает в фоне (AgentEngine внутри фоновой задачи),
 * экран можно выключить. Здесь: что искать (редактируемый список), лимит, старт/стоп, помощь с капчей/входом.
 * EXTRA_URL — режим одного отклика: откройте вакансию в окне и нажмите «Старт».
 */
class AgentActivity : ComponentActivity() {
    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_SOURCE = "source"
        const val EXTRA_AUTOSTART = "autostart"
        const val EXTRA_TARGET = "target"   // "hh" (по умолчанию) или "linkedin"
    }

    private lateinit var info: TextView
    private lateinit var promptView: TextView
    private lateinit var startBtn: Button
    private lateinit var doneBtn: Button
    private lateinit var skipBtn: Button
    private lateinit var limitField: EditText
    private lateinit var queriesField: EditText
    private lateinit var webBox: FrameLayout
    private var queriesBox: LinearLayout? = null
    private var toggleQueries: Button? = null
    private var sendOds: android.widget.CheckBox? = null
    private lateinit var mailTools: LinearLayout
    private val toggleLabel get() = if (isTg) "✏️ Сообщение и лимит" else "✏️ Что искать и лимит"
    private var confirmDialog: AlertDialog? = null

    private val single get() = intent.getStringExtra(EXTRA_URL) != null
    private val target get() = intent.getStringExtra(EXTRA_TARGET) ?: "hh"
    private val site get() = Sites.byKey(target)
    private val limitKey get() = when (target) { "linkedin" -> "linkedin_limit"; "habr" -> "habr_limit"; "hh" -> "agent_limit"; else -> "limit_$target" }
    private val queriesKey get() = when (target) { "linkedin" -> "linkedin_queries"; "habr" -> "habr_queries"; "hh" -> "queries"; "ods_tg" -> "ods_tg_template"; else -> "q_$target" }
    private val isTg get() = target == "ods_tg"
    private val agentName get() = agentTitle(target)
    private fun agentTitle(t: String) = when (t) { "linkedin" -> "LinkedIn"; "habr" -> "Хабр Карьера"; "ods_tg" -> "ODS → HR"; "ods_scan" -> "ODS · без отправки"; "hh", "", "single" -> "hh"; else -> Sites.byKey(t)?.name ?: t }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.migrate(this)
        buildUi()
    }

    /** Окно могли открыть заново с другим агентом (hh ↔ LinkedIn) — пересобираем под новый intent. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        AgentEngine.detach()
        recreate()
    }

    private fun buildUi() {
        title = if (single) "Агент: одна вакансия" else "Агент $agentName"

        // Текст сверху сворачивается по нажатию: свёрнуто — 2 строки, чтобы окно сайта было видно
        info = label("", 13f).apply { setPadding(dp(8), dp(4), dp(8), dp(2)); setOnClickListener { toggleText() } }
        promptView = label("", 14f).apply { setPadding(dp(8), dp(2), dp(8), dp(2)); setOnClickListener { toggleText() } }
        applyCollapse()
        limitField = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(site?.let { Sites.limit(this@AgentActivity, it).toString() } ?: Prefs.get(this@AgentActivity, limitKey))
        }
        queriesField = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3; maxLines = if (target == "ods_tg") 8 else 6
            setText(when {
                isTg -> Prefs.get(this@AgentActivity, queriesKey)
                else -> (site?.let { Sites.queries(this@AgentActivity, it) }
                    ?: Prefs.searchQueries(this@AgentActivity, queriesKey)).joinToString("\n")
            })
            textSize = 14f
        }
        startBtn = button("Старт") { toggle() }
        doneBtn = button("Готово") { AgentEngine.answer(true) }.apply { isEnabled = false }
        skipBtn = button("Пропустить") { AgentEngine.answer(false) }.apply { isEnabled = false }
        webBox = FrameLayout(this)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(info)
        root.addView(promptView)
        if (target == "ods_scan") {
            root.addView(label("По кнопке «Старт» агент откроет вакансии на ods.ai и сохранит контакты. Сообщения не отправляются.", 13f))
        } else if (!single) {
            // Что искать — прямо здесь, можно редактировать перед стартом
            val queriesBox = vbox(0).apply { setPadding(dp(8), 0, dp(8), 0) }
            this.queriesBox = queriesBox
            val s0 = site
            if (s0 != null && s0.noQuery) {
                queriesBox.addView(label("Агент читает ленту вакансий и отбирает подходящие по фильтрам названий и оценке нейросети.", 12f))
            } else if (isTg) {
                queriesBox.addView(label("Сообщение HR. Подставится: {title} — вакансия, {url} — ссылка, {company}, {name} — ваше имя. " +
                    "Один черновик на HR. В Telegram сохраняется текст, PDF прикрепите при отправке. В Яндекс Почте агент попробует приложить PDF.", 12f))
                sendOds = android.widget.CheckBox(this).apply {
                    text = "Отправлять сразу вместо сохранения черновиков"
                    setOnCheckedChangeListener { _, _ -> refreshStartButton() }
                }
                queriesBox.addView(sendOds)
                queriesBox.addView(queriesField)
            } else {
                queriesBox.addView(label("Что искать на $agentName — разделяйте должности запятыми, точкой с запятой или новой строкой.", 12f))
                queriesBox.addView(queriesField)
            }
            if (s0 != null && !s0.verified) queriesBox.addView(label("⚠️ Формат этого сайта не проверен заранее: если агент не найдёт ссылки на вакансии по шаблону, их выберет нейросеть.", 11f))
            if (s0 != null && s0.note.isNotBlank()) queriesBox.addView(label("ℹ️ ${s0.note}", 11f))
            queriesBox.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(label(if (isTg) "Получателей за запуск:" else "Лимит откликов за сессию:", 13f))
                addView(limitField, LinearLayout.LayoutParams(dp(90), LinearLayout.LayoutParams.WRAP_CONTENT))
            })
            val toggleQueries = button("$toggleLabel (скрыть)") {}
            this.toggleQueries = toggleQueries
            toggleQueries.setOnClickListener {
                val show = queriesBox.visibility != View.VISIBLE
                queriesBox.visibility = if (show) View.VISIBLE else View.GONE
                toggleQueries.text = if (show) "$toggleLabel (скрыть)" else "$toggleLabel (показать)"
            }
            root.addView(toggleQueries)
            root.addView(queriesBox)
        } else {
            root.addView(label("Откройте вакансию в окне ниже и нажмите «Старт» — агент откликнется на неё.", 13f)
                .apply { setPadding(dp(8), 0, dp(8), 0) })
        }
        mailTools = LinearLayout(this).apply { visibility = View.GONE }
        root.addView(mailTools)
        root.addView(webBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(row(startBtn, doneBtn, skipBtn))
        root.addView(label("Работает в фоне — экран можно выключить. Нужна помощь (капча, вход) — придёт уведомление.", 11f)
            .apply { setPadding(dp(8), 0, dp(8), dp(4)) })
        setContentView(root)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    AgentEngine.status.collect {
                        // мониторинг скорости: последний и средний отклик сегодня по этому ресурсу
                        val ch = when (target) { "hh" -> "hh_site"; "habr" -> "habr_agent"; "linkedin" -> "linkedin_agent"; else -> target }
                        val t = Timing.shortLine(this@AgentActivity, ch)
                        info.text = if (t.isBlank()) it else "$it\n$t"
                    }
                }
                launch { AgentEngine.running.collect { refreshStartButton(); if (it) collapseQueries() } }
                launch { AgentEngine.target.collect { refreshStartButton() } }
                launch { AgentEngine.prompt.collect { showPrompt(it) } }
            }
        }

        lifecycleScope.launch {
            val w = AgentEngine.ensureWeb(this@AgentActivity)
            AgentEngine.attach(webBox)
            intent.getStringExtra(EXTRA_URL)?.let { if (!AgentEngine.running.value) w.loadUrl(it) }
            if (intent.getBooleanExtra(EXTRA_AUTOSTART, false) && !AgentEngine.running.value) start()
        }
    }

    override fun onStart() {
        super.onStart()
        if (AgentEngine.web != null && ::webBox.isInitialized) AgentEngine.attach(webBox)
    }

    override fun onStop() {
        super.onStop()
        saveFields()
        AgentEngine.detach() // браузер остаётся жить в фоне
        android.webkit.CookieManager.getInstance().flush()
    }

    /** Свернуть «Что искать», чтобы браузер (капча, вход) был на весь экран. */
    private fun collapseQueries() {
        val box = queriesBox ?: return
        if (box.visibility == View.VISIBLE) {
            saveFields()
            box.visibility = View.GONE
            toggleQueries?.text = "$toggleLabel (показать)"
        }
    }

    /** Чей агент сейчас работает: этот — «Стоп», другой — подсказка. */
    private fun refreshStartButton() {
        val running = AgentEngine.running.value
        val other = AgentEngine.target.value
        val mine = other == target || (single && other == "single")
        startBtn.text = when {
            running && mine -> "Стоп"
            running -> "Остановить ${agentTitle(other)} и запустить $agentName"
            isTg -> if (sendOds?.isChecked == true) "Начать отправку" else "Создать черновики"
            else -> "Старт"
        }
    }

    private fun saveFields() {
        if (single || target == "ods_scan" || !::queriesField.isInitialized) return
        limitField.text.toString().trim().toIntOrNull()?.let { Prefs.set(this, limitKey, it.toString()) }
        if (site?.noQuery == true) return
        if (isTg) { queriesField.text.toString().trim().takeIf { it.isNotEmpty() }?.let { Prefs.set(this, queriesKey, it) }; return } // шаблон — как есть, с пустыми строками
        val q = SearchQueries.parse(queriesField.text.toString())
        if (q.isNotEmpty()) Prefs.set(this, queriesKey, q.joinToString("\n"))
    }

    private fun toggle() {
        val running = AgentEngine.running.value
        val mine = AgentEngine.target.value == target || (single && AgentEngine.target.value == "single")
        when {
            running && mine -> { RunWorker.stopAgent(this); RunWorker.stop(this); info.text = "Останавливаю…" }
            running -> switchAgent()
            else -> start()
        }
    }

    /** Работает другой агент: останавливаем его и запускаем этот. */
    private fun switchAgent() {
        info.text = "Останавливаю другого агента…"
        RunWorker.stopAgent(this)
        RunWorker.stop(this)
        lifecycleScope.launch {
            repeat(40) {
                if (!AgentEngine.running.value) { start(); return@launch }
                delay(500)
            }
            Toast.makeText(this@AgentActivity, "Другой агент ещё останавливается — нажмите «Старт» через несколько секунд", Toast.LENGTH_LONG).show()
        }
    }

    private fun start() {
        if (!single && !isTg && target != "ods_scan" && site?.noQuery != true) {
            val jobs = SearchQueries.parse(queriesField.text.toString())
            if (jobs.isEmpty()) {
                Toast.makeText(this, "Укажите хотя бы одну должность", Toast.LENGTH_SHORT).show()
                return
            }
            queriesField.setText(jobs.joinToString("\n"))
        }
        saveFields()
        if (!single) RunLog.clear(this)
        val source = if (isTg) {
            val send = sendOds?.isChecked == true
            sendOds?.isChecked = false
            if (send) "ods_send" else ""
        } else intent.getStringExtra(EXTRA_SOURCE).orEmpty()
        RunWorker.startAgent(this, single, source, if (single) "hh" else target)
        info.text = "Запускаю агента $agentName…"
    }

    private var textCollapsed = true

    private fun applyCollapse() {
        for (v in listOf(info, promptView)) {
            v.maxLines = if (textCollapsed) 2 else Int.MAX_VALUE
            v.ellipsize = if (textCollapsed) android.text.TextUtils.TruncateAt.END else null
        }
    }

    private fun toggleText() { textCollapsed = !textCollapsed; applyCollapse() }

    private fun showPrompt(p: AgentEngine.Prompt?) {
        confirmDialog?.dismiss(); confirmDialog = null
        mailTools.removeAllViews()
        mailTools.visibility = View.GONE
        applyCollapse()
        doneBtn.text = "Готово"
        skipBtn.text = "Пропустить"
        when (p) {
            null -> { promptView.text = ""; doneBtn.isEnabled = false; skipBtn.isEnabled = false }
            is AgentEngine.Prompt.Human -> {
                collapseQueries()
                // коротко: что сделать — первой строкой; подробности — по нажатию (▾)
                promptView.text = "✋ ${p.reason}\nНажмите «Готово» для продолжения или «Пропустить»."
                doneBtn.isEnabled = true; skipBtn.isEnabled = true
            }
            is AgentEngine.Prompt.Mail -> {
                collapseQueries()
                promptView.maxLines = 5
                mailTools.visibility = View.VISIBLE
                doneBtn.isEnabled = true
                skipBtn.isEnabled = true
                doneBtn.text = "Проверить"
                if (p.recover) {
                    promptView.text = "Нет подтверждения для ${p.address}. Если письма нет в черновиках и отправленных, создайте его заново. Если есть, откройте черновик и нажмите «Проверить»."
                    mailTools.addView(button("Создать черновик без отправки") {
                        if (AgentEngine.prompt.value === p) {
                            p.create = true
                            AgentEngine.answer(true)
                        }
                    })
                    return
                }
                promptView.text = "${p.reason}. Для ${p.address} · ${p.subject}. Кнопки ниже копируют поля."
                fun copy(label: String, value: String) = button(label) {
                    getSystemService(android.content.ClipboardManager::class.java)
                        .setPrimaryClip(android.content.ClipData.newPlainText(label, value))
                    Toast.makeText(this, "Скопировано", Toast.LENGTH_SHORT).show()
                }
                mailTools.addView(row(copy("Адрес", p.address), copy("Тема", p.subject), copy("Текст", p.body)))
            }
            is AgentEngine.Prompt.Confirm -> {
                promptView.text = "❓ ${p.question}"
                confirmDialog = AlertDialog.Builder(this).setTitle("Подтверждение").setMessage(p.question)
                    .setPositiveButton(p.positive) { _, _ -> AgentEngine.answer(true) }
                    .setNegativeButton("Пропустить") { _, _ -> AgentEngine.answer(false) }
                    .setCancelable(false)
                    .show()
            }
        }
    }
}
