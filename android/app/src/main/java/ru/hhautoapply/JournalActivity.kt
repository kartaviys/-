package ru.hhautoapply

import android.app.AlertDialog
import android.app.DatePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class JournalActivity : ComponentActivity() {
    private val pageSize = 100
    private val statuses = linkedMapOf(
        "Все статусы" to emptyList(),
        "Отправленные" to listOf("applied"),
        "Проверить отправку" to listOf("needs_review"),
        "Пробные" to listOf("dry_run"),
        "Ждут анкету" to listOf("needs_browser"),
        "Пропущенные и ошибки" to listOf("manual", "skipped", "failed"),
        "Сохранённые ODS" to listOf("saved"),
    )
    private val hhChannels = listOf("api", "hh_site", "hh_test", "external", "earlier", "filter")
    private var from: LocalDate? = null
    private var to: LocalDate? = null
    private var selectedStatus = statuses.keys.first()
    private var selectedSource: String? = null
    private var page = 0
    private var channels: List<String> = emptyList()
    private var entries: List<Application> = emptyList()
    private var loading: Job? = null

    private lateinit var period: Button
    private lateinit var status: Button
    private lateinit var source: Button
    private lateinit var previous: Button
    private lateinit var next: Button
    private lateinit var summary: TextView
    private lateinit var list: ListView
    private val dateLabel = DateTimeFormatter.ofPattern("dd.MM.uuuu")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        from = savedInstanceState?.getString("from")?.let(LocalDate::parse)
        to = savedInstanceState?.getString("to")?.let(LocalDate::parse)
        selectedStatus = savedInstanceState?.getString("status")?.takeIf { it in statuses } ?: statuses.keys.first()
        selectedSource = savedInstanceState?.getString("source")
        page = savedInstanceState?.getInt("page") ?: 0

        val box = vbox()
        period = button("") { choosePeriod() }
        status = button("") { choose("Статус", statuses.keys.toList()) { selectedStatus = statuses.keys.elementAt(it); resetPage() } }
        source = button("") { chooseSource() }
        summary = label("", 13f)
        list = ListView(this).apply {
            setOnItemClickListener { _, _, pos, _ -> entries.getOrNull(pos)?.let { showApplicationDetails(it) } }
        }
        previous = button("Назад") { page--; refresh() }
        next = button("Дальше") { page++; refresh() }
        box.addView(period)
        box.addView(row(status, source))
        box.addView(summary)
        box.addView(list, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        box.addView(row(previous, next))
        setContentView(box)
        refresh()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("from", from?.toString())
        outState.putString("to", to?.toString())
        outState.putString("status", selectedStatus)
        outState.putString("source", selectedSource)
        outState.putInt("page", page)
    }

    private fun choose(title: String, options: List<String>, selected: (Int) -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setItems(options.toTypedArray()) { _, index -> selected(index) }.show()
    }

    private fun choosePeriod() {
        choose("Период", listOf("За всё время", "Сегодня", "Вчера", "Последние 7 дней", "Последние 30 дней", "Выбрать даты")) {
            val today = LocalDate.now()
            when (it) {
                0 -> setPeriod(null, null)
                1 -> setPeriod(today, today)
                2 -> setPeriod(today.minusDays(1), today.minusDays(1))
                3 -> setPeriod(today.minusDays(6), today)
                4 -> setPeriod(today.minusDays(29), today)
                5 -> pickDate("Начало периода", from ?: today, null, today) { start ->
                    pickDate("Конец периода", to?.coerceAtLeast(start) ?: start, start, today) { end -> setPeriod(start, end) }
                }
            }
        }
    }

    private fun pickDate(title: String, initial: LocalDate, min: LocalDate?, max: LocalDate, selected: (LocalDate) -> Unit) {
        val day = initial.coerceAtMost(max)
        val zone = ZoneId.systemDefault()
        DatePickerDialog(this, { _, y, m, d -> selected(LocalDate.of(y, m + 1, d)) }, day.year, day.monthValue - 1, day.dayOfMonth)
            .apply {
                setTitle(title)
                datePicker.maxDate = max.atStartOfDay(zone).toInstant().toEpochMilli()
                if (min != null) datePicker.minDate = min.atStartOfDay(zone).toInstant().toEpochMilli()
            }.show()
    }

    private fun setPeriod(start: LocalDate?, end: LocalDate?) {
        from = start
        to = end
        resetPage()
    }

    private fun chooseSource() {
        val keys = listOf(null, "hh") + channels.filterNot { it in hhChannels }
        choose("Источник", keys.map(::sourceLabel)) { selectedSource = keys[it]; resetPage() }
    }

    private fun sourceLabel(key: String?): String =
        when (key) { null -> "Все источники"; "hh" -> "hh.ru"; else -> applicationSource(key) }

    private fun resetPage() {
        page = 0
        refresh()
    }

    private fun refresh() {
        loading?.cancel()
        val start = from
        val end = to
        period.text = when {
            start == null || end == null -> "За всё время"
            start == end -> start.format(dateLabel)
            else -> "${start.format(dateLabel)} – ${end.format(dateLabel)}"
        }
        status.text = selectedStatus
        source.text = sourceLabel(selectedSource)
        previous.isEnabled = false
        next.isEnabled = false
        summary.text = "Загружаю журнал…"
        val sourceFilter = when (val key = selectedSource) { null -> emptyList(); "hh" -> hhChannels; else -> listOf(key) }
        val filter = JournalFilter(start?.toString(), end?.plusDays(1)?.toString(), statuses.getValue(selectedStatus), sourceFilter)
        val offset = page * pageSize
        loading = lifecycleScope.launch {
            val (result, availableSources) = withContext(Dispatchers.IO) {
                Db(this@JournalActivity).use { db -> db.journal(filter, pageSize, offset) to db.journalChannels() }
            }
            channels = availableSources
            entries = result.entries
            list.adapter = ArrayAdapter(this@JournalActivity, android.R.layout.simple_list_item_1, entries.map { entry ->
                val title = listOf(entry.title, entry.employer).filter(String::isNotBlank).joinToString(" — ")
                val detail = if (entry.status in setOf("skipped","needs_review") && entry.note.isNotBlank())
                    "\n" + entry.note.take(180) else ""
                "$title\n${entry.statusLabel()} · ${applicationSource(entry.channel)}$detail\n${entry.createdAt}"
            })
            summary.text = if (result.total == 0) "Записей по этим фильтрам нет"
                else "Записи ${offset + 1}–${offset + entries.size} из ${result.total}"
            previous.isEnabled = page > 0
            next.isEnabled = offset + entries.size < result.total
        }
    }
}

private fun applicationSource(channel: String): String =
    Db.CHANNEL_RU[channel] ?: Sites.byKey(channel)?.name ?: Sources.byKey(channel)?.name ?: channel

private fun Application.statusLabel(): String =
    if (status == "applied" && (channel == "earlier" || note in setOf("откликались ранее", "уже откликались"))) "Откликались ранее"
    else if (channel == "ods" && status == "saved") OdsOutreach.journalStatus(this) ?: "Сохранено"
    else Db.STATUS_RU[status] ?: status

fun Context.showApplicationDetails(entry: Application) {
    val box = vbox()
    box.addView(label(buildString {
        if (entry.employer.isNotBlank()) appendLine("Компания: ${entry.employer}")
        if (entry.createdAt.isNotBlank()) appendLine("Дата и время: ${entry.createdAt}")
        appendLine("Статус: ${entry.statusLabel()}")
        appendLine("Источник: ${applicationSource(entry.channel)}")
        val lang = when (entry.language) { "ru" -> "русский"; "en" -> "английский"; else -> entry.language }
        if (lang.isNotBlank()) appendLine("Язык письма: $lang")
        if (entry.url.isNotBlank()) appendLine("Вакансия: ${entry.url}")
        if (entry.note.isNotBlank()) appendLine("Подробности: ${entry.note.removePrefix("контакты: ")}")
    }.trimEnd()).apply { setTextIsSelectable(true) })
    if (entry.formUrl.isNotBlank() && entry.formUrl != entry.url) {
        box.addView(button(if (entry.channel == "ods") "Написать HR" else "Открыть анкету") { openJournalLink(entry.formUrl) })
    }
    if (entry.letter.isNotBlank()) {
        box.addView(header(if (entry.channel == "ods") "Контакты и описание" else "Сопроводительное письмо"))
        box.addView(label(entry.letter).apply { setTextIsSelectable(true) })
    }
    val dialog = AlertDialog.Builder(this).setTitle(entry.title)
        .setView(ScrollView(this).apply { addView(box) })
        .setNegativeButton("Закрыть", null)
    if (entry.url.isNotBlank()) dialog.setPositiveButton("Открыть вакансию") { _, _ -> openJournalLink(entry.url) }
    if (entry.letter.isNotBlank()) dialog.setNeutralButton(if (entry.channel == "ods") "Копировать описание" else "Копировать письмо") { _, _ ->
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("letter", entry.letter))
        Toast.makeText(this, "Скопировано", Toast.LENGTH_SHORT).show()
    }
    dialog.show()
}

fun Context.openJournalLink(url: String) {
    try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: android.content.ActivityNotFoundException) {
        Toast.makeText(this, "Не удалось открыть ссылку", Toast.LENGTH_SHORT).show()
    }
}
