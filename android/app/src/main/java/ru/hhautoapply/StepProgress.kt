package ru.hhautoapply

import org.json.JSONObject

/** Сравнение происходит только в памяти. Значения полей не пишем в диагностику. */
internal class StepProgress {
    private val recent = ArrayDeque<Pair<Int, String>>()
    fun repeated(snap: JSONObject, action: String, el: JSONObject?, text: String): Boolean {
        val state = listOf(snap.optString("url"), snap.optString("text"), snap.optInt("scroll"),
            snap.optJSONArray("elements")?.toString()).hashCode()
        val field = el?.let { it.optString("qa").ifBlank { it.optString("name").ifBlank { it.optString("text").ifBlank { it.optString("id") } } } }
        val signature = state to "$action|$field|${text.hashCode()}"
        recent.addLast(signature)
        if (recent.size > 7) recent.removeFirst()
        return recent.count { it == signature } >= 3
    }
}

/** Дожидаемся окончания загрузки, даже если снимок текста страницы не меняется. */
internal class PortalTransition {
    enum class Decision { WAIT, RETRY, NEXT, HELP }
    private var retried = false
    private var idleTicks = 0
    private var ticks = 0

    // Опрос каждые 500 мс. Только подтверждённая внешняя кнопка может получить второй клик.
    fun poll(state: String): Decision {
        if (state == "changed") return Decision.NEXT
        if (++ticks >= 60) return Decision.HELP
        if (state != "external") {
            idleTicks = 0
            return Decision.WAIT
        }
        if (++idleTicks < 10) return Decision.WAIT
        if (retried) return Decision.HELP
        retried = true
        idleTicks = 0
        return Decision.RETRY
    }
}
