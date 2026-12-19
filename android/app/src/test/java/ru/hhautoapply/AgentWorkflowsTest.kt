package ru.hhautoapply

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AgentWorkflowsTest {
    @Test fun tableIncludesWebsiteOnlyAndDoesNotReadDescriptionAsContact() {
        val job = Application("ods:1","ML","Lab","https://ods.ai/jobs/1","https://career.example/apply",
            "ru","saved","ods","📇 Контакты HR:\nОтклик: https://career.example/apply\n\nEmail: hidden@example.org","","")
        val row = OdsRow.parse(job)
        assertEquals(listOf("Отклик" to job.formUrl),row.contacts)
        assertEquals(1,row.websites.size)
        assertTrue(OdsRow.parse(job.copy(formUrl=job.url, letter="Email: hidden@example.org")).contacts.isEmpty())
    }

    @Test fun fourTypesOfContactsAndNoExecutableLinks() {
        val job = Application("ods:2","ML","Lab","https://ods.ai/jobs/2","https://ods.ai/jobs/2",
            "ru","saved","ods","📇 Контакты HR:\nTelegram: @hello_hr\nEmail: user@example.org\nТелефон: +7 912 000-11-22\nОтклик: javascript:alert(1), https://company.example/job","","")
        val links = OdsRow.parse(job).contacts.map { it.second }
        assertEquals(listOf("https://t.me/hello_hr","mailto:user@example.org","tel:+7 912 000-11-22","https://company.example/job"),links)
    }

    @Test fun onlySuperJobVacancyUrlsAreAccepted() {
        val sj = Sites.byKey("superjob")!!
        val url = "https://spb.superjob.ru/vakansii/data-analyst-56789123.html"
        assertTrue(sj.accepts(url+"?src=search", "56789123"))
        assertFalse(sj.accepts("https://example.org/?next=$url", "56789123"))
        assertFalse(sj.accepts("https://fakesuperjob.ru/vakansii/data-analyst-56789123.html","56789123"))
        assertEquals("careers.example.org",EmployerSites.host("https://careers.example.org/signup?ticket=temporary"))
        assertNull(EmployerSites.host("https://user:pass@bad.example.org"))
        assertNull(EmployerSites.host("http://untrusted.example.org"))
        assertFalse(EmployerSites.superJob("superjob.ru.example.org"))
    }

    @Test fun actualProgressIsNotAStallEvenWithSameAction() {
        val detector = StepProgress()
        val snap = JSONObject().put("url","https://hh.ru/vacancy/1").put("text","Form")
        repeat(8) { assertFalse(detector.repeated(snap.put("scroll",it * 700),"scroll",null,"down")) }
        assertFalse(detector.repeated(snap,"scroll",null,"down"))
        assertTrue(detector.repeated(snap,"scroll",null,"down"))
        assertFalse(detector.repeated(snap.put("text","Next step"),"scroll",null,"down"))
    }

    @Test fun twoStepLoopIsDetected() {
        val progress = StepProgress()
        val snap = JSONObject().put("url","https://hh.ru/vacancy/1")
        val btn = JSONObject().put("qa","button")
        repeat(2) {
            assertFalse(progress.repeated(snap,"click",btn,""))
            assertFalse(progress.repeated(snap,"wait",null,""))
        }
        assertTrue(progress.repeated(snap,"click",btn,""))
    }

    @Test fun spinnerWaitsAndNavigationCancelsRetry() {
        val flow = PortalTransition()
        repeat(9) { assertEquals(PortalTransition.Decision.WAIT, flow.poll("external")) }
        repeat(20) { assertEquals(PortalTransition.Decision.WAIT, flow.poll("busy")) }
        repeat(8) { assertEquals(PortalTransition.Decision.WAIT, flow.poll("external")) }
        assertEquals(PortalTransition.Decision.NEXT, flow.poll("changed"))
    }

    @Test fun onlyOneRetryOfExternalNavigation() {
        val flow = PortalTransition()
        val steps = List(20) { flow.poll("external") }
        assertEquals(1, steps.count { it == PortalTransition.Decision.RETRY })
        assertEquals(PortalTransition.Decision.HELP, steps.last())
        val spinner = PortalTransition()
        repeat(59) { assertEquals(PortalTransition.Decision.WAIT, spinner.poll("busy")) }
        assertEquals(PortalTransition.Decision.HELP, spinner.poll("busy"))
    }

    @Test fun hhHasItsOwnLimitAfterUpdate() {
        val values = Prefs.sections.flatMap { it.fields }.associate { it.key to it.default }
        assertEquals("30", values[Prefs.stepKey(true)])
        assertEquals("20", values[Prefs.stepKey(false)])
        val upgraded = values + ("agent_max_steps" to "20")
        assertEquals("30", upgraded[Prefs.stepKey(true)])
        assertEquals("20", upgraded[Prefs.stepKey(false)])
    }

    @Test fun popupOnlyAcceptsHttpsFromJobPage() {
        val job = "https://www.superjob.ru/vakansii/analyst-12345678.html"
        val link = "https://jobs.example.org/apply?position=42"
        assertTrue(EmployerSites.isFormDestination(job, link))
        assertTrue(EmployerSites.isFormDestination(job, "https://www.superjob.ru/redirect/?id=42"))
        assertFalse(EmployerSites.isFormDestination(job, job + "?src=test"))
        assertFalse(EmployerSites.isFormDestination(job, job.replace("12345678", "87654321")))
        assertFalse(EmployerSites.isFormDestination(link, job))
        assertFalse(EmployerSites.isFormDestination("https://fakesuperjob.ru/vakansii/ml-12345678.html", link))
        listOf("about:blank", "http://jobs.example.org/", "https://a@jobs.example.org/", "file:///a", "javascript:void(0)").forEach {
            assertFalse(EmployerSites.isFormDestination(job, it))
        }
    }
}
