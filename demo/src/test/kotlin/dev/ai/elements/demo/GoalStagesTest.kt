package dev.ai.elements.demo

import dev.ai.elements.core.chat.ChatEvent
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class GoalStagesTest {
    private val inputs = listOf("RIVER73 at 10", "PINE42 at 12")
    private val valid = """{"accepted":true,"answer":"First RIVER73, then PINE42","evidence":["RIVER73","PINE42"],"next":"Check weather"}"""

    @Test fun finalRequiresEveryOriginalQuoteInOrderAndARealSuggestion() {
        assertEquals("Check weather", checkStage(valid, inputs, true).next)
        for (bad in listOf(
            valid.replace("true", "false"), valid.replace("true", "\"true\""),
            valid.replace("\"RIVER73\",", ""), valid.replace("\"RIVER73\"", "\"not in source\""),
            valid.replace("\"PINE42\"", "\"P\""), valid.replace("Check weather", ""),
            valid.replace("Check weather", "x".repeat(121)), valid.replace("First RIVER73, then PINE42", ""),
            valid.dropLast(1) + ""","runTool":"send"}""",
        )) assertTrue(runCatching { checkStage(bad, inputs, true) }.isFailure)
        assertTrue(runCatching { checkStage(valid, inputs.reversed(), true) }.isFailure)
        assertTrue(runCatching { checkStage(valid, inputs, false) }.isFailure)
        assertTrue(checkStage(valid.replace("Check weather", ""), inputs, false).next.isEmpty())
    }

    @Test fun unsupportedSourceFilenameCannotBecomeAnActionEvenWithAnAcceptedAnswer() = runBlocking {
        val reports = listOf("RIVER73 PeriodicWorkRequest.kt", "PINE42")
        for (name in listOf("PeriodicWorkRequest.java", "PeriodicWorkRequest.kt", "WorkRequest.kt")) {
            val candidate = valid.replace("Check weather", "Open $name")
            val events = reviewedStage("compare", reports, emptyList(), "Next", { true }) { rules, _ ->
                flowOf(ChatEvent.TextDelta("x", if ("INDEPENDENT_CHECK" in rules) """{"verdict":"accept"}""" else candidate))
            }.toList().filterIsInstance<ChatEvent.TextDelta>()
            assertTrue(events.any { it.id == "checked" })
            assertEquals(name == "PeriodicWorkRequest.kt", events.any { it.id == "next-action" })
            assertEquals(name == "PeriodicWorkRequest.kt", events.any { it.id == "next-label" })
        }
    }

    @Test fun rejectionDoesNotStreamTheDraftOrLoseUsage() = runBlocking<Unit> {
        val usage = ChatEvent.Usage(17, 10)
        val seen = mutableListOf<ChatEvent>()
        val invalid = flowOf(usage, ChatEvent.TextDelta("a", valid.replace("true", "false")), ChatEvent.Finish)
        assertTrue(runCatching { invalid.checkedStage(inputs, true, "Next").toList(seen) }.isFailure)
        assertEquals(listOf(usage), seen)
        val good = flowOf(ChatEvent.TextDelta("a", valid.take(11)), ChatEvent.TextDelta("b", valid.drop(11)), ChatEvent.Finish)
        val result = good.checkedStage(inputs, true, "Next").toList()
        assertEquals("Check weather", result.filterIsInstance<ChatEvent.TextDelta>().single { it.id == "next-action" }.delta)
        assertSame(ChatEvent.Finish, result.last())
    }

    @Test fun revisedRunNeverPublishesFirstCandidateOrExposesNotesToTheReviewer() = runBlocking<Unit> {
        var drafts = 0
        var reviews = 0
        val original = reviewPrompt("private-note", inputs, "preference")
        val events = reviewedStage("Compare", inputs, listOf(original), "Next", { true }) { rules, history ->
            val text = if (rules.contains("INDEPENDENT_CHECK")) {
                val visible = history.single().text
                assertFalse(visible.contains("private-note"))
                assertFalse(visible.contains("Check weather"))
                if (++reviews == 1) """{"verdict":"revise"}""" else """{"verdict":"accept"}"""
            } else {
                assertEquals(original, history.single())
                if (++drafts == 1) valid.replace("First RIVER73, then PINE42", "wrong") else valid
            }
            flowOf(ChatEvent.TextDelta("x", text), ChatEvent.Usage(10, 5), ChatEvent.Finish)
        }.toList()
        assertEquals(2, drafts)
        assertEquals(2, reviews)
        assertEquals(listOf("PREPARE", "CHECK", "REVISE", "RECHECK", "REVISED"),
            events.filterIsInstance<ChatEvent.Data>().map { it.data.toString().trim('"') })
        assertEquals(4, events.filterIsInstance<ChatEvent.Usage>().size)
        val result = events.filterIsInstance<ChatEvent.TextDelta>().joinToString { it.delta }
        assertFalse("wrong" in result)
        assertTrue("RIVER73" in result && "Check weather" in result)
        assertTrue(runCatching { verdict("""{"verdict":"accept","tool":"write"}""") }.isFailure)
        assertTrue(runCatching { verdict("""{"verdict":"maybe"}""") }.isFailure)
    }

    @Test fun brokenQuotationUsesOneRepairAndStillRequiresIndependentVerification() = runBlocking {
        val calls = mutableListOf<String>()
        val events = reviewedStage("compare", inputs, emptyList(), "Next", { true }) { rules, _ ->
            calls += rules
            val text = when (calls.size) {
                1 -> valid.replace("PINE42", "fabricated")
                2 -> valid
                else -> """{"verdict":"accept"}"""
            }
            flowOf(ChatEvent.TextDelta("x", text), ChatEvent.Usage(3, 1))
        }.toList()
        assertEquals(listOf(true, true, false), calls.map { it.contains("FINAL_REVIEW") })
        assertTrue(calls.last().contains("INDEPENDENT_CHECK"))
        assertEquals(3, events.filterIsInstance<ChatEvent.Usage>().size)
        assertFalse(events.toString().contains("fabricated"))
        assertTrue(events.toString().contains("REVISED"))
    }

    @Test fun refusalAndRepeatedBadEvidenceNeverDeliverOrUseMoreThanTwoDrafts() = runBlocking {
        for ((bad, count, marker) in listOf(
            Triple(valid.replace("true","false"), 1, "UNSUPPORTED"),
            Triple(valid.replace("PINE42", "invented"), 2, "INVALID")
        )) {
            var calls = 0
            val events = mutableListOf<ChatEvent>()
            assertTrue(runCatching {
                reviewedStage("compare", inputs, emptyList(), "Next", { true }) { _, _ ->
                    calls++
                    flowOf(ChatEvent.TextDelta("x", bad))
                }.toList(events)
            }.isFailure)
            assertEquals(count, calls)
            assertTrue(events.none { it is ChatEvent.TextDelta })
            assertEquals(marker, (events.last() as ChatEvent.Data).data.toString().trim('"'))
        }
    }

    @Test fun malformedVerdictLeavesOnlyAFailureMarkerAndNeverTheCandidate() = runBlocking<Unit> {
        val seen = mutableListOf<ChatEvent>()
        val failure = runCatching {
            reviewedStage("compare", inputs, emptyList(), "Next", { true }) { rules, _ ->
                flowOf(ChatEvent.TextDelta("x", if ("INDEPENDENT_CHECK" in rules) "invalid" else valid))
            }.toList(seen)
        }
        assertTrue(failure.isFailure)
        assertTrue(seen.none { it is ChatEvent.TextDelta })
        assertEquals("INVALID", (seen.last() as ChatEvent.Data).data.toString().trim('"'))
        assertFalse("RIVER73" in seen.toString())
    }

    @Test fun tomorrowIsLocalNineAcrossMidnightYearChangeAndDst() {
        for ((source, expected) in listOf(
            "2026-12-31T23:59:58+08:00[Asia/Shanghai]" to "2027-01-01T09:00+08:00[Asia/Shanghai]",
            "2026-03-07T21:00-05:00[America/New_York]" to "2026-03-08T09:00-04:00[America/New_York]",
            "2026-10-31T21:00-04:00[America/New_York]" to "2026-11-01T09:00-05:00[America/New_York]",
        )) {
            val now = ZonedDateTime.parse(source)
            assertEquals(ZonedDateTime.parse(expected).toInstant().toEpochMilli(),
                nextGoalMorning(now.toInstant().toEpochMilli(), ZoneId.of(now.zone.id)))
        }
    }
}
