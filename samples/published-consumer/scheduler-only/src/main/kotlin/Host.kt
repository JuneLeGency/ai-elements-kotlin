package dev.ai.elements.samples.scheduleronly

import android.app.Application
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.provider.mock.MockAgentBackend
import dev.ai.elements.harness.scheduler.ScheduledAgentHost
import dev.ai.elements.harness.scheduler.Scheduler

/** WorkManager host with no task center or Compose dependency. */
class Host : Application(), ScheduledAgentHost {
    val scheduler by lazy { Scheduler(this) }
    override fun scheduledBackend(approver: ToolApprover) = MockAgentBackend(approver = approver)
}
