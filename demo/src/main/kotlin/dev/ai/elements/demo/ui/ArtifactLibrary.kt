package dev.ai.elements.demo.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.demo.ChatViewModel
import dev.ai.elements.demo.R
import dev.ai.elements.demo.maskText
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.runSnapshot

/** Resolve only delivered chat runs from the selected assistant. Never infer files from Markdown. */
@Composable
internal fun ArtifactLibrary(vm: ChatViewModel, tasks: List<AgentTask>) {
    val reports by vm.automation.reports.collectAsStateWithLifecycle()
    val owner by vm.conversationId.collectAsStateWithLifecycle()
    val pinned by vm.settings.singleChat.collectAsStateWithLifecycle()
    val selected by vm.providers.selectedId.collectAsStateWithLifecycle()
    val profiles by vm.providers.profiles.collectAsStateWithLifecycle()
    val tokenVersion by vm.providers.tokenVersion.collectAsStateWithLifecycle()
    val settings by vm.agents.settings.collectAsStateWithLifecycle()
    val rows = remember(tasks, reports, pinned, selected, profiles, tokenVersion, settings.workspaceFiles) {
        val byId = tasks.associateBy { it.id }
        reports.sortedByDescending { it.finishedAt }.mapNotNull { report ->
            val task = byId[report.taskId] ?: return@mapNotNull null
            if (!settings.workspaceFiles || task.conversationId != report.conversationId ||
                (pinned != null && task.conversationId != pinned) || !vm.runtime.ownsChatTask(task) ||
                (report.status != AgentTaskStatus.COMPLETED && report.recoveredPublication == null)) return@mapNotNull null
            val run = task.runSnapshot(report.runId) ?: return@mapNotNull null
            if (!run.messages.singleOrNull().hasPublishedFile() && report.recoveredPublication == null) return@mapNotNull null
            Triple(task, run.runId, report.recoveredPublication)
        }.distinctBy { it.first.id }
    }
    if (rows.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.art_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)) {
        items(rows, key = { it.second }) { (task, run, recovery) ->
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(maskText(task.goal), modifier = Modifier.weight(1f), maxLines = 1,
                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                    TextButton(modifier = Modifier.testTag("artifact-chat-$run"), onClick = {
                        if (owner != task.conversationId) vm.open(task.conversationId)
                        if (vm.conversationId.value == task.conversationId) vm.closeTasks()
                    }) { Text(stringResource(R.string.art_conversation)) }
                }
                TaskFiles(task, run, null, history = true, recovery = recovery)
            }
        }
    }
}
