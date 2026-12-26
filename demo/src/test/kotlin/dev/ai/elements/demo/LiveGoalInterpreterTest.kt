package dev.ai.elements.demo

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.harness.model
import dev.ai.elements.harness.planning.GoalAssessment
import dev.ai.elements.harness.planning.GoalInterpreter
import dev.ai.elements.harness.planning.TaskPlanStore
import dev.ai.elements.harness.planning.prepareGoal
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The model sees only tool descriptions. Expected selections are test assertions, not routing hints. */
class LiveGoalInterpreterTest {
    @get:Rule val temp = TemporaryFolder()

    private fun scenario(goal: String, wanted: Set<String>, expected: GoalAssessment) = runBlocking<Unit> {
        assumeTrue(System.getenv("LIVE_GOAL_INTERPRETER") == "1")
        val url = requireNotNull(System.getenv("LIVE_OPENAI_BASE_URL"))
        require(url.matches(Regex("""http://127\.0\.0\.1:[0-9]+/v1""")))
        val model = requireNotNull(System.getenv("LIVE_OPENAI_MODEL"))
        val backend = ProviderProfile("local", "Local", ProviderKind.OPENAI, url, model, useTools = true)
            .model().backend(emptyList(), "", ToolApprover { false })
        val reads = ConcurrentHashMap.newKeySet<String>()
        val receipts = ConcurrentHashMap<Pair<String, String>, String>()
        fun tool(key: String, purpose: String, answer: String) = object : AgentTool {
            override val name = key
            override val description = purpose
            override val parameters = buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {}
                put("additionalProperties", false)
            }
            override suspend fun execute(arguments: JsonObject): String {
                check(arguments.isEmpty() && reads.add(key))
                return answer
            }
        }
        val available = listOf(
            tool("inventory", "Read available projector and microphone counts at Cedar Hall",
                "Cedar Hall has 2 projectors and 4 microphones available."),
            tool("transit", "Read last shuttle departure from Cedar Hall",
                "The last shuttle from Cedar Hall departs at 21:45."),
            tool("capacity", "Read Cedar Hall maximum audience size", "Cedar Hall has 120 seats."),
            tool("bulletin", "Read the current published seating limit for Cedar Hall",
                "The published limit for Cedar Hall is 80 seats."),
        )
        var requests = 0
        val interpreter = GoalInterpreter(ChatBackend { history ->
            requests++
            backend.stream(history)
        }, available, { true }, {}, maxSteps = 4)
        withTimeout(90_000) {
            val draft = requireNotNull(interpreter.interpret(goal))
            val selected = draft.steps.map { interpreter.read(it).tool }
            assertEquals("Selected tools", wanted.sorted(), selected.sorted())
            val flow = TaskPlanStore(temp.root, "venue", "session").prepareGoal(
                authorized = { true },
                approve = { it.steps == draft.steps && it.steps.all { step -> interpreter.read(step).arguments.isEmpty() } },
                verify = { id, run, ref -> ref == run && receipts.containsKey(id to run) },
            ) { draft }
            val execution = flow.execute(2, 4) { job ->
                val output = interpreter.execute(job, { it.arguments.isEmpty() }, ToolApprover { false }) {}
                receipts[job.item.id to job.runId] = requireNotNull(output)
                job.runId
            }
            assertTrue(execution.completed)
            assertEquals(wanted, reads)
            val assessment = interpreter.assess(goal, flow, { id, run -> receipts[id to run] }) {
                it.size == wanted.size && it.values.all(String::isNotBlank)
            }
            println("GOAL_EVAL $expected $assessment $requests ${reads.sorted()}")
            assertEquals(expected, assessment)
            assertEquals(2, requests)
        }
    }

    @Test fun mixedVenue() = scenario(
        "查一下 Cedar Hall 场馆系统记录的最大观众数、可用投影仪和麦克风数量。无需查公告或交通。",
        setOf("capacity", "inventory"), GoalAssessment.SUPPORTED)

    @Test fun shuttleOnly() = scenario(
        "Find the last shuttle departure time from Cedar Hall.",
        setOf("transit"), GoalAssessment.SUPPORTED)

    @Test fun conflictingSeats() = scenario(
        "Verify that the maximum audience size in the Cedar Hall venue system agrees with the published bulletin limit.",
        setOf("capacity", "bulletin"), GoalAssessment.CONFLICT)
}
