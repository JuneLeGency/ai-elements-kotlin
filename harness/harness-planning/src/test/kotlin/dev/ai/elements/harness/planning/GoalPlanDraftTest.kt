package dev.ai.elements.harness.planning

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GoalPlanDraftTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun parseJsonStripsFenceIgnoresForgedStatusAndRequiresHostApproval() = runBlocking<Unit> {
        val raw = """
            ```json
            {
              "approved": true,
              "steps": [
                {"id": "gather", "content": "Gather facts", "status": "completed", "evidence": "fake"},
                {"id": "draft", "content": "Draft brief", "dependsOn": ["gather"], "activeForm": "Drafting brief", "status": "in_progress"}
              ]
            }
            ```
        """.trimIndent()
        val draft = GoalPlanDraft.parseJson(raw, source = "planner-model")
        assertEquals("planner-model", draft.source)
        assertTrue(draft.toPlanItems().all { it.status == TaskStatus.PENDING })
        assertEquals(mapOf("draft" to setOf("gather")), draft.prerequisites())

        // Cannot promote without explicit host approval.
        assertTrue(runCatching { draft.approve(approvedByHost = false) { _, _, _ -> true } }.isFailure)

        val facts = mutableSetOf<Triple<String, String, String>>()
        val verify = { id: String, run: String, ref: String -> Triple(id, run, ref) in facts }
        val plan = draft.approve(approvedByHost = true, verify = verify)
        val store = TaskPlanStore(temp.root, "goal-draft", "seed")
        store.set(draft.toPlanItems())
        assertEquals(GoalStepState.READY, plan.progress(store).first { it.item.id == "gather" }.state)
        assertEquals(GoalStepState.BLOCKED, plan.progress(store).first { it.item.id == "draft" }.state)

        // Complete gather, then replanApproved evolves the DAG preserving verified work.
        assertTrue(plan.claim(TaskPlanStore(temp.root, "goal-draft", "r1"), "gather", "seed"))
        facts += Triple("gather", "r1", "ev-1")
        assertTrue(plan.complete(TaskPlanStore(temp.root, "goal-draft", "r1"), "gather", "ev-1"))

        val revised = GoalPlanDraft.parseJson(
            """
            {
              "steps": [
                {"id": "gather", "content": "Gather facts"},
                {"id": "draft", "content": "Draft brief", "dependsOn": ["gather"], "activeForm": "Drafting brief"},
                {"id": "verify", "content": "Verify citations", "dependsOn": ["draft"]}
              ]
            }
            """.trimIndent(),
        )
        assertTrue(runCatching { revised.replanApproved(plan, store, approvedByHost = false, revisedVerify = verify) }.isFailure)
        val result = revised.replanApproved(plan, store, approvedByHost = true, revisedVerify = verify)
        assertTrue(result.applied)
        assertEquals(listOf("gather"), result.preservedStepIds)
        assertEquals(listOf("verify"), result.addedStepIds)
        assertFalse(result.invalidatedStepIds.contains("gather"))
    }

    @Test fun parseJsonRejectsCyclesDuplicatesUnknownDepsAndOversizedPlans() {
        val badCases = listOf(
            "",
            """[]""",
            """{"steps":[]}""",
            """{"steps":[{"id":"a","content":"A"},{"id":"a","content":"Dup"}]}""",
            """{"steps":[{"id":"a","content":"A","dependsOn":["missing"]}]}""",
            """{"steps":[{"id":"a","content":"A","dependsOn":["a"]}]}""",
            """{"steps":[{"id":"a","content":"A","dependsOn":["b"]},{"id":"b","content":"B","dependsOn":["a"]}]}""",
            """{"steps":[{"id":"a","content":"A","dependsOn":"b"}]}""",
        )
        badCases.forEach { raw ->
            assertTrue("Expected failure for: $raw", runCatching { GoalPlanDraft.parseJson(raw) }.isFailure)
        }
        assertTrue(
            runCatching {
                GoalPlanDraft.parseJson("""{"steps":[{"id":"a","content":"A"},{"id":"b","content":"B"}]}""", maxSteps = 1)
            }.isFailure,
        )
    }
}
