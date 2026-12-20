package ru.hhautoapply

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class SuperJobPageTest {
    private val url = "https://careers.example.org/job/77"

    @Test fun ignoredResponsesDoNotCloseTheForm() {
        val page = SuperJobPage()
        page.response(false, url, 404)
        page.response(false, url, 410)
        listOf(200, 301, 401, 403, 429, 500, 503).forEach { page.response(true, url, it) }
        assertNull(page.code(url))
    }

    @Test fun onlyCurrentMainDocumentCanBeMissing() {
        val page = SuperJobPage()
        for (status in listOf(404, 410)) {
            page.response(true, url, status)
            assertEquals(status, page.code("$url#apply"))
            assertNull(page.code(url + "7"))
            page.starting()
            assertNull(page.code(url))
        }
    }

    @Test fun missingPageBypassesHelp() = runBlocking {
        assertFalse(SuperJobPage().waitForHelp({ true }) { error("unexpected prompt") })
    }

    @Test fun userAnswerStillWorksOnLiveForms() = runBlocking {
        for (answer in listOf(true, false)) {
            assertEquals(answer, SuperJobPage().waitForHelp({ false }) { answer })
        }
    }

    @Test fun errorAfterManualNavigationClosesHelpPrompt() = runBlocking {
        var open = false
        var closed = false
        val result = withTimeout(4000) {
            SuperJobPage().waitForHelp({ open }) {
                open = true
                try { awaitCancellation() } finally { closed = true }
            }
        }
        assertFalse(result)
        assertTrue(closed)
    }
}
