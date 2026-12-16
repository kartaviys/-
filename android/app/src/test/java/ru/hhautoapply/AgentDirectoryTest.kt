package ru.hhautoapply

import org.junit.Assert.*
import org.junit.Test

class AgentDirectoryTest {
    @Test fun everyAgentIsReachableInExactlyOneFolder() {
        val groups = AgentDirectory.groups.values.flatten()
        val listed = groups.flatMap { AgentDirectory.entries(it) }
        assertEquals(AgentDirectory.agents.size, listed.size)
        assertEquals(listed.size, listed.map { it.key }.distinct().size)
        val russian = AgentDirectory.entries(AgentDirectory.RUSSIA).map { it.key }
        val foreign = AgentDirectory.entries(AgentDirectory.ABROAD).map { it.key }
        assertTrue(russian.containsAll(listOf("hh","habr","getmatch_site","ods_tg","yandex","tbank","sber","geekjob")))
        assertTrue(foreign.containsAll(listOf("linkedin","indeed","wellfound","builtin","foundit_ae",
            "eurotechjobs","nofluff","yc","bayt","relocate","indeed_ca","indeed_mx","indeed_br")))
        assertTrue(russian.intersect(foreign.toSet()).isEmpty())
        assertEquals("linkedin_agent", AgentDirectory.entries(Sites.G_WORLD).single { it.key == "linkedin" }.channel)
        assertEquals(Sites.G_UAE, Sites.featured.group)
        assertEquals("foundit_ae", Sites.featured.key)
    }

    @Test fun regionalSearchAndPagination() {
        val jobs = Sites.featured
        assertEquals("https://www.founditgulf.com/search/data-scientist-jobs-in-uae", jobs.search("Data Scientist", 0))
        assertEquals("https://www.founditgulf.com/search/data-scientist-jobs-in-uae-2", jobs.search("Data Scientist", 1))
        assertEquals("https://nofluffjobs.com/?criteria=keyword%3Ddata%20scientist&page=2",
            Sites.byKey("nofluff")!!.search("data scientist", 1))
        assertEquals("https://www.eurotechjobs.com/job_search/keyword/ML%20%26%20AI",
            Sites.byKey("eurotechjobs")!!.search("ML & AI", 0))
        for (country in listOf("ca","mx","br")) {
            assertEquals("https://$country.indeed.com/jobs?q=ML%20Engineer&start=10",
                Sites.byKey("indeed_$country")!!.search("ML Engineer", 1))
        }
    }

    @Test fun matchesOnlyJobDetailsWithExpectedId() {
        val samples = listOf(
            Triple("foundit_ae","https://www.founditgulf.com/job/data-scientist-aiq-abu-dhabi-70300121","70300121"),
            Triple("eurotechjobs","https://www.eurotechjobs.com/job_display/300191/Senior_Machine_Learning","300191"),
            Triple("nofluff","https://nofluffjobs.com/pl/job/data-scientist-wroclaw?ref=jobs","data-scientist-wroclaw"),
            Triple("yc","https://www.ycombinator.com/companies/infer/jobs/1DhbYdF-applied-ai-engineer","1DhbYdF"),
            Triple("indeed_ca","https://ca.indeed.com/viewjob?jk=ba8081f54300f383","ba8081f54300f383"),
            Triple("indeed_mx","https://mx.indeed.com/viewjob?jk=307e926e6a7c6be6","307e926e6a7c6be6"),
            Triple("indeed_br","https://br.indeed.com/viewjob?jk=8ba3d0eae54fb8d3","8ba3d0eae54fb8d3")
        )
        for ((key, url, id) in samples) {
            val def = Sites.byKey(key)!!
            assertTrue(key, def.strict && def.accepts(url, id))
            assertFalse(def.accepts(url, "wrong"))
            assertFalse(def.accepts("https://example.org/redirect?next=$url", id))
            assertFalse(def.accepts(def.search("engineer", 0), id))
        }
    }

    @Test fun duplicateKeysIncludeOtherRegionalProfiles() {
        assertTrue(Sites.relatedKeys("indeed_ca").containsAll(listOf("indeed","indeed_ae","indeed_mx","indeed_br")))
        assertEquals(Sites.relatedKeys("getmatch_site"), Sites.relatedKeys("getmatch"))
        assertEquals(listOf("yc"), Sites.relatedKeys("yc"))
    }
}
