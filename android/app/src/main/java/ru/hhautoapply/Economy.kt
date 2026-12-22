package ru.hhautoapply

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneOffset

enum class Task(val label: String) {
    FIT("отбор"), LINKS("поиск"), LETTER("письмо"), FORM("анкета"), LINKEDIN("Easy Apply")
}

data class Completion(val text: String, val input: Long, val output: Long, val cached: Long = 0)

data class Rates(val input: Double, val output: Double, val cached: Double = input) {
    fun cost(result: Completion): Double {
        val hits = result.cached.coerceIn(0, result.input)
        return ((result.input - hits) * input + hits * cached + result.output * output) / 1e6
    }
}

object DeepSeek {
    const val FLASH = "deepseek-flash"
    fun model(configured: String, economy: Boolean): String = when (configured) {
        "", "deepseek-v4-flash", "deepseek-v4-flash-vision-exp" -> FLASH
        "deepseek-chat" -> if (economy) FLASH else configured
        else -> configured
    }

    // https://api-docs.deepseek.com/quick_start/pricing
    // Отдельные праздничные дни в Китае не учитываем, оценка в эти дни консервативная.
    fun rates(model: String, time: Instant = Instant.now()): Rates {
        val utc = time.atZone(ZoneOffset.UTC)
        val peak = utc.dayOfWeek <= DayOfWeek.FRIDAY && (utc.hour in 1..3 || utc.hour in 6..9)
        val price = when (model) {
            FLASH -> Rates(0.30, 1.20, 0.006)
            "deepseek-v4-pro" -> Rates(1.32, 3.96, 0.044)
            else -> return Rates(0.28, 0.42)
        }
        return if (peak) price else Rates(price.input / 2, price.output / 2, price.cached / 2)
    }
}

/** Локальная модель получает только отбор. Порядок основных провайдеров сохраняется. */
internal fun cheapSelection(local: Provider?, flash: Provider?, main: Provider?) =
    listOfNotNull(local, flash ?: main?.takeIf { it.name == DeepSeek.FLASH }).distinct()

internal fun route(task: Task, order: List<Provider>, deepseek: Provider?, flash: Provider?, local: Provider?): List<Provider> {
    if (task != Task.FIT && task != Task.LINKS) return order
    val routed = mutableListOf<Provider>()
    if (local != null && task == Task.FIT) routed += local
    for (provider in order) {
        if (provider === deepseek && flash != null && flash !== provider) routed += flash
        if (provider !in routed) routed += provider
    }
    return routed
}

/** Один запрос на письмо, даже если на форме его нужно вставить повторно. */
class ApplicationLetter(private val generate: suspend () -> String) {
    var text = ""
        private set

    suspend fun get(): String {
        if (text.isBlank()) {
            val result = generate()
            if (result.isBlank()) throw LlmException("Пустое письмо")
            text = result
        }
        return text
    }
}

/** Обрабатываем только однозначные текстовые поля, остальные оставляем модели. */
internal fun localAnswer(type: String, label: String, question: String, letter: String): String? {
    if (type !in setOf("textarea", "text")) return null
    val caption = label.ifBlank { question }.trim().trimEnd('*', ':', ' ').lowercase()
    if (caption !in setOf("сопроводительное письмо", "cover letter", "covering letter")) return null
    if (question.isNotBlank() && question.trim().trimEnd('*', ':', ' ').lowercase() != caption) return null
    return letter.takeIf { it.isNotBlank() }
}
