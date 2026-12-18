package ru.hhautoapply

import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.activity.ComponentActivity
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Читаем только служебный блок карточки. Ссылки из описания вакансии не являются контактами. */
data class OdsRow(val job: Application, val contacts: List<Pair<String, String>>) {
    val websites = contacts.filter { it.first == "Отклик" }
    val search = (listOf(job.title, job.employer, job.note) + contacts.map { it.second }).joinToString(" ").lowercase()

    companion object {
        fun parse(job: Application): OdsRow {
            val block = job.letter.takeIf { it.startsWith("📇 Контакты HR:\n") }?.substringBefore("\n\n").orEmpty()
            val contacts = block.lines().drop(1).flatMap { line ->
                val key = line.substringBefore(": ")
                line.substringAfter(": ", "").split(", ").mapNotNull { raw ->
                    val url = when (key) {
                        "Отклик", "LinkedIn" -> raw.takeIf { it.startsWith("https://") || it.startsWith("http://") }
                        "Telegram" -> raw.removePrefix("@").takeIf { it.matches(Regex("[a-zA-Z0-9_]{5,32}")) }?.let { "https://t.me/$it" }
                        "Email" -> OdsOutreach.email(raw)?.let { "mailto:$it" }
                        "Телефон" -> raw.takeIf { it.matches(Regex("[+0-9() -]+")) }?.let { "tel:$it" }
                        else -> null
                    }
                    url?.let { key to it }
                }
            }.toMutableList()
            if (contacts.isEmpty() && job.formUrl != job.url && job.formUrl.startsWith("https://") &&
                !job.formUrl.startsWith("https://ods.ai/")) contacts.add("Отклик" to job.formUrl)
            return OdsRow(job, contacts.distinct())
        }
    }
}

class OdsTableActivity : ComponentActivity() {
    private val size = 35
    private var page = 0
    private var filter = 0
    private var rows = emptyList<OdsRow>()
    private val filters = listOf("Все", "Сайты", "Telegram", "Email", "Без контакта", "Проверить")
    private val widths = listOf(180, 168, 194, 146, 220, 170, 112)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Вакансии ODS"
        val layout = vbox(8)
        val search = EditText(this).apply { hint = "Вакансия, компания или контакт"; setSingleLine() }
        val count = label("Загрузка…", 13f)
        val table = vbox(0)
        val scroll = ScrollView(this).apply { addView(table) }
        val prev = button("Назад") {}
        val next = button("Далее") {}
        val kind = button("Все") {}
        fun line(index: Int, item: OdsRow?): LinearLayout {
            val result = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                if (index % 2 == 0) setBackgroundColor(0x11808080)
            }
            fun cell(text: String, onTap: (() -> Unit)? = null) = label(text, 13f).apply {
                setPadding(dp(7), dp(9), dp(7), dp(9))
                gravity = Gravity.CENTER_VERTICAL
                if (item == null) setTypeface(typeface, Typeface.BOLD)
                if (onTap != null) {
                    setTextColor(linkTextColors)
                    paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
                    setOnClickListener { onTap() }
                }
            }
            fun column(view: android.view.View) {
                result.addView(view, LinearLayout.LayoutParams(dp(widths[result.childCount]), LinearLayout.LayoutParams.WRAP_CONTENT))
            }
            if (item == null) {
                listOf("Вакансия", "Статус", "Сайт отклика", "Telegram", "Почта", "Телефон / LinkedIn", "Дата").forEach { column(cell(it)) }
                return result
            }
            val job = item.job
            column(cell(listOf(job.title, job.employer).filter { it.isNotBlank() }.joinToString("\n")) { showApplicationDetails(job) })
            column(cell(OdsOutreach.journalStatus(job) ?: job.note.removePrefix("контакты: ").ifBlank { "Сохранено" }))
            for (keys in listOf(setOf("Отклик"),setOf("Telegram"),setOf("Email"),setOf("Телефон","LinkedIn"))) {
                column(vbox(0).apply {
                    for ((_, url) in item.contacts.filter { it.first in keys }) {
                        val display = url.replaceFirst("https://t.me/", "@").removePrefix("mailto:").removePrefix("tel:").removePrefix("https://")
                        addView(cell(display) { openJournalLink(url) })
                    }
                    if (childCount == 0) addView(cell("—"))
                })
            }
            column(cell(job.createdAt.take(10)))
            return result
        }
        fun render() {
            val query = search.text.toString().trim().lowercase()
            val filtered = rows.filter { r ->
                query in r.search && when (filter) {
                    1 -> r.websites.isNotEmpty()
                    2,3 -> r.contacts.any { it.first == filters[filter] }
                    4 -> r.contacts.isEmpty()
                    5 -> OdsOutreach.needsCheck(r.job)
                    else -> true
                }
            }
            val pages = ((filtered.size + size - 1) / size).coerceAtLeast(1)
            page = page.coerceIn(0, pages - 1)
            count.text = "Вакансий ${filtered.size} из ${rows.size} · стр. ${page+1}/$pages · листайте вправо →"
            prev.isEnabled = page > 0
            next.isEnabled = page + 1 < pages
            table.removeAllViews()
            filtered.drop(page * size).take(size).forEachIndexed { i, r -> table.addView(line(i, r)) }
            scroll.scrollTo(0, 0)
        }
        layout.addView(search)
        layout.addView(row(kind,prev,next))
        layout.addView(count)
        layout.addView(HorizontalScrollView(this).apply {
            addView(vbox(0).apply {
                addView(line(0, null))
                addView(scroll, LinearLayout.LayoutParams(dp(widths.sum()), 0, 1f))
            }, android.view.ViewGroup.LayoutParams(-2,-1))
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(layout)
        search.doAfterTextChanged { page = 0; render() }
        kind.setOnClickListener {
            android.app.AlertDialog.Builder(this).setTitle("Контакты ODS").setItems(filters.toTypedArray()) { _, i ->
                filter = i; page = 0; kind.text = filters[i]; render()
            }.show()
        }
        prev.setOnClickListener { page--; render() }
        next.setOnClickListener { page++; render() }
        lifecycleScope.launch {
            rows = withContext(Dispatchers.IO) {
                Db(this@OdsTableActivity).use { it.list("channel = 'ods' AND status = 'saved'", limit = Int.MAX_VALUE).map(OdsRow::parse) }
            }
            render()
        }
    }
}
