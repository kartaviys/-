package ru.hhautoapply

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.webkit.CookieManager
import java.net.URI
import java.time.LocalDate

/** В списке только домен и исходная вакансия. Авторизация остаётся в общем профиле WebView. */
object EmployerSites {
    fun host(url: String): String? = runCatching {
        val uri = URI(url)
        uri.host?.lowercase()?.takeIf { uri.scheme == "https" && uri.userInfo == null && uri.port in listOf(-1,443) &&
            it.contains('.') && it.last().isLetter() && it.matches(Regex("[a-z0-9.-]+")) }
    }.getOrNull()

    fun superJob(host: String) = host == "superjob.ru" || host.endsWith(".superjob.ru")
    internal fun isFormDestination(origin: String, url: String): Boolean {
        val source = Sites.byKey("superjob")!!.link
        if (!source.matches(origin) || host(url) == null || url.contains('\\')) return false
        // Не принимаем соседнюю вакансию или ту же карточку с другой меткой.
        return !source.matches(url)
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("employer-sites", Context.MODE_PRIVATE)
    fun remember(ctx: Context, host: String, job: String, login: String? = null) {
        val db = prefs(ctx)
        val last = db.getString(host, null)
        val state = login ?: last?.substringBefore('|') ?: "Посещён"
        val link = job.substringBefore('?').substringBefore('#').takeIf { Sites.byKey("superjob")!!.link.containsMatchIn(it) } ?: last?.substringAfterLast('|').orEmpty()
        db.edit().putString(host, "$state|${LocalDate.now()}|$link").apply()
        if (login != null) CookieManager.getInstance().flush()
    }
    fun show(ctx: Context) {
        val entries = prefs(ctx).all.entries.sortedBy { it.key }
        val dialog = AlertDialog.Builder(ctx).setTitle("Сайты из SuperJob")
        if (entries.isEmpty()) dialog.setMessage("Здесь появятся сайты работодателей, на которые ведут отклики. По запросу пройдите регистрацию в окне агента.")
        else dialog.setItems(entries.map { "${it.key}\n${it.value.toString().substringBeforeLast('|').replace("|", " · ")}" }.toTypedArray()) { _, i ->
            val host = entries[i].key
            val job = entries[i].value.toString().substringAfterLast('|')
            val options = AlertDialog.Builder(ctx).setTitle(host)
                .setMessage("Вход сохраняется в браузере приложения, пока действует сессия сайта. Пароли в список не записываются.")
                .setPositiveButton("Открыть сайт") { _, _ ->
                    ctx.startActivity(Intent(ctx, WebActivity::class.java).putExtra(WebActivity.EXTRA_MODE, WebActivity.MODE_LOGIN)
                        .putExtra(WebActivity.EXTRA_SOURCE,host).putExtra(WebActivity.EXTRA_URL,"https://$host/"))
                }
            if (job.isNotEmpty()) options.setNeutralButton("Вакансия") { _, _ ->
                ctx.startActivity(Intent(ctx, WebActivity::class.java).putExtra(WebActivity.EXTRA_MODE, WebActivity.MODE_ASSIST)
                    .putExtra(WebActivity.EXTRA_SOURCE,"superjob").putExtra(WebActivity.EXTRA_URL,job))
            }
            options.show()
        }
        dialog.setNegativeButton("Закрыть", null).show()
    }
}
