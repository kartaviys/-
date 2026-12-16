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
}
