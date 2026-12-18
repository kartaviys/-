package ru.hhautoapply

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.activity.ComponentActivity

class AgentsActivity : ComponentActivity() {
    companion object {
        fun intent(ctx: Context, folder: String) =
            Intent(ctx, AgentsActivity::class.java).putExtra("folder", folder)
    }

    private val stats by lazy { Timing.byChannel(this, 7) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val folder = intent.getStringExtra("folder").orEmpty()
        val box = vbox()
        val subfolders = AgentDirectory.groups[folder]
        title = folder.ifBlank { "Все агенты" }
        if (folder.isBlank() || subfolders != null) {
            box.addView(header("Выберите раздел"))
            for (group in subfolders ?: AgentDirectory.groups.keys.toList()) {
                val entries = AgentDirectory.entries(group)
                val name = group.removePrefix("Россия — ").replaceFirstChar { it.uppercase() }
                val tile = vbox(12)
                val summary = if (group == Sites.G_AMERICAS) "США · Канада · Мексика · Бразилия" else
                    entries.take(4).joinToString(" · ") { it.name } +
                        if (entries.size > 4) " и ещё ${entries.size - 4}" else ""
                tile.addView(label("$name  ·  ${entries.size}", 18f).apply {
                    setTextColor(Color.rgb(13, 78, 113))
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                })
                tile.addView(label(summary, 13f))
                style(tile)
                tile.setOnClickListener { startActivity(AgentsActivity.intent(this, group)) }
                tile.isFocusable = true
                box.addView(tile)
            }
        } else {
            box.addView(label("У каждого агента свои запросы и лимит. Одновременно работает один агент.", 13f))
            for (entry in AgentDirectory.entries(folder)) box.addView(card(entry))
        }
        setContentView(ScrollView(this).apply { addView(box) })
    }

    private fun style(tile: LinearLayout) {
        tile.background = GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            setColor(Color.rgb(247, 250, 252))
            setStroke(dp(1), Color.rgb(206, 220, 228))
        }
        tile.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(0, dp(3), 0, dp(6)) }
    }

    private fun card(entry: AgentEntry): LinearLayout {
        val tile = vbox(10)
        style(tile)
        tile.addView(label(entry.name, 17f).apply { setTypeface(typeface, android.graphics.Typeface.BOLD) })
        if (!entry.checked) tile.addView(label("Формат ссылок может потребовать проверки.", 12f))
        if (entry.note.isNotBlank()) tile.addView(label(entry.note, 12f))
        stats[entry.channel]?.let { r ->
            tile.addView(label(if (r.applied > 0) "За 7 дней · ${r.applied} откл. · в среднем ${Timing.dur(r.avgMs)} · " +
                String.format(java.util.Locale.US, "%.1f", r.perHour) + " в час" else "За 7 дней просмотрено ${r.all} вакансий", 12f))
        }
        val login = button(if (entry.login != null) "Войти" else "Открыть сайт") {
            val url = entry.login ?: Sites.byKey(entry.key)?.search?.invoke("data scientist", 0) ?: return@button
            startActivity(Intent(this, WebActivity::class.java)
                .putExtra(WebActivity.EXTRA_MODE, WebActivity.MODE_LOGIN)
                .putExtra(WebActivity.EXTRA_URL, url)
                .putExtra(WebActivity.EXTRA_SOURCE, entry.name))
        }
        val agent = button(if (entry.key == "ods_tg") "Агент ODS" else "Агент") {
            startActivity(Intent(this, AgentActivity::class.java)
                .putExtra(AgentActivity.EXTRA_TARGET, entry.key)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
        }
        tile.addView(row(login, agent))
        if (entry.key == "superjob") tile.addView(button("Сайты работодателей и входы") { EmployerSites.show(this) })
        return tile
    }
}
