package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.agent.runTool
import dev.ai.elements.core.model.SourcePart
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.model.DataPart
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test

class TaskRouterTest {
    private val store = object : TaskStore {
        override suspend fun load() = emptyList<AgentTask>()
        override suspend fun save(tasks: List<AgentTask>) = Unit
    }

    @Test fun backgroundDelegationReplaysExactAssignmentsAndFreezesThePlanAcrossTurns() = runTest {
        var executions = 0
        val saved = object : TaskStore {
            var data = emptyList<AgentTask>()
            override suspend fun load() = data
            override suspend fun save(tasks: List<AgentTask>) { data = tasks }
        }
        fun engine() = TaskRuntime(backgroundScope, saved) { _, _ -> ChatBackend { flow {
            executions++
            emit(ChatEvent.TextDelta("a", "private output"))
        } } }
        var runtime = engine()
        fun router() = TaskRouter(runtime, scopedReceiptIds = true)
        var parent = router()
        var authorized = true
        var worker = TaskAgent("worker", "Check", "private-route")
        val ids = mutableListOf<String>()
        fun inputs(goal: String) = buildJsonObject { put("agent_name", "worker"); put("task", goal) }
        suspend fun send(messageId: String, goals: List<String>) {
            val tool = parent.backgroundCapability("room", listOf(worker)) { _, _ -> authorized }.tools().single()
            val backend = ChatBackend { flow {
                kotlinx.coroutines.coroutineScope {
                    goals.map { goal -> async { tool.execute(inputs(goal)) } }.forEach {
                        val output = it.await()
                        assertFalse("private" in output)
                        ids += output.substringBefore(" · ")
                    }
                }
                emit(ChatEvent.Finish)
            } }
            parent.withTaskContext("room", backend) { false }
                .stream(listOf(Message(messageId, Role.USER, listOf(TextPart("p", "compare"))))).toList()
        }
        send("m", listOf("first", "first", "second"))
        assertEquals(2, runtime.tasks.value.size)
        assertEquals(ids.first(), ids[1])
        assertNotEquals(ids.first(), ids[2])
        runtime.tasks.value.forEach { runtime.await(it.id, it.runId) }
        assertEquals(2, executions)
        runtime = engine()
        parent = router()
        send("m", listOf("second", "first"))
        assertEquals(ids[2], ids[3])
        assertEquals(ids[0], ids[4])
        assertTrue(runCatching { send("m", listOf("rewritten")) }.isFailure)
        worker = worker.copy(key = "replacement")
        assertTrue(runCatching { send("m", listOf("first")) }.isFailure)
        authorized = false
        assertTrue(runCatching { send("m", listOf("first")) }.isFailure)
        assertEquals(2, runtime.tasks.value.size)
        assertEquals(2, executions)
        authorized = true
        send("m2", listOf("first"))
        assertEquals(3, runtime.tasks.value.size)
    }

    @Test fun replaySafeDelegationRequiresItsOwnParentAndHonorsTheDistinctAssignmentLimit() = runTest {
        val runtime = TaskRuntime(backgroundScope, store) { _, _ -> ChatBackend { flowOf(ChatEvent.Finish) } }
        val router = TaskRouter(runtime)
        val agents = listOf(TaskAgent("worker", "Check"))
        val tool = router.backgroundCapability("chat", agents, maxAssignments = 1) { _, _ -> true }.tools().single()
        suspend fun invoke(text: String) = tool.execute(buildJsonObject {
            put("agent_name", "worker")
            put("task", text)
        })
        assertTrue(runCatching { invoke("A") }.isFailure)
        val history = listOf(Message("origin", Role.USER, listOf(TextPart("part", "request"))))
        val wrong = ChatBackend { flow { invoke("A"); emit(ChatEvent.Finish) } }
        assertTrue(runCatching { router.withTaskContext("foreign", wrong).stream(history).toList() }.isFailure)
        assertTrue(runCatching { TaskRouter(runtime).withTaskContext("chat", wrong).stream(history).toList() }.isFailure)
        assertTrue(runtime.tasks.value.isEmpty())
        val parent = ChatBackend { flow {
            val original = invoke("A")
            assertTrue("Already accepted" in invoke(" A "))
            assertTrue("QUEUED" in original)
            assertTrue(runCatching { invoke("B") }.isFailure)
            emit(ChatEvent.Finish)
        } }
        router.withTaskContext("chat", parent).stream(history).toList()
        assertEquals("A", runtime.tasks.value.single().goal)
    }

    @Test fun competingParentCannotExtendAnInFlightPlanOrClaimItsFollowUp() = runTest {
        val runtime = TaskRuntime(backgroundScope, store) { _, _ -> ChatBackend { flowOf(ChatEvent.TextDelta("a", "done")) } }
        val router = TaskRouter(runtime, scopedReceiptIds = true)
        val tool = router.backgroundCapability("room", listOf(TaskAgent("worker", "Read"))) { _, _ -> true }.tools().single()
        suspend fun delegate(goal: String) = tool.execute(buildJsonObject {
            put("agent_name", "worker")
            put("task", goal)
        })
        val admitted = CompletableDeferred<Unit>()
        val continuePlan = CompletableDeferred<Unit>()
        val history = listOf(Message("same", Role.USER, listOf(TextPart("p", "compare"))))
        val first = async {
            router.withTaskContext("room", ChatBackend { flow {
                delegate("A")
                admitted.complete(Unit)
                continuePlan.await()
                delegate("B")
                emit(ChatEvent.Finish)
            } }).stream(history).toList()
        }
        admitted.await()
        val original = runtime.tasks.value.single()
        runtime.await(original.id, original.runId)
        assertTrue(runtime.followUp(original.id, original.runId, "follow-up"))
        val later = runtime.tasks.value.single()
        runtime.await(later.id, later.runId)
        router.withTaskContext("room", ChatBackend { flow {
            val receipt = delegate("A")
            assertTrue(original.runId in receipt)
            assertFalse(later.runId in receipt)
            assertTrue(runCatching { delegate("C") }.isFailure)
            emit(ChatEvent.Finish)
        } }).stream(history).toList()
        continuePlan.complete(Unit)
        first.await()
        assertEquals(listOf("A", "B"), runtime.tasks.value.map { it.messages.first().text })
    }

    @Test fun detachStopsOnlyTheRightWaitAndNeverRestartsTheWorker() = runTest {
        val release = CompletableDeferred<Unit>()
        var executions = 0
        val runtime = TaskRuntime(backgroundScope, store) { _, _ ->
            ChatBackend { flow { executions++; release.await(); emit(ChatEvent.TextDelta("t", "done")) } }
        }
        val router = TaskRouter(runtime)
        val first = async { router.dispatch("a", "worker", "first", 30_000) }
        val second = async { router.dispatch("b", "worker", "second", 30_000) }
        testScheduler.runCurrent()
        assertEquals(setOf("a", "b"), router.waitingConversations.value)
        assertTrue(router.detach("a"))
        assertFalse(router.detach("a"))
        assertTrue(first.await().isActive)
        assertFalse(second.isCompleted)
        release.complete(Unit)
        assertEquals(AgentTaskStatus.COMPLETED, second.await().status)
        testScheduler.runCurrent()
        assertEquals(2, executions)
        val posted = runtime.tasks.value.single { it.conversationId == "a" }
        val inline = runtime.tasks.value.single { it.conversationId == "b" }
        assertTrue(posted.unread && !posted.reportedInline)
        assertTrue(inline.reportedInline && !inline.unread)
        assertFalse(runtime.tasks.value.any { it.inlinePending })
        assertTrue(router.waitingConversations.value.isEmpty())
    }

    @Test fun perRequestWaitKeepsTheRoutePinnedAndRejectsBeforeAdmission() = runTest {
        val runtime = TaskRuntime(backgroundScope, store) { _, _ ->
            ChatBackend { flow { emit(ChatEvent.TextDelta("t", "worker reply")) } }
        }
        val router = TaskRouter(runtime)
        val worker = TaskAgent("research", "facts", "private-route")
        val capability = router.capability("owner", listOf(worker)) { agent, goal ->
            assertEquals(worker, agent)
            when (goal) {
                "quick" -> 500L
                "later" -> 0L
                "invalid" -> -1L
                else -> null
            }
        }
        val tool = capability.tools().single()
        suspend fun delegate(goal: String) = tool.execute(buildJsonObject {
            put("agent_name", worker.name)
            put("task", goal)
        })
        assertTrue(runCatching { delegate("revoked") }.isFailure)
        assertTrue(runCatching { delegate("invalid") }.isFailure)
        assertTrue(runtime.tasks.value.isEmpty())
        assertFalse("worker reply" in delegate("later"))
        assertTrue("worker reply" in delegate("quick"))
        assertEquals(listOf("later", "quick"), runtime.tasks.value.map { it.goal })
        assertTrue(runtime.tasks.value.all { it.agent == worker.key && it.conversationId == "owner" })
        assertFalse(runtime.tasks.value.first().reportedInline)
        assertTrue(runtime.tasks.value.last().reportedInline)
        assertFalse("private-route" in capability.instructions.orEmpty())
    }

    @Test fun delegateUsesHostRouteAndBoundsContextToTheOrigin() = runTest {
        val runtime = TaskRuntime(backgroundScope, store) { _, _ ->
            ChatBackend { flow { emit(ChatEvent.TextDelta("t", "answer")) } }
        }
        val router = TaskRouter(runtime)
        val agents = listOf(TaskAgent("research", "look up facts", "pinned-key"))
        val desk = router.capability("a", agents, 100)
        val result = desk.tools().single().execute(buildJsonObject {
            put("agent_name", "research")
            put("task", "check the forecast")
        })
        assertTrue(result.contains("answer"))
        assertEquals("pinned-key", runtime.tasks.value.single().agent)
        assertNull(desk.context())
        assertFalse(desk.instructions!!.contains("check the forecast"))
        assertTrue(result.contains(runtime.tasks.value.single().runId))
        assertTrue(runtime.tasks.value.single().reportedInline)
        assertFalse(runtime.tasks.value.single().unread)
    }

    @Test fun cancellingTheParentDoesNotSwallowTheBackgroundResult() = runTest {
        val gate = CompletableDeferred<Unit>()
        val runtime = TaskRuntime(this, store) { _, _ ->
            ChatBackend { flow { gate.await(); emit(ChatEvent.TextDelta("t", "report")) } }
        }
        val router = TaskRouter(runtime)
        val waiting = async { router.dispatch("parent", "agent", "collect", 30_000) }
        testScheduler.runCurrent()
        assertTrue(runtime.tasks.value.single().inlinePending)
        waiting.cancel()
        waiting.join()
        gate.complete(Unit)
        testScheduler.advanceUntilIdle()
        val task = runtime.tasks.value.single()
        assertTrue(task.unread)
        assertFalse(task.inlinePending)
        assertFalse(task.reportedInline)
        assertTrue(router.waitingConversations.value.isEmpty())
    }

    @Test fun unevenReportsCanShareFourPagesButNeverBorrowAFifth() = runTest {
        val runtime = TaskRuntime(this, store) { task, _ ->
            ChatBackend { flowOf(ChatEvent.TextDelta("a", "x".repeat(task.goal.toInt()) + "end")) }
        }
        val router = TaskRouter(runtime)
        val sources = listOf(12000, 3, 6000).map { router.dispatch("room", "worker", it.toString(), 1000) }
        val reader = router.resultReader("room") { true }
        val prompt = listOf(Message("p", Role.USER, listOf(TextPart("p", "check"))))
        var starts = 0
        suspend fun run(short: AgentTask): List<ChatEvent> {
            val selected = listOf(sources[0], short)
            val plan = TaskDependencies.capture("room", selected)
            val backend = ChatBackend { flow {
                starts++
                for (source in selected) {
                    val args = buildJsonObject { put("taskId", source.id); put("runId", source.runId) }
                    var count = 0
                    do {
                        val page = Json.parseToJsonElement(reader.execute(args)).jsonObject
                        count++
                    } while (page.getValue("resultTruncated").jsonPrimitive.content == "true")
                    assertEquals(if (source == selected.first()) 3 else 1, count)
                }
                assertTrue(router.hasReadResults(plan))
                emit(ChatEvent.Finish)
            } }
            return router.withRequiredResultPages(plan, backend, 3, 4) { true }.stream(prompt).toList()
        }
        assertEquals(listOf(ChatEvent.Finish), run(sources[1]))
        val overflow = runCatching { run(sources[2]) }.exceptionOrNull() as dev.ai.elements.core.chat.ChatBackendException
        assertTrue(overflow.resultPageBudgetExceeded)
        assertNull(overflow.classifyReadFailure())
        assertFalse(dev.ai.elements.core.chat.ChatBackendException(overflow.message.orEmpty()).resultPageBudgetExceeded)
        assertEquals(1, starts)
    }

    @Test fun completeReadsNeedEveryPageBeforeAnyAnswerAndKeepAllPagesOutOfHistory() = runTest {
        val text = "x".repeat(5999) + "😀private-tail"
        val runtime = TaskRuntime(this, store) { _, _ -> ChatBackend { flowOf(ChatEvent.TextDelta("a", text)) } }
        val router = TaskRouter(runtime)
        val task = router.dispatch("room", "worker", "long", 1000)
        val plan = TaskDependencies.capture("room", listOf(task))
        val reader = router.resultReader("room") { true }
        val args = buildJsonObject { put("taskId", task.id); put("runId", task.runId) }
        val prompt = listOf(Message("p", Role.USER, listOf(TextPart("p", "check"))))
        fun run(all: Boolean) = router.withRequiredResultPages(plan, ChatBackend { flow {
            val first = reader.execute(args)
            emit(ChatEvent.ToolOutput("r1", first))
            assertFalse(router.hasReadResults(plan))
            emit(ChatEvent.TextDelta("x", "guess"))
            if (all) {
                val last = reader.execute(args)
                emit(ChatEvent.ToolOutput("r2", last))
                val pages = listOf(first, last).map { Json.parseToJsonElement(it).jsonObject }
                assertEquals(text, pages.joinToString("") { it.getValue("result").jsonPrimitive.content })
                assertEquals(listOf("true", "false"), pages.map { it.getValue("resultTruncated").jsonPrimitive.content })
                assertTrue(router.hasReadResults(plan))
                assertTrue("unavailable" in reader.execute(args))
                emit(ChatEvent.TextDelta("x", "verified"))
            }
            emit(ChatEvent.Finish)
        } }, maxPagesPerResult = 2) { true }.stream(prompt)
        val events = mutableListOf<ChatEvent>()
        assertTrue(runCatching { run(false).toList(events) }.exceptionOrNull() is dev.ai.elements.core.chat.ChatBackendException)
        assertEquals(1, events.size)
        val oversized = router.withRequiredResultPages(plan, ChatBackend { error("unexpected inference") }, 1) { true }
        assertTrue(runCatching { oversized.stream(prompt).toList() }.exceptionOrNull() is dev.ai.elements.core.chat.ChatBackendException)
        val complete = run(true).toList()
        assertEquals(listOf(ChatEvent.TextDelta("x", "verified")), complete.filterIsInstance<ChatEvent.TextDelta>())
        assertEquals(2, complete.filterIsInstance<ChatEvent.ToolOutput>().size)
        assertFalse("private-tail" in complete.toString() || "xxxx" in complete.toString())
    }

    @Test fun secondPageRequiresTheSameLiveGrantAndCannotAppearAfterRevocation() = runTest {
        val runtime = TaskRuntime(this, store) { _, _ ->
            ChatBackend { flowOf(ChatEvent.TextDelta("a", "x".repeat(6000) + "private-tail")) }
        }
        val router = TaskRouter(runtime)
        val task = router.dispatch("room", "worker", "long", 1000)
        val plan = TaskDependencies.capture("room", listOf(task))
        val args = buildJsonObject { put("taskId", task.id); put("runId", task.runId) }
        var granted = true
        val reader = router.resultReader("room") { granted }
        var refused = false
        val backend = ChatBackend { flow {
            val first = reader.execute(args)
            assertFalse("private-tail" in first)
            granted = false
            refused = "unavailable" in reader.execute(args)
            assertFalse(router.hasReadResults(plan))
            emit(ChatEvent.TextDelta("a", "guess"))
            emit(ChatEvent.Finish)
        } }
        for (limit in listOf(0, 5)) assertTrue(runCatching {
            router.withRequiredResultPages(plan, backend, limit) { true }
        }.exceptionOrNull() is IllegalArgumentException)
        val results = mutableListOf<ChatEvent>()
        val stream = router.withRequiredResultPages(plan, backend, 2) { true }
        assertTrue(runCatching { stream.stream(listOf(Message("u", Role.USER, listOf(TextPart("p", "check")))))
            .toList(results) }.isFailure)
        assertTrue(refused)
        assertTrue(results.isEmpty())
    }

    @Test fun readEvidenceIsTurnScopedAndRequiresDistinctLivePinnedRuns() = runTest {
        val runtime = TaskRuntime(this, store) { _, _ -> ChatBackend { flowOf(ChatEvent.TextDelta("a", "answer")) } }
        val router = TaskRouter(runtime)
        val another = TaskRouter(runtime)
        val tasks = listOf("first", "second").map { router.dispatch("room", "worker", it, 1000) }
        val plan = TaskDependencies.capture("room", tasks)
        val stale = TaskDependencies.capture("room", listOf(tasks.first().copy(runId = "old")))
        var granted = true
        val reader = router.resultReader("room") { granted }
        suspend fun read(row: AgentTask) = reader.execute(buildJsonObject {
            put("taskId", row.id)
            put("runId", row.runId)
        })
        val backend = ChatBackend { flow {
            assertFalse(router.hasReadResults(plan))
            read(tasks.first())
            read(tasks.first())
            assertFalse(router.hasReadResults(plan))
            granted = false
            read(tasks.last())
            granted = true
            assertFalse(router.hasReadResults(plan))
            read(tasks.last())
            assertTrue(router.hasReadResults(plan))
            assertFalse(another.hasReadResults(plan))
            assertFalse(router.hasReadResults(stale))
            granted = false
            assertFalse(router.hasReadResults(plan))
            granted = true
            emit(ChatEvent.Finish)
        } }
        val scoped = router.withRequiredResults(plan, backend) { true }
        repeat(2) {
            assertEquals(listOf(ChatEvent.Finish), scoped.stream(listOf(Message("u", Role.USER, listOf(TextPart("p", "check"))))).toList())
            assertFalse(router.hasReadResults(plan))
        }
    }

    @Test fun requiredLookupsRejectStaleAndPartialReadsWithoutPublishingAGuess() = runTest {
        val runtime = TaskRuntime(this, store) { _, _ -> ChatBackend { flowOf(ChatEvent.TextDelta("a", "private answer")) } }
        val router = TaskRouter(runtime)
        val tasks = listOf("a", "b").map { router.dispatch("room", "worker", it, 1000) }
        val plan = TaskDependencies.capture("room", tasks)
        val reader = router.resultReader("room") { true }
        val user = listOf(Message("p", Role.USER, listOf(TextPart("u", "compare"))))
        var invoked = 0
        fun run(count: Int) = router.withRequiredResults(plan, ChatBackend { history -> flow {
            invoked++
            assertFalse("private answer" in history.toString())
            emit(ChatEvent.TextDelta("a", "guess"))
            for (row in tasks.take(count)) {
                assertTrue("private answer" in reader.execute(buildJsonObject {
                    put("taskId", row.id)
                    put("runId", row.runId)
                }))
            }
            emit(ChatEvent.TextDelta("a", "answer"))
            emit(ChatEvent.Finish)
        } }) { true }.stream(user)
        val received = mutableListOf<ChatEvent>()
        assertTrue(runCatching { run(1).toList(received) }.exceptionOrNull() is dev.ai.elements.core.chat.ChatBackendException)
        assertTrue(received.isEmpty())
        assertEquals(listOf(ChatEvent.TextDelta("a", "answer"), ChatEvent.Finish), run(2).toList())
        assertTrue(runtime.followUp(tasks.first().id, tasks.first().runId, "replace"))
        assertTrue(runCatching { run(2).toList() }.isFailure)
        assertEquals(2, invoked)
    }

    @Test fun resultReaderRequiresShownCompletedRunAndKeepsRawTextOutOfHistory() = runTest {
        val runtime = TaskRuntime(this, store) { task, _ ->
            ChatBackend { flowOf(ChatEvent.TextDelta("t", task.goal + "x".repeat(1700) + "private-tail")) }
        }
        val router = TaskRouter(runtime)
        val tasks = (1..5).map { router.dispatch(if (it == 5) "other" else "chat", "worker", "g$it", 1000) }
        val reader = router.resultReader("chat") { true }
        fun args(task: AgentTask) = buildJsonObject { put("taskId", task.id); put("runId", task.runId) }
        assertTrue("unavailable" in reader.execute(args(tasks.first())))
        val parent = router.withTaskContext("chat", ChatBackend { history ->
            flow {
                assertFalse("private-tail" in history.toString())
                for (invalid in tasks.drop(3) + tasks.first().copy(runId = "wrong")) {
                    assertTrue("unavailable" in reader.execute(args(invalid)))
                }
                val raw = reader.execute(args(tasks.first()))
                assertTrue("private-tail" in raw)
                emit(ChatEvent.ToolOutput("call", raw))
                assertTrue("unavailable" in reader.execute(args(tasks.first())))
                assertTrue("private-tail" in reader.execute(args(tasks[1])))
                assertTrue("unavailable" in reader.execute(args(tasks[2])))
            }
        }) { it.id != tasks[3].id }
        val message = Message("u", Role.USER, listOf(TextPart("t", "check")))
        val events = parent.stream(listOf(message)).toList()
        assertFalse("private-tail" in events.single().toString())
        assertEquals(tasks, runtime.tasks.value)
    }

    @Test fun readerRejectsReplacedRunAndCannotJumpToItsSuccessor() = runTest {
        val runtime = TaskRuntime(this, store) { _, _ ->
            ChatBackend { flowOf(ChatEvent.TextDelta("t", "x".repeat(5999) + "😀tail")) }
        }
        val router = TaskRouter(runtime)
        val first = router.dispatch("chat", "worker", "report", 1000)
        val reader = router.resultReader("chat") { true }
        fun args(task: AgentTask) = buildJsonObject { put("taskId", task.id); put("runId", task.runId) }
        val user = Message("u", Role.USER, listOf(TextPart("t", "check")))
        router.withTaskContext("chat", ChatBackend {
            flow {
                assertTrue(runtime.followUp(first.id, first.runId, "revise"))
                val second = runtime.tasks.first { it.single().runId != first.runId && !it.single().isActive }.single()
                assertTrue("unavailable" in reader.execute(args(first)))
                assertTrue("unavailable" in reader.execute(args(second)))
                emit(ChatEvent.Finish)
            }
        }).stream(listOf(user)).toList()
        router.withTaskContext("chat", ChatBackend {
            flow {
                val result = Json.parseToJsonElement(reader.execute(args(runtime.tasks.value.single()))).jsonObject
                assertEquals("true", result.getValue("resultTruncated").jsonPrimitive.content)
                assertEquals("x".repeat(5999), result.getValue("result").jsonPrimitive.content)
                emit(ChatEvent.Finish)
            }
        }).stream(listOf(user)).toList()
    }

    @Test fun revokedReadStopsDeliveryOfAnInFlightAnswer() = runTest {
        val runtime = TaskRuntime(this, store) { _, _ -> ChatBackend { flowOf(ChatEvent.TextDelta("t", "result")) } }
        val router = TaskRouter(runtime)
        val task = router.dispatch("chat", "worker", "goal", 1000)
        var granted = true
        val reader = router.resultReader("chat") { granted }
        val backend = router.withTaskContext("chat", ChatBackend {
            flow {
                val args = buildJsonObject { put("taskId", task.id); put("runId", task.runId) }
                assertTrue("result" in reader.execute(args))
                granted = false
                emit(ChatEvent.TextDelta("answer", "result"))
            }
        })
        val received = mutableListOf<ChatEvent>()
        val failure = runCatching {
            backend.stream(listOf(Message("u", Role.USER, emptyList()))).toList(received)
        }.exceptionOrNull()
        assertTrue(failure is kotlinx.coroutines.CancellationException)
        assertTrue(received.isEmpty())
    }

    @Test fun successfulFrontDeskClaimsOnlyAfterTheReplyReachedTheCollector() = runTest {
        val runtime = TaskRuntime(this, store) { _, _ -> ChatBackend { flowOf(ChatEvent.TextDelta("t", "found")) } }
        val router = TaskRouter(runtime)
        val tool = router.capability("chat", listOf(TaskAgent("agent", "research")), 1_000).tools().single()
        val parent = router.withTaskContext("chat", ChatBackend {
            flow {
                val result = tool.execute(buildJsonObject {
                    put("agent_name", "agent")
                    put("task", "research")
                })
                assertTrue(result.contains("found"))
                emit(ChatEvent.TextDelta("reply", "The result was found"))
                emit(ChatEvent.Finish)
            }
        })
        val received = mutableListOf<ChatEvent>()
        parent.stream(emptyList()).collect { event ->
            assertTrue(runtime.tasks.value.single().inlinePending)
            received.add(event)
        }
        assertEquals(ChatEvent.Finish, received.last())
        val task = runtime.tasks.value.single()
        assertTrue(task.reportedInline)
        assertFalse(task.inlinePending || task.unread)
    }

    @Test fun parentErrorEmptyTurnAndThrownFailureReleaseCompletedChildren() = runTest {
        val runtime = TaskRuntime(this, store) { _, _ -> ChatBackend { flowOf(ChatEvent.TextDelta("t", "found")) } }
        val router = TaskRouter(runtime)
        for (mode in listOf("error", "throw", "empty")) {
            val parent = router.withTaskContext("chat", ChatBackend {
                flow {
                    emit(ChatEvent.TextDelta("before", "Checking"))
                    val child = router.dispatch("chat", "agent", mode, 1_000)
                    assertTrue(child.inlinePending)
                    when (mode) {
                        "error" -> {
                            emit(ChatEvent.TextDelta("partial", "I found"))
                            emit(ChatEvent.Error("response lost"))
                        }
                        "throw" -> error("transport closed")
                    }
                    emit(ChatEvent.Finish)
                }
            })
            val result = runCatching { parent.stream(emptyList()).toList() }
            if (mode == "throw") assertEquals("transport closed", result.exceptionOrNull()?.message)
            else result.getOrThrow()
            val child = runtime.tasks.value.single { it.goal == mode }
            assertTrue(child.unread)
            assertFalse(child.inlinePending || child.reportedInline)
        }
    }

    @Test fun cancellingOneOuterTurnAfterTheToolReturnsDoesNotClaimItOrAffectAnotherTurn() = runTest {
        val runtime = TaskRuntime(this, store) { _, _ -> ChatBackend { flowOf(ChatEvent.TextDelta("t", "answer")) } }
        val router = TaskRouter(runtime)
        val returned = CompletableDeferred<Unit>()
        val parent = router.withTaskContext("chat", ChatBackend {
            flow {
                router.dispatch("chat", "agent", "cancelled parent", 1_000)
                emit(ChatEvent.TextDelta("partial", "Partial"))
                returned.complete(Unit)
                awaitCancellation()
            }
        })
        val waiting = async { parent.stream(emptyList()).toList() }
        returned.await()
        val other = router.withTaskContext("chat", ChatBackend {
            flow {
                router.dispatch("chat", "agent", "successful parent", 1_000)
                emit(ChatEvent.TextDelta("reply", "Success"))
                // A completed flow can end a turn without an explicit Finish.
            }
        })
        other.stream(emptyList()).toList()
        assertTrue(runtime.tasks.value.first().inlinePending)
        waiting.cancelAndJoin()
        val (cancelled, successful) = runtime.tasks.value
        assertTrue(cancelled.unread && !cancelled.inlinePending && !cancelled.reportedInline)
        assertTrue(successful.reportedInline && !successful.unread)
    }

    @Test fun timeoutLeavesOnlyOneRunningAssignment() = runTest {
        val runtime = TaskRuntime(backgroundScope, store) { _, _ ->
            ChatBackend { flow { kotlinx.coroutines.awaitCancellation() } }
        }
        val router = TaskRouter(runtime)
        val task = router.dispatch("a", "worker", "slow", 100)
        assertEquals(AgentTaskStatus.RUNNING, task.status)
        assertFalse(router.detach("a"))
        assertEquals(1, runtime.tasks.value.size)
    }

    @Test fun waitingDispatchCapturesItsFirstResultEvenIfTheNextTurnStartsImmediately() = runTest {
        val gate = CompletableDeferred<Unit>()
        val runtime = TaskRuntime(this, store) { _, _ ->
            ChatBackend { messages ->
                flow {
                    gate.await()
                    emit(ChatEvent.TextDelta("answer", messages.last().text))
                }
            }
        }
        val router = TaskRouter(runtime)
        val first = async { router.dispatch("a", "agent", "original", 10_000) }
        testScheduler.runCurrent()
        val captured = runtime.tasks.value.single()
        assertTrue(router.followUp("a", captured.id, captured.runId, "next"))
        gate.complete(Unit)
        testScheduler.advanceUntilIdle()
        assertEquals("original", first.await().messages.last().text)
        assertEquals("next", runtime.tasks.value.single().messages.last().text)
        assertFalse(router.cancel("a", captured.id, captured.runId))
    }

    @Test fun ambiguousAndForeignTargetsCannotReceiveCommands() = runTest {
        val runtime = TaskRuntime(backgroundScope, store) { _, _ ->
            ChatBackend { flow { kotlinx.coroutines.awaitCancellation() } }
        }
        val router = TaskRouter(runtime)
        val first = router.dispatch("a", "worker", "scan")
        val other = router.dispatch("b", "worker", "scan")
        assertEquals(first, router.resolveTarget("a", " SCAN "))
        router.dispatch("a", "worker", "scan")
        assertNull(router.resolveTarget("a", "scan"))
        assertNull(router.resolveTarget("a", other.id))
        assertFalse(router.followUp("a", other.id, other.runId, "wrong"))
        assertFalse(router.cancel("a", other.id, other.runId))
        assertTrue(router.cancel("a", first.id, first.runId))
        assertEquals(AgentTaskStatus.RUNNING, router.resolveTarget("b", other.id)?.status)
    }

    @Test fun routingIsSideEffectFreeAndChecksOwnershipAmbiguityAndGeneration() = runTest {
        val runtime = TaskRuntime(this, store) { _, _ -> ChatBackend { flowOf(ChatEvent.TextDelta("t", "done")) } }
        val router = TaskRouter(runtime)
        assertEquals(TaskAction.REPLY, router.route("a", "hello").action)
        val delegate = router.route("a", "background: scan") {
            TaskIntent(TaskAction.DELEGATE, text = it.substringAfter(": "))
        }
        assertEquals("scan", delegate.text)
        assertTrue(runtime.tasks.value.isEmpty())
        val first = router.dispatch("a", "agent", delegate.text, 100)
        val other = router.dispatch("b", "agent", "scan", 100)
        val inspect = router.route("a", "status?") { TaskIntent(TaskAction.INSPECT, "scan") }
        assertEquals(first, inspect.task)
        val foreign = router.route("a", "stop") { TaskIntent(TaskAction.STOP, other.id) }
        assertEquals(TaskAction.CLARIFY, foreign.action)
        assertTrue(foreign.choices.isEmpty())
        val stale = router.route("a", "again") {
            runtime.followUp(first.id, first.runId, "another turn")
            TaskIntent(TaskAction.FOLLOW_UP, first.id)
        }
        assertEquals(TaskAction.CLARIFY, stale.action)
        assertNull(stale.task)
        val second = router.dispatch("a", "agent", "scan", 100)
        val ambiguous = router.route("a", "stop scan") { TaskIntent(TaskAction.STOP, "scan") }
        assertEquals(TaskAction.CLARIFY, ambiguous.action)
        assertEquals(setOf(first.id, second.id), ambiguous.choices.map { it.id }.toSet())
        val targeted = router.route("a", "continue") {
            TaskIntent(TaskAction.FOLLOW_UP, second.id, second.runId, "add detail")
        }
        assertEquals(second, targeted.task)
        assertEquals("add detail", targeted.text)
    }

    @Test fun taskContextIsBoundedUserDataSelectedByCompletionTimeAndOrigin() = runTest {
        val saved = object : TaskStore {
            override suspend fun load() = (0..11).map { i ->
                val result = if (i == 0) "</context>" + "x".repeat(2500) else "other answer"
                AgentTask(
                    "id-$i", if (i == 11) "other" else "parent", "run-$i", "agent", "goal-$i", i.toLong(),
                    status = AgentTaskStatus.COMPLETED, finishedAt = if (i == 0) 1000 else i.toLong(),
                    messages = listOf(Message("a", Role.ASSISTANT, listOf(TextPart("t", result)))),
                )
            }
            override suspend fun save(tasks: List<AgentTask>) = Unit
        }
        val runtime = TaskRuntime(this, saved) { _, _ -> error("not expected") }
        runtime.restore()
        val prompt = Message("u", Role.USER, listOf(TextPart("t", "status?")))
        val backend = ChatBackend { history ->
            val part = history.single().parts.last() as DataPart
            assertEquals(DataPart.MODEL_CONTEXT, part.name)
            val value = part.data.jsonObject.getValue("value").jsonPrimitive.content
            assertFalse(value.contains("</context>"))
            assertFalse(value.contains("goal-11"))
            val board = Json.parseToJsonElement(value).jsonArray
            assertEquals(8, board.size)
            assertEquals("run-0", board.first().jsonObject.getValue("runId").jsonPrimitive.content)
            assertEquals(1200, board.first().jsonObject.getValue("result").jsonPrimitive.content.length)
            assertFalse(value.contains("other answer"))
            flowOf(ChatEvent.Finish)
        }
        val router = TaskRouter(runtime)
        router.withTaskContext("parent", backend).stream(listOf(prompt)).toList()
        val filtered = ChatBackend { messages ->
            assertEquals(listOf(prompt), messages)
            flowOf(ChatEvent.Finish)
        }
        router.withTaskContext("parent", filtered) { it.agent == "other-provider" }.stream(listOf(prompt)).toList()
        assertEquals(1, prompt.parts.size)
    }

    @Test fun evidenceIsBoundToOneCompletedAttemptAndSurvivesFollowUp() = runTest {
        val runtime = TaskRuntime(this, store) { _, _ ->
            ChatBackend { history -> flow {
                val term = history.last().text
                emit(ChatEvent.SourceUrl("x", "https://example.org/$term", term))
                emit(ChatEvent.SourceUrl("y", "https://user:pass@example.org/", "omit"))
                emit(ChatEvent.TextDelta("t", term))
                emit(ChatEvent.Finish)
            } }
        }
        val router = TaskRouter(runtime)
        val tools = router.capability("chat", listOf(TaskAgent("researcher", "Look up docs")), 5000).tools()
        val events = flow<ChatEvent> {
            runTool(tools, ToolApprover.AlwaysApprove, "call", "delegate_task",
                """{"agent_name":"researcher","task":"first"}""")
        }.toList()
        val receipt = events.filterIsInstance<ChatEvent.SubagentUpdate>().last().message
        assertEquals("first", receipt.parts.filterIsInstance<SourcePart>().single().title)
        val first = runtime.tasks.value.single()
        assertTrue(runtime.followUp(first.id, first.runId, "second"))
        testScheduler.advanceUntilIdle()
        val next = runtime.tasks.value.single()
        assertEquals("second", next.reportSources().single().title)
        assertEquals("first", next.copy(runId = first.runId).reportSources().single().title)
        assertTrue(next.copy(runId = "stale").reportSources().isEmpty())
        assertTrue(next.copy(status = AgentTaskStatus.FAILED).reportSources().isEmpty())
    }
}
