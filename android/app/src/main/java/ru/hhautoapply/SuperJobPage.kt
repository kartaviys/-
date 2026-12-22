package ru.hhautoapply

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.selects.select

/** Ошибка картинки, скрипта или вложенного фрейма не говорит о доступности анкеты. */
internal class SuperJobPage {
    @Volatile private var failure: Pair<String, Int>? = null
    fun starting() { failure = null }
    fun response(main: Boolean, url: String, code: Int) {
        if (main && (code == 404 || code == 410 || code == 414)) failure = url.substringBefore('#') to code
    }
    fun code(url: String): Int? = failure?.takeIf { it.first == url.substringBefore('#') }?.second

    /** Пока пользователь открывает сайт вручную, страница может смениться на ошибку. */
    suspend fun waitForHelp(unavailable: suspend () -> Boolean, prompt: suspend () -> Boolean): Boolean = coroutineScope {
        if (unavailable()) return@coroutineScope false
        val answer = async { prompt() }
        val gone = async {
            do { delay(1000) } while (!unavailable())
            false
        }
        try {
            select {
                answer.onAwait { it }
                gone.onAwait { it }
            }
        } finally {
            gone.cancel()
            answer.cancel()
        }
    }
}
