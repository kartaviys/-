package ru.hhautoapply

import org.junit.Assert.*
import org.junit.Test

class OdsOutreachTest {
    private fun vacancy(id: String, contact: String) = Application(
        id, "ML", "Team", "https://ods.ai/jobs/$id", "", "ru", "saved", "ods",
        "📇 Контакты HR:\n$contact\n\nОписание\nTelegram: @some_other", "", "",
    )

    @Test fun oneRecipientAcrossVacanciesAndLinkedAddresses() {
        val jobs = listOf(
            vacancy("1", "Telegram: @Recruiter"),
            vacancy("2", "Telegram: @recruiter\nEmail: HR@example.org"),
            vacancy("3", "Email: hr@example.org"),
            vacancy("4", "Email: other@example.org"),
        )
        val groups = OdsOutreach.groups(jobs, "", emptySet())
        assertEquals(2, groups.size)
        assertEquals(3, groups.first().recipients.size)
        assertEquals(setOf("tg:recruiter", "email:hr@example.org"), groups.first().keys)
        assertEquals(setOf("email:other@example.org"), groups.last().keys)
    }

    @Test fun ownProfileAndDescriptionAreNotRecipients() {
        val self = vacancy("1", "Telegram: @OwnHandle\nEmail: My@example.org").copy(formUrl = "https://t.me/OwnHandle")
        val other = vacancy("2", "Email: hr@example.org")
        val groups = OdsOutreach.groups(listOf(self, other), "https://t.me/ownhandle", setOf("my@example.org"))
        assertEquals(setOf("email:hr@example.org"), groups.single().keys)
    }

    @Test fun historicalAndUnknownOutcomesAreProtected() {
        val a = vacancy("1", "Telegram: @recruiter")
        for (note in listOf("написали HR 2025-12-03", "написали HR по Telegram 2026-01-02",
            "написали HR по email 2026-01-02", "этому HR уже писали", "отправка HR не подтверждена")) {
            assertTrue(note, OdsOutreach.isProtected(a.copy(note = "контакты: $note")))
        }
        assertFalse(OdsOutreach.isProtected(a.copy(note = "контакты: найдены")))
    }

    @Test fun malformedRecipientsRejected() {
        for (bad in listOf("x@test", "x@a.ru\nBcc: leak@example.org", "a@x.ru;b@y.ru")) {
            assertNull(OdsOutreach.email(bad))
        }
    }
    @Test fun draftIsCompletedButNeverReportedAsSent() {
        val draft = vacancy("4", "Email: hr@example.org").copy(note = "контакты: черновик HR · Яндекс Почта · 2026-02-01")
        assertTrue(OdsOutreach.isProtected(draft))
        assertFalse(OdsOutreach.needsCheck(draft))
        assertEquals("Выполнено · черновик проверен", OdsOutreach.journalStatus(draft))
        val unknown = draft.copy(note = "контакты: нет подтверждения отправки или черновика")
        assertTrue(OdsOutreach.needsCheck(unknown))
        assertEquals("Нужно проверить", OdsOutreach.journalStatus(unknown))
        assertTrue(OdsOutreach.isProtected(draft.copy(note = "контакты: черновик HR уже подготовлен")))
    }

    @Test fun combinedHistoryDoesNotTreatAnUnverifiedAttemptAsDone() {
        val pending = Db.OdsRecord(Db.OdsState.PENDING, "a", "email")
        val draft = Db.OdsRecord(Db.OdsState.DRAFT, "b", "telegram")
        val sent = Db.OdsRecord(Db.OdsState.SENT, "c", "history")
        assertNull(OdsOutreach.historyState(emptyList()))
        assertEquals(Db.OdsState.PENDING, OdsOutreach.historyState(listOf(pending)))
        assertEquals(Db.OdsState.DRAFT, OdsOutreach.historyState(listOf(pending, draft)))
        assertEquals(Db.OdsState.SENT, OdsOutreach.historyState(listOf(draft, sent)))
    }
}
