package dev.ai.elements.demo.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.graphics.get
import dev.ai.elements.demo.*
import dev.ai.elements.demo.R
import dev.ai.elements.harness.ArtifactHandle
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.runSnapshot
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.ui.code.Artifact
import dev.ai.elements.ui.icons.AiIcons
import kotlinx.coroutines.*

@Composable
internal fun TaskFiles(task: AgentTask, run: String, source: String?, history: Boolean = false, recovery: String? = null) {
    val app = LocalContext.current.applicationContext as? DemoApplication ?: return
    val settings by app.agents.settings.collectAsState()
    val version by app.providers.tokenVersion.collectAsState()
    val profiles by app.providers.profiles.collectAsState()
    val selected by app.providers.selectedId.collectAsState()
    if (!settings.workspaceFiles || !app.runtime.hasParentGrant(task) ||
        recovery != null && !app.runtime.ownsChatTask(task)) {
        Text(stringResource(R.string.art_error))
        return
    }
    key(task.conversationId, task.id, task.agent, run, version, profiles, recovery, selected) {
        val documents = remember { app.documentsFor(task, run) }
        var retry by remember { mutableIntStateOf(0) }
        var importing by remember { mutableStateOf(false) }
        var files by remember { mutableStateOf<List<ArtifactHandle>?>(null) }
        var failed by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        suspend fun load(block: suspend () -> Unit) {
            failed = false
            try { block() } catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true }
        }
        var base by remember { mutableStateOf<TaskDocuments.Base?>(null) }
        var original by remember { mutableStateOf(false) }
        val selectedRun = if (original) base?.run ?: run else run
        val ordinal = task.attempts.indexOfFirst { it.runId == selectedRun } + 1
        LaunchedEffect(retry) { load {
            val listed = documents.list()
            files = if (recovery == null) listed else {
                val verified = listed.single { publicationKey(task, run, it) == recovery }
                documents.sourceText(verified)
                listOf(verified)
            }
            if (!history) base = documents.previous()
        } }
        if (files == null && !failed) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 12.dp))
        if (files?.isEmpty() == true && source != null) {
            TextButton(enabled = !importing, onClick = {
                importing = true
                scope.launch {
                    try { load { files = documents.saveSource() } } finally { importing = false }
                }
            }) { Text(stringResource(R.string.art_save)) }
        }
        if ((!history || recovery != null) && files?.isNotEmpty() == true) {
            val web = files?.singleOrNull()?.mediaType == "text/html"
            val note = when {
                recovery != null -> stringResource(R.string.art_recovered)
                original -> stringResource(R.string.art_viewing, ordinal)
                base != null -> stringResource(R.string.art_revised, task.attempts.indexOfFirst { it.runId == base?.run } + 1, ordinal)
                web -> stringResource(R.string.art_page_ready)
                else -> stringResource(R.string.art_ready)
            }
            Text(note, modifier = Modifier.padding(vertical = 8.dp).testTag("file-note-$run"),
                style = MaterialTheme.typography.bodyLarge)
        }
        val visible = if (original) listOfNotNull(base?.file) else files.orEmpty()
        visible.forEach { file ->
            key(selectedRun, file.id) {
                val selected = remember { if (selectedRun == run) documents else app.documentsFor(task, selectedRun) }
                TaskFileCard(app, task, file, selected, run, ordinal, history,
                    if (base == null) null else if (original) R.string.art_new else R.string.art_original,
                    recovered = recovery != null && !original, switchVersion = { original = !original })
            }
        }
        if (failed || (files?.isEmpty() == true && source == null)) {
            Text(stringResource(R.string.art_error), color = MaterialTheme.colorScheme.error)
            TextButton(onClick = { retry++ }) { Text(stringResource(dev.ai.elements.ui.R.string.ai_retry)) }
        }
    }
}

@Composable
private fun TaskFileCard(
    app: DemoApplication, task: AgentTask, file: ArtifactHandle, documents: TaskDocuments, run: String,
    ordinal: Int, history: Boolean, versionLabel: Int?, recovered: Boolean, switchVersion: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var failed by remember { mutableStateOf(false) }
    suspend fun load(block: suspend () -> Unit) {
        failed = false
        try { block() } catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true }
    }
    val web = file.mediaType == "text/html"
    var title by remember { mutableStateOf<String?>(null) }
    var thumbnail by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var saving by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf(false) }
    val canEdit = !history && file.sizeBytes <= 65536 && task.status == AgentTaskStatus.COMPLETED &&
        app.runtime.coordinates(task)
    val name = file.label.orEmpty()
    LaunchedEffect(file.id) {
        if (web) load { title = documents.title(file) }
    }
    fun open() {
        if (busy) return
        busy = true
        scope.launch {
            try { load {
                val text = documents.content(file)
                check(documents.allowed())
                preview = text
            } } finally { busy = false }
        }
    }
    var pendingFile by rememberSaveable { mutableStateOf<String?>(null) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(file.mediaType)) { uri ->
        val requested = pendingFile
        pendingFile = null
        if (uri != null && requested != file.id) failed = true
        if (uri != null && requested == file.id) scope.launch {
            saving = true
            try { load {
                app.exportCopy(documents, file, uri)
                android.widget.Toast.makeText(app, R.string.art_exported, android.widget.Toast.LENGTH_SHORT).show()
            } } finally { saving = false }
        }
    }
    fun saveCopy() {
        if (saving || pendingFile != null || !documents.allowed()) return
        pendingFile = file.id
        try { export.launch(name) } catch (_: android.content.ActivityNotFoundException) {
            pendingFile = null
            failed = true
        }
    }
    val label = title ?: name
    val action = stringResource(if (web) R.string.art_run else R.string.art_read)
    val caption = if (history) (if (title == null) "" else "$name · ") + stringResource(R.string.art_saved, file.sizeBytes)
        else (if (web) "HTML" else name.substringAfterLast('.').uppercase()) + "   ·   v$ordinal"
    Artifact(label, description = caption, actions = {
        FilledTonalIconButton(onClick = ::open, enabled = !busy,
            modifier = Modifier.padding(end = 8.dp).size(48.dp)
                .testTag(if (history) "history-preview-$run" else "preview-$run")) {
            Icon(if (web) DemoIcons.PlayArrow else DemoIcons.Visibility, action)
        }
    }) {
        Column {
            thumbnail?.let { image ->
                Image(image.asImageBitmap(), contentDescription = action,
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().height(166.dp).clip(MaterialTheme.shapes.medium)
                        .background(androidx.compose.ui.graphics.Color(image[0, 0]))
                        .clickable(onClick = ::open).testTag("thumbnail-$run"))
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                itemVerticalAlignment = Alignment.CenterVertically) {
                if (canEdit) {
                    ChatAction(DemoIcons.EditNote, stringResource(R.string.art_edit), "edit-$run") { editing = true }
                }
                val references = LocalReferenceDraft.current
                val reply = task.runSnapshot(documents.run)?.messages?.singleOrNull()
                if (references != null && reply != null &&
                    (task.runSnapshot(documents.run)?.status == AgentTaskStatus.COMPLETED ||
                        task.hasSavedReceipt(documents.run, file) || recovered)) {
                    ChatAction(AiIcons.Link, stringResource(R.string.ref_quote), "quote-file-$run") {
                        references.pick(ReferenceKey(ReferenceKind.FILE, reply.id, task.id, documents.run, file = file))
                    }
                }
                if (versionLabel != null) {
                    ChatAction(AiIcons.SwapHoriz, stringResource(versionLabel), "version-$run",
                        enabled = !saving && !busy, onClick = switchVersion)
                }
                ChatAction(DemoIcons.Download, stringResource(R.string.art_export), "export-$run",
                    enabled = !saving && !busy, onClick = ::saveCopy)
            }
        }
    }
    preview?.let { data ->
        Dialog(onDismissRequest = { preview = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize()) {
                Column {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { preview = null }, modifier = Modifier.testTag("close-preview")) {
                            Icon(DemoIcons.ArrowBack, stringResource(R.string.close))
                        }
                        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        Text("v$ordinal", Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.labelMedium)
                        if (canEdit) ChatAction(DemoIcons.EditNote, stringResource(R.string.art_edit), "preview-edit") {
                            editing = true
                        }
                        IconButton(onClick = ::saveCopy, enabled = !saving) {
                            Icon(DemoIcons.Download, stringResource(R.string.art_export))
                        }
                    }
                    if (web) OfflinePage(data) { if (documents.allowed() && !history) thumbnail = it }
                    else Text(data, Modifier.verticalScroll(rememberScrollState()).padding(16.dp))
                }
            }
        }
    }
    if (editing && canEdit) {
        RevisionDialog(file, dismiss = { editing = false }) { instruction ->
            check(app.requestRevision(task, documents.run, file, instruction))
            preview = null
        }
    }
    if (failed) Text(stringResource(R.string.art_error), color = MaterialTheme.colorScheme.error)
}

@Composable
private fun RevisionDialog(file: ArtifactHandle, dismiss: () -> Unit, submit: suspend (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = { if (!saving) dismiss() },
        title = { Text(file.label.orEmpty()) },
        text = {
            Column {
                Text(stringResource(R.string.art_consent))
                OutlinedTextField(text, { if (it.length <= 2000) text = it },
                    modifier = Modifier.testTag("revision-input"), maxLines = 5,
                    label = { Text(stringResource(R.string.art_change)) })
                if (failed) Text(stringResource(R.string.art_unchanged), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(modifier = Modifier.testTag("revision-submit"), enabled = !saving && text.isNotBlank(),
                onClick = {
                    saving = true
                    scope.launch {
                        try { submit(text); dismiss(); text = "" }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { failed = true }
                        finally { saving = false }
                    }
                }) { Text(stringResource(R.string.art_submit)) }
        },
        dismissButton = {
            TextButton(onClick = { dismiss() }, enabled = !saving) { Text(stringResource(R.string.close)) }
        },
    )
}
