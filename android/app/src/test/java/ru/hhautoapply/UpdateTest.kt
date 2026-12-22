package ru.hhautoapply

import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class UpdateTest {
    @Test fun borderlineReviewIsCappedAndNeverOverridesExclusions() {
        val filter = SiteFilter(listOf("ml","data scientist"), listOf("junior","бизнес-аналитик"), 1, true)
        assertTrue(filter.reject("a","Junior ML", true)!!.contains("junior"))
        assertNotNull(filter.reject("b","Продавец",false))
        assertNull(filter.reject("c","Аналитик антифрода",false))
        assertTrue(filter.borderline("c"))
        assertNull(filter.reject("c","Аналитик антифрода",false))
        assertNotNull(filter.reject("c","Бизнес-аналитик",true))
        assertTrue(filter.reject("d","Исследователь",false)!!.contains("лимит"))
        assertNull(filter.reject("e","ML инженер",false))
        assertFalse(filter.borderline("e"))
        assertNotNull(SiteFilter(listOf("ml"), emptyList(), 0,true).reject("x","Аналитик",true))
        assertNotNull(SiteFilter(listOf("ml"), emptyList(), 12,false).reject("x","Аналитик",true))
    }

    @Test fun repeatedClicksSurviveScrollButRespectEditsAndDistinctCells() {
        val steps = StepProgress()
        val snap = JSONObject().put("text","Form").put("url","https://geekjob.ru")
        val cell = JSONObject().put("qa","cell").put("id","e14")
        repeat(2) {
            assertFalse(steps.repeated(snap,"click",cell,""))
            repeat(4) { steps.repeated(snap.put("scroll", it*600),"scroll",null,"down") }
        }
        assertFalse(steps.repeated(snap,"click",cell.put("id","e15"),""))
        assertTrue(steps.repeated(snap,"click",cell.put("id","e14"),"button"))
        assertFalse(steps.repeated(snap.put("text","New question"),"click",cell,""))
    }

    @Test fun watchdogCancelsStuckSubmissionOnce() = runBlocking {
        var submits = 0
        var cancelled = false
        val result = watchProgress({false}, {"same"}, 100, 10) {
            submits++
            try { delay(2000); "sent" } finally { cancelled = true }
        }
        assertNull(result)
        assertTrue(cancelled)
        assertEquals(1, submits)
    }

    @Test fun humanPauseAndActualProgressAreNotTimeouts() = runBlocking {
        var human = true
        var state = 1
        assertEquals("sent", watchProgress({human}, {state.toString()}, 200, 10) {
            delay(280)
            human = false
            repeat(4) { delay(75); state++ }
            "sent"
        })
    }

    @Test fun unresponsiveWebviewCannotStopTimeout() = runBlocking {
        val result = withTimeout(1500) {
            watchProgress({false}, { delay(3000); "stuck" }, 100, 15) { delay(2500); "sent" }
        }
        assertNull(result)
    }

    @Test fun parentCancellationIsNotATimeout() = runBlocking {
        var continued = false
        val agent = launch {
            watchProgress({false}, {"idle"}, 1000, 10) { delay(3000); "sent" }
            continued = true
        }
        delay(30)
        agent.cancelAndJoin()
        assertFalse(continued)
    }
}
