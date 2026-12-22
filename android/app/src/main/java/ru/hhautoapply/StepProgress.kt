package ru.hhautoapply

import org.json.JSONObject
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

/** Сравнение происходит только в памяти. Значения полей не пишем в диагностику. */
internal class StepProgress {
    private val recent = ArrayDeque<Pair<Int, String>>()
    fun repeated(snap: JSONObject, action: String, el: JSONObject?, text: String): Boolean {
        val state = listOf(snap.optString("url"), snap.optString("text"), if (action == "scroll") snap.optInt("scroll") else 0,
            snap.optJSONArray("elements")?.toString()).hashCode()
        val field = el?.let { listOf("qa","name","text","id").map(it::optString) }
        val signature = state to "$action|$field|${if (action == "click") 0 else text.hashCode()}"
        recent.addLast(signature)
        if (recent.size > 15) recent.removeFirst()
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

/** Время без изменения формы. Прокрутка и повторные запросы к модели его не продлевают. */
internal suspend fun <T : Any> watchProgress(
    paused: () -> Boolean, probe: suspend () -> String?, timeoutMs: Long = 120_000L,
    tickMs: Long = 4_000L, work: suspend () -> T,
): T? = coroutineScope {
    val task = async { work() }
    val monitor = async {
        var last = System.nanoTime()
        val probeBudget = minOf(tickMs, 1500L)
        var previous = withTimeoutOrNull(probeBudget) { probe() }
        while (true) {
            delay(tickMs)
            val current = if (paused()) null else withTimeoutOrNull(probeBudget) { probe() }
            val now = System.nanoTime()
            if (paused() || current != null && current != previous) last = now
            if (current != null) previous = current
            if ((now - last) / 1_000_000 >= timeoutMs) break
        }
    }
    try {
        select<T?> {
            task.onAwait { it }
            monitor.onAwait { null }
        }
    } finally {
        monitor.cancel()
        task.cancel()
    }
}
