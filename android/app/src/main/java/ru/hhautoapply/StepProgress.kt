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
