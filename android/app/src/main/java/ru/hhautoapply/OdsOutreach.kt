package ru.hhautoapply

import android.content.Context
import ru.hhautoapply.Db.OdsState
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.util.UUID
import kotlin.coroutines.coroutineContext

object OdsOutreach {
    private const val contactsHeader = "📇 Контакты HR:\n"
    private const val sentNote = "контакты: написали HR "
    private const val duplicateNote = "контакты: этому HR уже писали"
    private const val uncertainNote = "контакты: отправка HR не подтверждена"
    private val telegramPattern = Regex("^(?:https?://(?:www\\.)?(?:t\\.me|telegram\\.me)/|@)?([a-z0-9_]{5,32})/?(?:[?#][^\\s]*)?$", RegexOption.IGNORE_CASE)
    private val emailPattern = Regex("[a-z0-9.!#$%&'*+/=?^_`{|}~-]+@[a-z0-9-]+(?:\\.[a-z0-9-]+)+", RegexOption.IGNORE_CASE)

    private const val draftNote = "контакты: черновик HR"
    private const val draftDuplicate = "$draftNote уже подготовлен"
    private const val pendingNote = "контакты: нет подтверждения отправки или черновика"
    fun journalStatus(v: Application): String? = when {
        v.note == draftDuplicate -> "У этого HR уже есть черновик"
        v.note.startsWith(draftNote) -> "Выполнено · черновик проверен"
        v.note.startsWith(sentNote) -> "Выполнено · отправлено"
        v.note == duplicateNote -> "Уже писали"
        needsCheck(v) -> "Нужно проверить"
        else -> null
    }
    fun needsCheck(v: Application) = v.note == uncertainNote || v.note == pendingNote
    fun isProtected(v: Application) = v.note.startsWith(sentNote) || v.note == duplicateNote ||
        v.note.startsWith(draftNote) || needsCheck(v)

    private fun note(state: OdsState) = when (state) {
        OdsState.SENT -> duplicateNote
        OdsState.DRAFT -> draftDuplicate
        OdsState.PENDING -> pendingNote
    }

    fun historyState(records: Collection<Db.OdsRecord>): OdsState? = when {
        records.any { it.state == OdsState.SENT } -> OdsState.SENT
        records.any { it.state == OdsState.DRAFT } -> OdsState.DRAFT
        records.isNotEmpty() -> OdsState.PENDING
        else -> null
    }

    fun email(value: String): String? = value.trim().let {
        if (it.length <= 254 && emailPattern.matches(it)) it.lowercase() else null
    }

    private fun telegram(value: String): String? = telegramPattern.matchEntire(value.trim())?.groupValues?.get(1)?.lowercase()

    data class Recipient(val vacancy: Application, val telegram: List<String>, val email: List<String>) {
        val keys = (telegram.map { "tg:$it" } + email.map { "email:$it" }).toSet()
    }

    data class Group(val recipients: List<Recipient>, val keys: Set<String>)

    fun groups(vacancies: List<Application>, ownTelegram: String, ownEmails: Set<String>): List<Group> {
        val mine = telegram(ownTelegram)
        val recipients = vacancies.mapNotNull { vacancy ->
            val block = if (vacancy.letter.startsWith(contactsHeader)) {
                vacancy.letter.removePrefix(contactsHeader).substringBefore("\n\n").lines()
            } else emptyList()
            fun values(label: String) = block.filter { it.startsWith(label) }.flatMap { it.removePrefix(label).split(',') }
            val tgs = (values("Telegram:") + vacancy.formUrl.takeIf { it.startsWith("https://t.me/", true) }.orEmpty())
                .mapNotNull(::telegram).filterNot { it == mine }.distinct()
            val emails = (values("Email:") + vacancy.formUrl.takeIf { it.startsWith("mailto:", true) }
                .orEmpty().substringAfter(':').substringBefore('?'))
                .mapNotNull(::email).filterNot { it in ownEmails }.distinct()
            Recipient(vacancy, tgs, emails).takeIf { it.keys.isNotEmpty() }
        }
        val byKey = recipients.flatMap { recipient -> recipient.keys.map { it to recipient } }.groupBy({ it.first }, { it.second })
        val seen = mutableSetOf<String>()
        return recipients.mapNotNull { first ->
            if (!seen.add(first.vacancy.vacancyId)) return@mapNotNull null
            val related = mutableListOf(first)
            val keys = mutableSetOf<String>()
            var index = 0
            while (index < related.size) {
                for (key in related[index++].keys) {
                    if (!keys.add(key)) continue
                    for (recipient in byKey.getValue(key)) {
                        if (seen.add(recipient.vacancy.vacancyId)) related.add(recipient)
                    }
                }
            }
            Group(related, keys)
        }
    }

    private fun markGroup(db: Db, group: Group, note: String, except: String? = null) {
        for (recipient in group.recipients) {
            val vacancy = recipient.vacancy
            if (vacancy.vacancyId != except && !vacancy.note.startsWith(sentNote)) db.markOds(vacancy.vacancyId, note)
        }
    }

    private data class Task(val group: Group, val pending: Db.OdsRecord? = null) {
        val verifyOnly get() = pending != null
        val claim = pending?.attempt ?: UUID.randomUUID().toString()
    }

    suspend fun run(
        ctx: Context, browser: BrowserAgent, vacancies: List<Application>, sendNow: Boolean,
        status: (String) -> Unit, confirm: suspend (String) -> Boolean,
    ): String = Db(ctx).use { db ->
        val ownEmails = setOfNotNull(email(Prefs.get(ctx, "email")))
        val ownTelegram = Prefs.get(ctx, "telegram")
        val previous = db.list("status = 'saved' AND channel = 'ods'").filter(::isProtected)
        for (group in groups(previous, ownTelegram, ownEmails)) {
            val state = when {
                group.recipients.any { it.vacancy.note.startsWith(sentNote) || it.vacancy.note == duplicateNote } -> OdsState.SENT
                group.recipients.any { it.vacancy.note.startsWith(draftNote) } -> OdsState.DRAFT
                else -> OdsState.PENDING
            }
            db.rememberOds(group.keys, "history:" + group.recipients.first().vacancy.vacancyId, state)
        }
        val history = db.odsHistory()
        val forTelegram = mutableListOf<Task>()
        val forEmail = mutableListOf<Task>()
        for (group in groups(vacancies, ownTelegram, ownEmails)) {
            val records = group.keys.mapNotNull { history[it] }
            val state = historyState(records)
            if (state != null) {
                db.rememberOds(group.keys, "history:" + group.recipients.first().vacancy.vacancyId, state)
                markGroup(db, group, note(state))
                if (state != OdsState.PENDING) continue
            }
            val pending = records.firstOrNull { it.channel == "telegram" || it.channel == "email" }
            if (pending == null && (state != null || group.recipients.any { needsCheck(it.vacancy) })) continue
            val task = Task(group, pending)
            val hasTg = group.recipients.any { it.telegram.isNotEmpty() }
            val hasMail = group.recipients.any { it.email.isNotEmpty() }
            if (hasTg && pending?.channel != "email") forTelegram.add(task)
            else if (hasMail && pending?.channel != "telegram") forEmail.add(task)
        }
        val limit = Prefs.int(ctx, "limit_ods_tg").coerceAtLeast(1)
        val telegramCap = Prefs.int(ctx, "ods_tg_daily_limit").coerceAtLeast(1)
        val mailCap = Prefs.int(ctx, "ods_mail_daily_limit").coerceAtLeast(1)
        val template = Prefs.get(ctx, "ods_tg_template")
        val name = Prefs.get(ctx, "name")
        val attachments = AgentEngine.resumeFiles(ctx)
        fun text(v: Application): String {
            val body = template.replace("{title}", v.title).replace("{url}", v.url)
                .replace("{company}", v.employer).replace("{name}", name).trim()
            return if (v.url in body) body else listOf(body, v.url).filter { it.isNotBlank() }.joinToString("\n\n")
        }

        var sent = 0
        var tgDrafts = 0
        var mailDrafts = 0
        var unknown = 0
        var unresolved = 0
        var missingPdf = 0
        fun done() = sent + tgDrafts + mailDrafts
        fun atLimit() = done() + unknown >= limit
        fun finish(task: Task, v: Application, channel: String, draft: Boolean, noPdf: Boolean = false) {
            db.finishOds(task.claim, v.vacancyId, channel, draft, noPdf)
            markGroup(db, task.group, if (draft) draftDuplicate else duplicateNote, v.vacancyId)
            if (!draft) sent++ else if (channel == "telegram") tgDrafts++ else mailDrafts++
            if (noPdf) missingPdf++
        }
        fun unconfirmed(task: Task) {
            if (task.verifyOnly) unresolved++ else unknown++
            markGroup(db, task.group, pendingNote)
        }
        val action = if (sendNow) "Отправить" else "Подготовить черновик для"
        if (forTelegram.isNotEmpty() && db.odsDoneToday("telegram") < telegramCap && browser.tgEnsureLogin()) {
            for ((index, task) in forTelegram.sortedBy { it.verifyOnly }.withIndex()) {
                coroutineContext.ensureActive()
                if (atLimit() || db.odsDoneToday("telegram") >= telegramCap) break
                val group = task.group
                val recipient = group.recipients.firstOrNull { it.telegram.isNotEmpty() && needsCheck(it.vacancy) }
                    ?: group.recipients.first { it.telegram.isNotEmpty() }
                val handle = recipient.telegram.first()
                val v = recipient.vacancy
                if (!task.verifyOnly && !confirm("$action @$handle по вакансии «${v.title}»?")) continue
                var reserved = false
                var previousState = OdsState.PENDING
                Timing.begin(ctx, "ods_tg")
                val result = browser.watched {
                    browser.tgPrepare(handle, text(v), attachments.isNotEmpty(), v.url, sendNow, task.verifyOnly) { peer, already ->
                        val keys = group.keys + "tg-peer:$peer"
                        reserved = !already && db.reserveOds(keys, task.claim, "telegram")
                        if (!reserved) {
                            val states = db.odsHistory()
                            previousState = if (already) OdsState.SENT else historyState(keys.mapNotNull { states[it] }) ?: OdsState.PENDING
                            db.rememberOds(keys, task.claim, previousState)
                        }
                        reserved
                    }
                } ?: BrowserAgent.TgResult.UNCONFIRMED
                val successful = result == BrowserAgent.TgResult.SENT || result == BrowserAgent.TgResult.DRAFT
                val report = when (result) {
                    BrowserAgent.TgResult.SENT, BrowserAgent.TgResult.DRAFT -> {
                        val draft = result == BrowserAgent.TgResult.DRAFT
                        finish(task, v, "telegram", draft)
                        if (draft) "черновик проверен" else "отправлено"
                    }
                    BrowserAgent.TgResult.ALREADY -> note(previousState).also { markGroup(db, group, it) }
                    BrowserAgent.TgResult.BLOCKED -> {
                        if (!task.verifyOnly && group.recipients.any { it.email.isNotEmpty() }) forEmail.add(task)
                        "писать нельзя"
                    }
                    BrowserAgent.TgResult.UNCONFIRMED -> {
                        unconfirmed(task)
                        "сохранение или отправка не подтверждены"
                    }
                    BrowserAgent.TgResult.FAILED, BrowserAgent.TgResult.OCCUPIED -> {
                        if (reserved) db.releaseOds(task.claim)
                        val reason = if (result == BrowserAgent.TgResult.OCCUPIED) "в чате другой черновик" else "не удалось подготовить"
                        if (!task.verifyOnly) db.markOds(v.vacancyId, "контакты: Telegram — $reason")
                        reason
                    }
                    BrowserAgent.TgResult.NO_LOGIN -> "нет входа"
                }
                Timing.end(ctx, successful)
                RunLog.add(ctx, "• [ODS → Telegram] @$handle — ${v.title}: $report")
                if (result == BrowserAgent.TgResult.NO_LOGIN) break
                if (successful && sendNow && !task.verifyOnly && index < forTelegram.lastIndex && !atLimit()) {
                    val min = maxOf(30, Prefs.int(ctx, "ods_tg_delay_min"))
                    val max = maxOf(min, Prefs.int(ctx, "ods_tg_delay_max"))
                    val seconds = (min..max).random()
                    status("Telegram: пауза $seconds с перед следующим контактом")
                    delay(seconds * 1_000L)
                }
            }
        } else if (forTelegram.isNotEmpty()) {
            RunLog.add(ctx, "ODS → Telegram: вход не выполнен или достигнут дневной лимит")
        }

        var mailIssue = ""
        if (forEmail.isNotEmpty() && !atLimit() && db.odsDoneToday("email") < mailCap) {
            val mail = YandexMail(ctx, browser, status)
            browser.desktopMode(true)
            try {
                for (task in forEmail.sortedByDescending { it.verifyOnly }) {
                    coroutineContext.ensureActive()
                    if (atLimit() || db.odsDoneToday("email") >= mailCap) break
                    // У связанной вакансии могут быть другие адреса. Восстанавливаем только
                    // адрес, зарезервированный в исходной попытке, даже если порядок карточек изменился.
                    val candidates = task.group.recipients.sortedByDescending { needsCheck(it.vacancy) }
                    val (recipient, address) = candidates.firstNotNullOfOrNull { recipient ->
                        recipient.email.firstOrNull { !task.verifyOnly || history["email:$it"] == task.pending }
                            ?.let { recipient to it }
                    } ?: continue
                    val v = recipient.vacancy
                    if (!task.verifyOnly && !confirm("$action $address по вакансии «${v.title}»?")) continue
                    Timing.begin(ctx, "ods_tg")
                    val result = browser.watched {
                        mail.prepare(address, "Отклик на вакансию «${v.title}»", text(v),
                            attachments.map { it.name }, sendNow, task.verifyOnly) {
                            db.reserveOds(task.group.keys, task.claim, "email")
                        }
                    } ?: YandexMail.Result.UNCONFIRMED
                    val report = when (result) {
                        YandexMail.Result.SENT, YandexMail.Result.DRAFT, YandexMail.Result.DRAFT_TEXT -> {
                            finish(task, v, "email", result != YandexMail.Result.SENT, result == YandexMail.Result.DRAFT_TEXT)
                            when (result) {
                                YandexMail.Result.SENT -> "отправлено"
                                YandexMail.Result.DRAFT_TEXT -> "черновик проверен, проверьте PDF"
                                else -> "черновик проверен"
                            }
                        }
                        YandexMail.Result.UNCONFIRMED -> {
                            unconfirmed(task)
                            mailIssue = browser.reviewReason.ifEmpty { mail.issue }
                            mailIssue
                        }
                        YandexMail.Result.UNAVAILABLE, YandexMail.Result.NO_LOGIN -> {
                            mailIssue = browser.reviewReason.ifEmpty { mail.issue }
                            if (!task.verifyOnly) db.markOds(v.vacancyId, "контакты: $mailIssue")
                            mailIssue
                        }
                        YandexMail.Result.ALREADY -> "уже обработано"
                    }
                    DailyLog.event(ctx, "ODS", "Почта · $result · ${mail.issue}")
                    Timing.end(ctx, result in listOf(YandexMail.Result.SENT, YandexMail.Result.DRAFT, YandexMail.Result.DRAFT_TEXT))
                    RunLog.add(ctx, "• [ODS → почта] $address — ${v.title}: $report")
                    if (result.stopQueue) break
                }
            } finally {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { browser.desktopMode(false) }
            }
        }
        val summary = buildString {
            if (mailIssue.isNotBlank()) append("$mailIssue. ")
            append("ODS: выполнено ${done()}. Черновики Telegram — $tgDrafts, Яндекс Почта — $mailDrafts. Отправлено — $sent.")
            if (missingPdf > 0) append(" Проверьте PDF в письмах: $missingPdf.")
            if (unknown + unresolved > 0) append(" Не подтверждено: ${unknown + unresolved}. Повторная отправка заблокирована.")
        }
        RunLog.add(ctx, summary)
        status(summary)
        summary
    }
}
