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
        var existing = false
        var contents = "empty"
        var missing = false
        var saved = "saved"
        var lostSaves = 0
        var appearsAfter = 0
        var sent = "sent"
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
                "inbox" -> if (existing) "draft" else "opened"
                "inspect" -> contents
                "check" -> if (existing && "body" !in steps) "wait" else "ready"
                "address", "subject" -> "entered"
                "body" -> { missing = false; "filled" }
                "ready", "editor" -> "ready"
                "attach" -> "uploading"
                "saveDraft" -> "autosave"
                "saved" -> {
                    if (lostSaves > 0) { lostSaves--; missing = true }
                    saved
                }
                "mailbox" -> "idle"
                "folder" -> folder
                "openDraft" -> when {
                    appearsAfter > 0 -> { appearsAfter--; "missing" }
                    missing -> "missing"
                    else -> matching
                }
                "verifyDraft" -> verify
                "send" -> "clicked"
                "sent" -> sent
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

    @Test fun alreadyOpenEmptyEditorIsFilledAndVerifiedWithoutSending() {
        val page = Fake().apply { existing = true }
        assertEquals(Result.DRAFT, page.run(send = true))
        assertTrue("body" in page.steps)
        assertFalse("send" in page.steps)
        assertEquals("verifyDraft",page.steps.last())
    }

    @Test fun occupiedEditorIsLeftUntouched() {
        for (reason in listOf("multiple", "subject-present", "recipient-present", "body-present", "files-present")) {
            val page = Fake().apply { existing = true; contents = reason }
            assertEquals(Result.UNAVAILABLE, page.run(send = true))
            assertFalse(page.steps.any { it in listOf("address","subject","body","attach","send") })
        }
    }

    @Test fun manualCreateAfterUnreadableListUsesExistingReservation() {
        val page = Fake().apply { matching = "wait"; choice = Choice.CREATE; existing = true }
        assertEquals(Result.UNCONFIRMED, page.run(pending = true, send = true))
        assertEquals(1, page.steps.count { it == "body" })
        assertFalse("send" in page.steps)
        assertEquals(0, page.reserved)
    }

    @Test fun missingLegacyDraftIsRebuiltAutomaticallyButNeverSent() {
        val page = Fake().apply { missing = true }
        assertEquals(Result.DRAFT, page.run(pending = true, send = true))
        assertEquals(0, page.helpCalls)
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
        for (state in listOf("ambiguous", "occupied", "opened", "partial")) {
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

    @Test fun lostNewDraftIsRecreatedAndVerifiedUsingSameReservation() {
        val page = Fake().apply { lostSaves = 1; saved = "closed" }
        assertEquals(Result.DRAFT, page.run())
        assertEquals(1, page.reserved)
        assertEquals(0, page.helpCalls)
        assertEquals(2, page.steps.count { it == "body" })
        assertEquals(2, page.steps.count { it == "attach" })
        assertEquals("verifyDraft", page.steps.last())
        assertFalse("send" in page.steps)
    }

    @Test fun secondFailedSaveStopsRecoveryWithoutPrompts() {
        val page = Fake().apply { lostSaves = 2 }
        assertEquals(Result.UNCONFIRMED, page.run())
        assertEquals(2, page.steps.count { it == "inbox" })
        assertEquals(0, page.helpCalls)
        assertFalse("send" in page.steps)
    }

    @Test fun lateDraftIsFoundBeforeWriting() {
        val page = Fake().apply { appearsAfter = 17 }
        assertEquals(Result.DRAFT, page.run(pending = true))
        assertFalse("inbox" in page.steps)
        assertEquals(0, page.helpCalls)
    }

    @Test fun uncertainSendCannotCauseNewLetter() {
        val page = Fake().apply { sent = "wait"; matching = "missing"; choice = Choice.CREATE }
        assertEquals(Result.UNCONFIRMED, page.run(send = true))
        assertEquals(1, page.steps.count { it == "inbox" })
        assertEquals(1, page.steps.count { it == "send" })
        assertEquals(0, page.helpCalls)
    }

    @Test fun missingAfterManualCheckIsRebuiltWithoutSecondPrompt() {
        val page = Fake().apply { saved = "error"; choice = Choice.CHECK; lostSaves = 1 }
        assertEquals(Result.UNCONFIRMED, page.run())
        assertEquals(2, page.steps.count { it == "body" })
        assertEquals(1, page.helpCalls)
        assertFalse("send" in page.steps)
    }

    @Test fun closedComposerWithoutAcknowledgementAlsoChecksFolder() {
        val page = Fake().apply { saved = "wait"; lostSaves = 1 }
        assertEquals(Result.DRAFT, page.run())
        assertEquals(2, page.steps.count { it == "body" })
        assertEquals(0, page.helpCalls)
    }

    @Test fun unconfirmedDraftDoesNotTerminateMailQueue() {
        val page = Fake().apply { matching = "wait" }
        val result = page.run(pending = true)
        assertEquals(Result.UNCONFIRMED, result)
        assertFalse(result.stopQueue)
        assertFalse(Result.UNAVAILABLE.stopQueue)
        assertTrue(Result.NO_LOGIN.stopQueue)
        assertFalse(page.steps.contains("address"))
        page.matching = "opened"
        assertEquals(Result.DRAFT, page.run())
        assertEquals(1, page.steps.count { it == "body" })
    }
}
