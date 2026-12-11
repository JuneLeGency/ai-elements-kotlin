package dev.ai.elements.harness.scheduler

import android.content.Context
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** A prompt the agent runs later; [everyMinutes] null runs it once. Times are ISO 8601 instants. */
@Serializable
data class ScheduledTask(
    val id: String,
    val title: String,
    val prompt: String,
    val firstRunAt: String,
    val everyMinutes: Int? = null,
    val lastRunAt: String? = null,
    val lastResult: String? = null,
    val lastError: String? = null,
)

/** Stable host routing information captured when a scheduled task was created. */
@Serializable
data class ScheduledDestination(val conversationId: String, val agent: String)

/** Scheduled tasks in SharedPreferences, shared by [Scheduler] and [ScheduledAgentWorker]. */
internal class ScheduledTaskStore private constructor(context: Context) {
    private val prefs = context.getSharedPreferences("ai_elements_scheduled_tasks", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(ScheduledTask.serializer())

    private val _tasks = MutableStateFlow(
        prefs.getString(KEY, null)?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() }.orEmpty(),
    )
    val tasks: StateFlow<List<ScheduledTask>> = _tasks.asStateFlow()

    fun get(id: String) = _tasks.value.firstOrNull { it.id == id }

    fun destination(id: String): ScheduledDestination? =
        prefs.getString("destination:$id", null)?.let { json.decodeFromString(ScheduledDestination.serializer(), it) }

    @Synchronized
    fun put(task: ScheduledTask, destination: ScheduledDestination?) {
        val items = _tasks.value + task
        val edit = prefs.edit().putString(KEY, json.encodeToString(serializer, items))
        if (destination != null) {
            edit.putString("destination:${task.id}", json.encodeToString(ScheduledDestination.serializer(), destination))
        }
        edit.apply()
        _tasks.value = items
    }

    @Synchronized
    fun remove(id: String): Boolean {
        val had = get(id) != null
        save { list -> list.filter { it.id != id } }
        prefs.edit().remove("occurrence:$id").remove("route:$id").remove("destination:$id").apply()
        return had
    }

    /** Pin the periodic window before dispatch. A WorkManager retry can cross a window boundary. */
    @Synchronized
    fun occurrence(task: ScheduledTask, attempt: Int, route: ScheduledAgentRoute?, now: Instant = Instant.now()): String? {
        if (get(task.id) == null) return null
        destination(task.id)?.let { pinned ->
            check(route != null && pinned.conversationId == route.conversationId && pinned.agent == route.agent) {
                "Scheduled destination is no longer available."
            }
        }
        val key = "occurrence:${task.id}"
        val routeKey = "route:${task.id}"
        val previous = prefs.getLong(key, -1L)
        val slot = task.window(now, attempt, previous)
        // A mode switch during a retry must not replay a managed task via the headless path.
        val binding = route?.let { "runtime:${it.conversationId.length}:${it.conversationId}${it.agent}" } ?: "headless"
        check(previous != slot || prefs.getString(routeKey, null) == binding) { "Schedule route changed during this window." }
        check(prefs.edit().putLong(key, slot).putString(routeKey, binding).commit()) { "Could not save the schedule window." }
        return "schedule:${task.id}:$slot"
    }

    fun update(id: String, transform: (ScheduledTask) -> ScheduledTask) = save { list -> list.map { if (it.id == id) transform(it) else it } }

    @Synchronized
    private fun save(transform: (List<ScheduledTask>) -> List<ScheduledTask>) {
        _tasks.update(transform)
        prefs.edit().putString(KEY, json.encodeToString(serializer, _tasks.value)).apply()
    }

    companion object {
        private const val KEY = "tasks"
        @Volatile private var instance: ScheduledTaskStore? = null

        fun get(context: Context): ScheduledTaskStore =
            instance ?: synchronized(this) { instance ?: ScheduledTaskStore(context.applicationContext).also { instance = it } }
    }
}
