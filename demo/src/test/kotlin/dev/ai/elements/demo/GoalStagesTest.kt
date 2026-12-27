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
