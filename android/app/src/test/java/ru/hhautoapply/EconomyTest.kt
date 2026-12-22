package ru.hhautoapply

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EconomyTest {
    private fun fake(name: String) = object : Provider {
        override val name = name
        override val rates = Rates(0.0, 0.0)
        override fun complete(system: String, user: String, wantJson: Boolean, maxTokens: Long): Completion =
            error("Не ожидали обращения к модели")
    }

    @Test fun borderlineNeverFallsBackToPro() {
        val pro = fake("deepseek-v4-pro")
        val flash = fake(DeepSeek.FLASH)
        val local = fake("local")
        assertEquals(listOf(local, flash), cheapSelection(local, flash, pro))
        assertEquals(listOf(flash), cheapSelection(null, null, flash))
        assertTrue(cheapSelection(null, null, pro).isEmpty())
    }

    @Test fun routesOnlySimpleRequests() {
        val pro = fake("pro")
        val flash = fake("flash")
        val local = fake("local")
        val regular = listOf(pro, local)
        assertEquals(listOf(local, flash, pro), route(Task.FIT, regular, pro, flash, local))
        assertEquals(listOf(flash, pro, local), route(Task.LINKS, regular, pro, flash, local))
        for (task in listOf(Task.LETTER, Task.FORM, Task.LINKEDIN)) {
            assertEquals(regular, route(task, regular, pro, flash, local))
        }
        assertEquals(regular, route(Task.FIT, regular, pro, null, null))
        assertEquals(listOf(flash), route(Task.FIT, listOf(flash), flash, flash, null))
        assertEquals("deepseek-flash", DeepSeek.model("deepseek-chat", true))
        assertEquals("deepseek-v4-pro", DeepSeek.model("deepseek-v4-pro", true))
    }

    @Test fun ratesIncludeCacheAndOffPeak() {
        val input = Completion("", 1000000, 100000, 500000)
        fun cost(t: String) = DeepSeek.rates(DeepSeek.FLASH, Instant.parse(t)).cost(input)
        assertEquals(0.273, cost("2026-12-15T01:00:00Z"), 1e-8)
        assertEquals(0.1365, cost("2026-12-15T04:00:00Z"), 1e-8)
        assertEquals(0.1365, cost("2026-12-13T06:00:00Z"), 1e-8)
        assertEquals(0.273, cost("2026-12-15T09:59:59Z"), 1e-8)
        assertEquals(0.1365, cost("2026-12-15T10:00:00Z"), 1e-8)
        assertEquals(0.0, Rates(0.0, 0.0).cost(input), 0.0)
    }

    @Test fun easyApplyOnlyGeneratesWhenNeeded() = runBlocking {
        var requests = 0
        val letter = ApplicationLetter { requests++; "Письмо" }
        assertEquals("", letter.text)
        assertEquals(0, requests)
        assertEquals("Письмо", letter.get())
        assertEquals("Письмо", letter.get())
        assertEquals(1, requests)
    }

    @Test fun handlesOnlyUnambiguousLetterFields() {
        assertEquals("hello", localAnswer("textarea", "Cover Letter *", "", "hello"))
        assertEquals("hello", localAnswer("text", "", "Сопроводительное письмо", "hello"))
        assertNull(localAnswer("file", "Cover letter", "", "hello"))
        assertNull(localAnswer("textarea", "Cover letter", "Why this role?", "hello"))
        assertNull(localAnswer("textarea", "Cover letter", "", ""))
    }

    @Test fun mockChatCompletion() {
        MockWebServer().use { server ->
            for (finish in listOf("stop", "stop", "length")) {
                val reply = """{"choices":[{"finish_reason":"$finish","message":{"content":"ok"}}],"usage":{"prompt_tokens":120,"completion_tokens":8,"prompt_cache_hit_tokens":64}}"""
                server.enqueue(MockResponse().setBody(reply))
            }
            server.start()
            val url = server.url("/").toString()
            for (enabled in listOf(true, false)) {
                val model = OpenAiCompatProvider("mock", url, "", DeepSeek.FLASH,
                    disableThinking = enabled)
                assertEquals(Completion("ok", 120, 8, 64), model.complete("test", "test", true, 100))
            }
            val partial = OpenAiCompatProvider("mock", url, "", DeepSeek.FLASH)
            assertEquals(Completion("", 120, 8, 64), partial.complete("test", "test", false, 100))
            val bodies = List(3) { JSONObject(server.takeRequest().body.readUtf8()) }
            assertEquals("disabled", bodies[0].getJSONObject("thinking").getString("type"))
            assertFalse(bodies[1].has("thinking"))
            assertEquals("json_object", bodies[0].getJSONObject("response_format").getString("type"))
        }
    }
}
