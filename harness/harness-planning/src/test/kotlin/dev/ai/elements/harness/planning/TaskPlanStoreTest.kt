package dev.ai.elements.harness.planning

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TaskPlanStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun followUpInheritsPlanAndAssociatesOnlyChangedStepsWithNewRun() = runBlocking<Unit> {
        val first = TaskPlanStore(tmp.root, "../first", "one")
        val steps = listOf(PlanItem("a", "read"), PlanItem("b", "publish", activeForm = "publishing"))
        first.set(steps)
        val next = TaskPlanStore(tmp.root, "../first", "two")
        assertEquals(steps, next.get())
        Planning(next).tools().single { it.name == "update_task_status" }.execute(buildJsonObject {
            put("task_id", "a")
            put("status", "completed")
        })
        val reopened = TaskPlanStore(tmp.root, "../first", "three")
        assertEquals(TaskStatus.COMPLETED, reopened.get().first().status)
        assertEquals("two", reopened.executionFor("a"))
        assertEquals("one", reopened.executionFor("b"))
        assertNull(reopened.executionFor("absent"))
        val other = TaskPlanStore(tmp.root, "other", "two")
        assertTrue(other.get().isEmpty())
        other.set(steps)
        reopened.clear()
        assertTrue(first.get().isEmpty())
        assertEquals(steps, other.get())
        assertFalse(tmp.root.walk().any { it.name == "first" })
    }

    @Test
    fun independentHandlesSerializeGranularUpdates() = runBlocking<Unit> {
        List(10) { i ->
            async(Dispatchers.Default) {
                val planning = Planning(TaskPlanStore(tmp.root, "task", "run-$i"))
                planning.tools().single { it.name == "add_task" }.execute(buildJsonObject { put("content", "item-$i") })
            }
        }.awaitAll()
        val items = TaskPlanStore(tmp.root, "task", "later").get()
        assertEquals((0..9).map { "item-$it" }.toSet(), items.map { it.content }.toSet())
    }

    @Test
    fun rejectedUpdateAndCorruptFileDoNotReplaceStoredPlan() = runBlocking<Unit> {
        val store = TaskPlanStore(tmp.root, "task", "run")
        val step = PlanItem("id", "step")
        store.set(listOf(step))
        assertTrue(runCatching { store.set(listOf(step, step)) }.isFailure)
        assertEquals(listOf(step), store.get())
        val file = tmp.root.listFiles()!!.single()
        file.writeText("[")
        assertTrue(runCatching { store.set(listOf(PlanItem("other", "oops"))) }.isFailure)
        assertEquals("[", file.readText())
    }
}
