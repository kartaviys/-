package ru.hhautoapply

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import ru.hhautoapply.YandexMail.Choice
import ru.hhautoapply.YandexMail.Result

class YandexMailTest {
    private class Fake : YandexMail.Page {
        val steps = mutableListOf<String>()
        var missing = false
        var saved = "saved"
        var separate: String? = null
        var choice = Choice.SKIP
        var verify = "verified"
        var folder = "folder"
        var reserved = 0
        var canSend = false
        var allowRecovery = false
        var loginOk = true
        var matching = "opened"
        var helpCalls = 0
        override suspend fun pause(ms: Long) {}
        override suspend fun open(url: String): Boolean {
            steps.add(url)
            return true
        }
        override suspend fun login(): Boolean {
            if (loginOk) folder = "folder"
            return loginOk
        }
        override suspend fun readSeparate(data: JSONObject): String? {
            steps.add("otherTab")
            return separate
        }
        override suspend fun help(data: JSONObject, reason: String, recover: Boolean): Choice {
            helpCalls++
            allowRecovery = recover
            return choice
        }
        override suspend fun step(action: String, data: JSONObject): String {
            canSend = canSend || data.getBoolean("sendNow")
            steps.add(action)
            return when (action) {
                "inbox" -> "opened"
                "address", "subject" -> "entered"
                "body" -> { missing = false; "filled" }
                "check", "ready", "editor" -> "ready"
                "attach" -> "uploading"
                "saveDraft" -> "autosave"
                "saved" -> saved
                "folder" -> folder
                "openDraft" -> if (missing) "wait" else matching
                "verifyDraft" -> verify
                "send" -> "clicked"
                "sent" -> "sent"
                else -> error(action)
            }
        }
        fun run(pending: Boolean = false, send: Boolean = false): Result = runBlocking {
            YandexMail(this@Fake) {}.prepare("hr@example.org", "Title", "Letter", listOf("cv.pdf"), send, pending) {
                reserved++
                true
            }
        }
    }

    @Test fun missingLegacyDraftCanBeRebuiltButNeverSent() {
        val page = Fake().apply { missing = true; choice = Choice.CREATE }
        assertEquals(Result.DRAFT, page.run(pending = true, send = true))
        assertTrue(page.allowRecovery)
        assertEquals(1, page.steps.count { it == "body" })
        assertFalse(page.canSend)
        assertFalse(page.steps.contains("send"))
        assertTrue(page.steps.last() == "verifyDraft")
        assertEquals(0, page.reserved)
    }

    @Test fun existingDraftIsVerifiedWithoutEditing() {
        val page = Fake().apply { verify = "verified-text" }
        assertEquals(Result.DRAFT_TEXT, page.run(pending = true))
        assertFalse(page.steps.contains("inbox"))
        assertEquals(0, page.helpCalls)
    }

    @Test fun ambiguousMatchesAndWrongRecipientsDoNotCauseNewDraft() {
        for (state in listOf("ambiguous", "occupied", "opened")) {
            val page = Fake().apply { matching = state; verify = "wrong-address"; choice = Choice.CREATE }
            assertEquals(Result.UNCONFIRMED, page.run(pending = true))
            assertFalse(page.allowRecovery)
            assertFalse(page.steps.contains("address"))
        }
    }

    @Test fun missingAcknowledgementKeepsComposerUntilSecondTabConfirms() {
        val page = Fake().apply { saved = "wait"; separate = "verified" }
        assertEquals(Result.DRAFT, page.run())
        assertEquals("otherTab", page.steps.last())
        assertFalse(page.steps.contains("about:blank"))
        assertEquals(0, page.helpCalls)
        assertEquals(1, page.reserved)
    }

    @Test fun manualCheckAndSaveSignalAloneCannotCompleteDraft() {
        val page = Fake().apply { verify = "wait"; choice = Choice.CHECK }
        assertEquals(Result.UNCONFIRMED, page.run())
        assertEquals(1, page.helpCalls)
        assertFalse(page.steps.contains("send"))
    }

    @Test fun pendingChecksRequireLoginAndCannotSend() {
        val page = Fake().apply { folder = "login"; loginOk = false }
        assertEquals(Result.NO_LOGIN, page.run(pending = true))
        assertFalse(page.steps.contains("address"))
        page.loginOk = true
        assertEquals(Result.DRAFT, page.run(pending = true))
    }

    @Test fun directSendIsStillAvailableForNewRecipients() {
        val page = Fake()
        assertEquals(Result.SENT, page.run(send = true))
        assertEquals(1, page.steps.count { it == "send" })
        assertEquals(1, page.reserved)
    }

    @Test fun unconfirmedDraftDoesNotTerminateMailQueue() {
        val page = Fake().apply { missing = true }
        val result = page.run(pending = true)
        assertEquals(Result.UNCONFIRMED, result)
        assertFalse(result.stopQueue)
        assertFalse(Result.UNAVAILABLE.stopQueue)
        assertTrue(Result.NO_LOGIN.stopQueue)
        assertFalse(page.steps.contains("address"))
        assertEquals(Result.DRAFT, page.run())
        assertEquals(1, page.steps.count { it == "body" })
    }
}
