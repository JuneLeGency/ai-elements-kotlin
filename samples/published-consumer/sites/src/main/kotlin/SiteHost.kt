package dev.ai.elements.samples.sites

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.Capability
import dev.ai.elements.core.agent.runTool
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.harness.AgentHarness
import dev.ai.elements.harness.ModelBinding
import dev.ai.elements.harness.runtime.FileTaskStore
import dev.ai.elements.harness.runtime.TaskPolicy
import dev.ai.elements.harness.runtime.TaskRuntime
import dev.ai.elements.harness.runtime.selectedCapabilities
import dev.ai.elements.harness.scheduler.ScheduledRoute
import dev.ai.elements.harness.scheduler.ScheduledTask
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonObject

/** Immutable host record. Persist only the opaque reference in TaskStore. */
class Site(val source: String, val inbox: String, val keyRef: String) {
    val ticket = UUID.randomUUID().toString()
}

/** Reopen the host's durable records before calling restore. There is no current-page fallback. */
class Registry(private val capacity: Int) {
    private val active = mutableMapOf<String, Site>()
    private val revoked = mutableSetOf<String>()
    private val delivered = mutableSetOf<Pair<String, String>>()
    private var used = 0
    val requests = CopyOnWriteArrayList<String>()
    val notices = CopyOnWriteArrayList<String>()

    // Synthetic storage snapshot. In production reopen the host database with a single writer.
    @Synchronized fun reopen() = Registry(capacity).also {
        it.active.putAll(active)
        it.revoked.addAll(revoked)
        it.delivered.addAll(delivered)
        it.used = used
    }
    @Synchronized fun add(site: Site) {
        check(site.ticket !in revoked && site.ticket !in active)
        active[site.ticket] = site
    }
    @Synchronized fun remove(ticket: String) {
        active.remove(ticket)
        revoked += ticket
    }
    @Synchronized fun resolve(ticket: String) = checkNotNull(active[ticket]) { "Original binding unavailable" }
    @Synchronized fun valid(site: Site) = active[site.ticket] === site

    @Synchronized fun admit(site: Site) {
        check(valid(site) && used < capacity) { "Cannot admit request" }
        used++
        requests += site.keyRef // Synthetic handle only. Never log credentials.
    }

    @Synchronized fun deliver(site: Site, occurrence: String) {
        check(valid(site))
        if (!delivered.add(site.ticket to occurrence)) return
        notices += site.inbox // A status-only fixture. An external sink must enforce its own access.
    }
}

class SiteHost(
    scope: CoroutineScope, directory: File, private val registry: Registry,
    private val afterRead: suspend (Site) -> Unit = {},
    private val afterContext: suspend (Site) -> Unit = {},
) {
    val modelInputs = CopyOnWriteArrayList<String>()
    val runtime = TaskRuntime(scope, FileTaskStore(directory.resolve("tasks.json")), policy = { task ->
        check(task.conversationId == task.agent)
        registry.resolve(task.agent)
        TaskPolicy(allowedTools = setOf("inspect"), readOnlyTools = setOf("inspect"), allowLocalRestart = true)
    }) { task, approver ->
        val site = registry.resolve(task.agent)
        val capability = object : Capability {
            override suspend fun context(): String {
                afterContext(site)
                return "context-${site.source}"
            }

            override suspend fun tools() = listOf(object : AgentTool {
                override val name = "inspect"
                override val description = "Inspect this site"
                override val parameters = JsonObject(emptyMap())
                override suspend fun execute(arguments: JsonObject): String {
                    require(arguments.isEmpty())
                    val result = "result-${site.source}"
                    afterRead(site)
                    return result
                }
            })
        }
        val local = ModelBinding { tools, instructions, decisions ->
            ChatBackend { flow {
                registry.admit(site)
                modelInputs += instructions
                val result = runTool(tools, decisions, "inspect", "inspect", "{}")
                registry.admit(site)
                modelInputs += result
                emit(ChatEvent.TextDelta("reply", "complete"))
            } }
        }
        AgentHarness(local, capabilities = {
            selectedCapabilities(setOf("inspection"), mapOf("inspection" to { capability })) { registry.valid(site) }
        }).backend(approver)
    }

    suspend fun scheduled(ticket: String, occurrence: String, scheduled: () -> Boolean = { true }) {
        val site = registry.resolve(ticket)
        val route = ScheduledRoute(runtime, ticket, ticket)
        val work = ScheduledTask(ticket, "Inspection", "inspect", "2026-12-01T08:00:00Z")
        route.execute(work, occurrence) { scheduled() && registry.valid(site) }
        check(scheduled())
        registry.deliver(site, occurrence)
    }
}
