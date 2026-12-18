package ru.hhautoapply

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.ScrollView
import androidx.activity.ComponentActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Только этапы и технические результаты. Не копируем RunLog, тексты полей, ответы модели или адреса страниц. */
object DailyLog {
    private val clock = DateTimeFormatter.ofPattern("HH:mm:ss")
    private fun folder(ctx: Context) = File(ctx.filesDir, "diagnostics").apply { mkdirs() }
    private fun file(ctx: Context, day: LocalDate) = File(folder(ctx), "agents-$day.txt")
    private var lastCleanup: LocalDate? = null

    @Synchronized fun event(ctx: Context, agent: String, stage: String) {
        val now = LocalDateTime.now()
        val day = now.toLocalDate()
        try {
            if (lastCleanup != day) {
                folder(ctx).listFiles()?.filter { it.name.matches(Regex("agents-\\d{4}-\\d{2}-\\d{2}\\.txt")) &&
                    it.name < "agents-${day.minusDays(13)}.txt" }?.forEach { it.delete() }
                lastCleanup = day
            }
            file(ctx, day).appendText("[${clock.format(now)}] $agent · ${stage.replace('\n',' ').take(240)}\n")
        } catch (_: java.io.IOException) { /* нехватка места не прерывает работу агента */ }
    }

    @Synchronized fun read(ctx: Context, day: LocalDate) = file(ctx, day).takeIf { it.isFile }?.readText().orEmpty()
}

class DailyLogActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dates = (0L..13L).map { LocalDate.now().minusDays(it) }
        val labels = dates.map { it.format(DateTimeFormatter.ofPattern("dd.MM.yyyy")) }.toTypedArray()
        var selected = 0
        var report = ""
        val period = button(labels.first()) {}
        val share = button("Поделиться") {}
        val content = label("", 13f).apply { typeface = android.graphics.Typeface.MONOSPACE; setTextIsSelectable(true) }
        val scroll = ScrollView(this).apply { addView(content) }
        fun refresh() {
            val day = dates[selected]
            period.text = labels[selected]
            share.isEnabled = false
            lifecycleScope.launch {
                val text = withContext(Dispatchers.IO) { DailyLog.read(this@DailyLogActivity, day) }
                if (day != dates[selected]) return@launch
                report = "HH Автоотклик · ${packageManager.getPackageInfo(packageName, 0).versionName} · $day\n$text"
                content.text = if (text.isBlank()) "За этот день записей пока нет." else report.takeLast(75000)
                share.isEnabled = text.isNotBlank()
                scroll.post { scroll.fullScroll(android.view.View.FOCUS_DOWN) }
            }
        }
        period.setOnClickListener {
            android.app.AlertDialog.Builder(this).setTitle("Выберите день").setItems(labels) { _, i -> selected = i; refresh() }.show()
        }
        share.setOnClickListener {
            val file = File(filesDir, "diagnostics-share/agents.txt")
            file.parentFile?.mkdirs()
            file.writeText(report)
            val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
            val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(intent, "Поделиться логом за день"))
        }
        setContentView(vbox(10).apply {
            addView(label("Последние 14 дней. В файле — этапы, номера вакансий и ошибки без текстов писем и ответов анкеты.",13f))
            addView(row(period,button("Обновить") { refresh() },share))
            addView(scroll, android.widget.LinearLayout.LayoutParams(-1,0,1f))
        })
        refresh()
    }
}
