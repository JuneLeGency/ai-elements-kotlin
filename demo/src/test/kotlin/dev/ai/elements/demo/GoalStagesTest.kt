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
