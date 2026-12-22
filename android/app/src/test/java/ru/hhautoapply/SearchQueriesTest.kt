package ru.hhautoapply

import org.junit.Assert.*
import org.junit.Test
import java.net.URLDecoder

class SearchQueriesTest {
    @Test fun pastedSearchListProducesOneUrlPerRole() {
        val pasted = "ML Engineer, AI Engineer, LLM Engineer, Data Scientist, Инженер машинного обучения,\r\n" +
            "ML-инженер, LLM-инженер; Инженер LLM, NLP-инженер, Инженер по машинному обучению (NLP / LLM), " +
            "Разработчик LLM-решений, Разработчик AI-агентов, Инженер по ИИ, ml  engineer ,"
        val queries = SearchQueries.parse(pasted)
        assertEquals(13, queries.size)
        assertEquals("ML Engineer",queries.first())
        assertEquals("Инженер по машинному обучению (NLP / LLM)", queries[9])
        assertEquals("Инженер по ИИ",queries.last())
        for (key in listOf("superjob","geekjob")) {
            val site = Sites.byKey(key)!!
            for (q in queries) {
                val url = site.search(q,0)
                assertFalse(SearchQueries.tooLong(url))
                assertEquals(q, URLDecoder.decode(url.substringAfter('='),"UTF-8"))
            }
        }
    }

    @Test fun delimitersInsideQuotesAndParenthesesAreNotRoles() {
        val jobs = listOf("Программист (C++, Python)", "«LLM, NLP»", "\"DS, ML\"", "ML/AI")
        assertEquals(jobs,SearchQueries.parse(jobs.joinToString(", ")))
        assertEquals(jobs,SearchQueries.parse(jobs.joinToString("\n")))
        assertTrue(SearchQueries.parse("  , ; \n\r，，  ").isEmpty())
        assertEquals(listOf("AI Agent Engineer", "AI Agent", "Разработчик"),
            SearchQueries.parse("AI Agent Engineer, AI Agent, Разработчик"))
    }

    @Test fun oversizedQueryDoesNotHideTheNextOne() {
        val site = Sites.byKey("geekjob")!!
        val queries = SearchQueries.parse("я".repeat(16000) + ", ML")
        assertEquals(listOf(true,false),queries.map { SearchQueries.tooLong(site.search(it,0)) })
        val page = SuperJobPage()
        val url = site.search("ML",0)
        page.response(false,url,414)
        assertNull(page.code(url))
        page.response(true,url,414)
        assertEquals(414,page.code(url))
        page.starting()
        assertNull(page.code(url))
    }
}
