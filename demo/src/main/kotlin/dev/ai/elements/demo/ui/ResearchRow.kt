package dev.ai.elements.demo.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.ai.elements.demo.ChatViewModel
import dev.ai.elements.demo.R
import dev.ai.elements.demo.data.ResearchSettings
import kotlinx.coroutines.launch

@Composable
internal fun ResearchRow(viewModel: ChatViewModel, settings: ResearchSettings) {
    var editing by remember { mutableStateOf(false) }
    val summary = when {
        settings.web && settings.guides -> R.string.research_both
        settings.web -> R.string.research_web
        settings.guides -> R.string.research_guides
        else -> R.string.off
    }
    ListItem(
        supportingContent = { Text(stringResource(summary)) },
        leadingContent = { Icon(DemoIcons.AutoStories, null) },
        modifier = Modifier.padding(horizontal = 12.dp).clickable { editing = true }.testTag("cap-reading"),
    ) { Text(stringResource(R.string.research_title)) }
    if (!editing) return
    val initial = remember { settings }
    var draft by remember { mutableStateOf(initial) }
    var hosts by remember { mutableStateOf(initial.hosts.joinToString(", ")) }
    var pages by remember { mutableStateOf(initial.automaticPages.joinToString("\n")) }
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val next = draft.copy(
        hosts = if (draft.web) hosts.split(',', '\n', '，').map { it.trim().lowercase() }.filter { it.isNotBlank() }.toSet()
            else initial.hosts,
        tasks = draft.tasks && draft.active,
        automaticInChat = draft.web && draft.automaticInChat,
        automaticPages = if (draft.web && (draft.tasks || draft.automaticInChat))
            pages.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toSet() else emptySet(),
    )
    val valid = !next.web || (next.hosts.size in 1..16 && runCatching { next.webReader() }.isSuccess)
    val pagesValid = next.automaticPages.size <= 8 && next.automaticPages.all {
        dev.ai.elements.demo.publicPageHost(it, next.hosts) != null
    }
    AlertDialog(
        onDismissRequest = { if (!saving) editing = false },
        title = { Text(stringResource(R.string.research_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SearchCheck(R.string.research_guides, "reading-guides", draft.guides, !saving) {
                    draft = draft.copy(guides = it, tasks = false)
                }
                Text(stringResource(R.string.research_guides_hint), style = MaterialTheme.typography.bodySmall)
                SearchCheck(R.string.research_web, "reading-web", draft.web, !saving) {
                    draft = draft.copy(web = it, tasks = false)
                }
                Text(stringResource(R.string.research_web_hint), style = MaterialTheme.typography.bodySmall)
                if (draft.web) {
                    OutlinedTextField(
                        hosts, { hosts = it; draft = draft.copy(tasks = false) },
                        label = { Text(stringResource(R.string.research_hosts)) },
                        isError = !valid, enabled = !saving, maxLines = 4,
                        modifier = Modifier.fillMaxWidth().testTag("reading-hosts"),
                    )
                    if (!valid) Text(stringResource(R.string.research_invalid), color = MaterialTheme.colorScheme.error)
                }
                SearchCheck(R.string.search_tasks, "reading-tasks", next.tasks, draft.active && valid && !saving) {
                    draft = draft.copy(tasks = it)
                }
                if (next.web) SearchCheck(R.string.auto_chat_pages, "reading-chat", next.automaticInChat, valid && !saving) {
                    draft = draft.copy(automaticInChat = it)
                }
                if (next.web && (next.tasks || next.automaticInChat)) OutlinedTextField(
                    pages, { pages = it }, enabled = !saving, maxLines = 4, isError = !pagesValid,
                    label = { Text(stringResource(R.string.auto_pages)) },
                    supportingText = { Text(stringResource(R.string.auto_pages_hint)) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("reading-pages"),
                )
                if (failed) Text(stringResource(R.string.research_save_failed), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                saving = true
                scope.launch {
                    failed = !viewModel.agents.saveResearch(initial, next)
                    if (!failed) editing = false
                    saving = false
                }
            }, enabled = valid && pagesValid && !saving, modifier = Modifier.testTag("reading-save")) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = { editing = false }, enabled = !saving) { Text(stringResource(R.string.cancel)) } },
    )
}
