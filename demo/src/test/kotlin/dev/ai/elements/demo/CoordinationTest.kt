package dev.ai.elements.demo

import dev.ai.elements.harness.runtime.AgentTask
import org.junit.Assert.*
import org.junit.Test

class CoordinationTest {
    private val tasks = listOf(
        AgentTask("a", "room", "1", "local", "杭州天气", 1),
        AgentTask("b", "room", "2", "local", "杭州酒店", 2),
        AgentTask("c", "room", "3", "local", "上海酒店", 3),
    )

    @Test fun vagueReferencesNeverGuessTheMostRecentTask() {
        for (text in listOf("把刚才那个任务改成查机票", "追问：补充来源", "它的来源是什么？", "what about that task?")) {
            assertEquals(text, tasks, requireNotNull(coordinationIntent(text)).candidates(tasks))
        }
        assertEquals(2, requireNotNull(coordinationIntent("追问酒店：看下价格")).candidates(tasks).size)
        val edit = requireNotNull(coordinationIntent("把杭州天气的目标改为查明天的杭州天气"))
        assertTrue(edit.revise)
        assertEquals("查明天的杭州天气", edit.instruction)
        assertEquals("a", edit.candidates(tasks).single().id)
        assertTrue(requireNotNull(coordinationIntent("/revise missing | test")).candidates(tasks).isEmpty())
    }

    @Test fun failurePreviewExposesOnlyAnHttpStatus() {
        assertEquals("HTTP 400 · ", dev.ai.elements.demo.ui.httpStatus("HTTP 400: <html>private</html>"))
        assertNull(dev.ai.elements.demo.ui.httpStatus("HTTP 4000 private"))
        assertNull(dev.ai.elements.demo.ui.httpStatus("internal diagnostics"))
    }

    @Test fun ordinaryChatAndConsentStayOutOfTheCommandParser() {
        listOf("允许", "yes", "把这篇文章改成英文", "What is the weather?", "请解释怎么修改任务目标").forEach {
            assertNull(it, coordinationIntent(it))
        }
        assertTrue(wantsSummary("哪些任务失败了？"))
        assertFalse(wantsSummary("帮我汇总任务管理软件的特点"))
    }
}
