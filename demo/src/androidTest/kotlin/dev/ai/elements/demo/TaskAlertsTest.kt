package dev.ai.elements.demo

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.harness.runtime.TaskOutbox
import java.util.UUID
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TaskAlertsTest {
    @Test fun resumeRetriesBlockedAlertsAndDiscardsCancelledRequests() = runBlocking<Unit> {
        val app = ApplicationProvider.getApplicationContext<DemoApplication>()
        val file = app.cacheDir.resolve("test-alerts-${UUID.randomUUID()}.json")
        val first = AgentTask(
            "first", "parent", "run", "local", "Report", 1L,
            status = AgentTaskStatus.WAITING_APPROVAL, approvalId = "request",
        )
        val snapshots = MutableStateFlow(listOf(first))
        val resumes = MutableStateFlow(0L)
        val attempts = Channel<Pair<String, Boolean>>(Channel.UNLIMITED)
        val cancellations = Channel<String>(Channel.UNLIMITED)
        val watcher = launch {
            TaskAlertDelivery(
                snapshots, TaskOutbox(file), MutableStateFlow(DeliveryPreferences()),
                report = {}, forget = {}, wake = {},
                cancel = { cancellations.trySend(it) },
                post = { task, retry, _ ->
                    attempts.trySend(task.id to retry)
                    task.id == first.id && resumes.value > 0
                },
            ).observe(resumes)
        }
        try {
            withTimeout(10_000) {
                assertEquals("first" to false, attempts.receive())
                resumes.value++ // Permission granted without any new task event.
                assertEquals("first" to true, attempts.receive())
                val second = first.copy(id = "second")
                snapshots.value = listOf(first, second)
                assertEquals("second" to false, attempts.receive())
                val stopped = second.copy(status = AgentTaskStatus.CANCELLED, approvalId = null)
                snapshots.value = listOf(first, stopped)
                assertEquals("second", cancellations.receive())
                resumes.value++
                snapshots.value = listOf(first, stopped, first.copy(id = "third"))
                // The delivered first and stopped second must not be retried ahead of the third.
                assertEquals("third" to false, attempts.receive())
            }
            watcher.cancelAndJoin()
            resumes.value++
            assertTrue(attempts.tryReceive().isFailure)
        } finally {
            watcher.cancelAndJoin()
            file.delete()
        }
    }
}
