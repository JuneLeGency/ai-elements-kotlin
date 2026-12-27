package dev.ai.elements.demo.ui

import android.annotation.SuppressLint
import android.webkit.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.ai.elements.demo.*
import dev.ai.elements.demo.R
import dev.ai.elements.harness.ArtifactHandle
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.runSnapshot
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.ui.code.Artifact
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

@Composable
internal fun TaskFiles(task: AgentTask, run: String, source: String?, history: Boolean = false) {
    val app = LocalContext.current.applicationContext as? DemoApplication ?: return
    val settings by app.agents.settings.collectAsState()
    val version by app.providers.tokenVersion.collectAsState()
    val profiles by app.providers.profiles.collectAsState()
    if (!settings.workspaceFiles || !app.runtime.hasParentGrant(task)) {
        Text(stringResource(R.string.art_error))
        return
    }
    key(task.id, run, version, profiles) {
        val store = remember { artifactStore(app.filesDir, task.id, run) }
        val allowed = {
            app.agents.settings.value.workspaceFiles && app.runtime.hasParentGrant(task) &&
                app.tasks.tasks.value.any { t -> t.id == task.id && t.conversationId == task.conversationId &&
                    t.attempts.any { it.runId == run } }
        }
        var files by remember { mutableStateOf<List<ArtifactHandle>?>(null) }
        var preview by remember { mutableStateOf<Pair<String, String>?>(null) }
        var failed by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        suspend fun load(block: suspend () -> Unit) {
            failed = false
            try { block() } catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true }
        }
        var base by remember { mutableStateOf<RevisionSource?>(null) }
        var original by remember { mutableStateOf(false) }
        val selectedRun = if (original) base?.run ?: run else run
        val ordinal = task.attempts.indexOfFirst { it.runId == selectedRun } + 1
        LaunchedEffect(Unit) { load {
            files = store.list(allowed)
            val prompt = task.runSnapshot(run)?.goal
            if (prompt != null && prompt.isRevisionRequest() && !history && ordinal > 1) {
                base = revisionSource(app.filesDir, task, prompt, run, allowed)
            }
        } }
        if (files?.isEmpty() == true && source != null) {
            TextButton(onClick = {
                scope.launch { load {
                    PublishArtifact(store, allowed).execute(buildJsonObject { put("filename", "index.html"); put("content", source) })
                    files = store.list(allowed)
                } }
            }) { Text(stringResource(R.string.art_save)) }
        }
        if (!history && files?.isNotEmpty() == true) {
            val web = files?.singleOrNull()?.mediaType == "text/html"
            val note = when {
                original -> stringResource(R.string.art_viewing, ordinal)
                base != null -> stringResource(R.string.art_revised, task.attempts.indexOfFirst { it.runId == base?.run } + 1, ordinal)
                web -> stringResource(R.string.art_page_ready)
                else -> stringResource(R.string.art_ready)
            }
            Text(note,
                modifier = Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodyLarge)
        }
        val visible = if (original) listOfNotNull(base?.file) else files.orEmpty()
        visible.forEach { file ->
            Artifact(file.label.orEmpty() + " · v$ordinal", description = stringResource(R.string.art_saved, file.sizeBytes)) {
                FlowRow {
                    TextButton(modifier = Modifier.testTag(if (history) "history-preview-$run" else "preview-$run"), onClick = {
                        scope.launch { load {
                            val body = requireNotNull(artifactStore(app.filesDir, task.id, selectedRun).read(file.id, allowed)).decodeToString()
                            val page = if (file.mediaType == "text/html") withContext(Dispatchers.IO) {
                                val dependency = Regex("""(?i)<script\s+src=["']https://cdnjs\.cloudflare\.com/ajax/libs/three\.js/r128/three\.min\.js["']\s*>\s*</script>""")
                                val match = dependency.find(body)
                                if (match == null) body else {
                                    val local = app.assets.open("three-r128.min.js").bufferedReader().use { it.readText() }
                                    body.replaceRange(match.range, "<script>\n$local\n</script>")
                                }
                            } else body
                            check(allowed())
                            preview = file.mediaType to page
                        } }
                    }) { Text(stringResource(if (file.mediaType == "text/html") R.string.art_run else R.string.art_read)) }
                    if (base != null) {
                        TextButton(onClick = { original = !original }, modifier = Modifier.testTag("version-$run")) {
                            Text(stringResource(if (original) R.string.art_new else R.string.art_original))
                        }
                    }
                    if (!history && file.sizeBytes <= 65536 && task.status == AgentTaskStatus.COMPLETED &&
                        app.runtime.coordinates(task)) {
                        key(selectedRun, file.id, task.runId) {
                            RevisionButton(file, run) { instruction ->
                                check(app.requestRevision(task, selectedRun, file, instruction))
                            }
                        }
                    }
                }
            }
        }
        if (failed || (files?.isEmpty() == true && source == null)) Text(stringResource(R.string.art_error), color = MaterialTheme.colorScheme.error)
        preview?.let { (type, data) ->
            Dialog(onDismissRequest = { preview = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                Surface(Modifier.fillMaxSize()) {
                    Column {
                        TextButton(onClick = { preview = null }, modifier = Modifier.testTag("close-preview")) {
                            Text(stringResource(R.string.close))
                        }
                        if (type == "text/html") OfflinePage(data)
                        else Text(data, Modifier.verticalScroll(rememberScrollState()).padding(16.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun RevisionButton(file: ArtifactHandle, run: String, submit: suspend (String) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    TextButton(onClick = { editing = true }, modifier = Modifier.testTag("edit-$run")) {
        Text(stringResource(R.string.art_edit))
    }
    if (editing) AlertDialog(
        onDismissRequest = { if (!saving) editing = false },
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
                        try { submit(text); editing = false; text = "" }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { failed = true }
                        finally { saving = false }
                    }
                }) { Text(stringResource(R.string.art_submit)) }
        },
        dismissButton = {
            TextButton(onClick = { editing = false }, enabled = !saving) { Text(stringResource(R.string.close)) }
        },
    )
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun OfflinePage(data: String) {
    var error by remember { mutableStateOf(false) }
    if (error) Text(stringResource(R.string.art_script_error))
    AndroidView(modifier = Modifier.fillMaxSize().testTag("offline-page"), factory = { context ->
        WebView(context).apply {
            // A WRAP_CONTENT WebView lets Chromium resolve percentage heights against
            // zero even when Compose has already measured a full-screen AndroidView.
            layoutParams = android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            )
            settings.apply {
                allowFileAccess = false
                allowContentAccess = false
                blockNetworkLoads = true
                domStorageEnabled = false
                setGeolocationEnabled(false)
                javaScriptEnabled = true
            }
            setDownloadListener { _, _, _, _, _ -> }
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                    if (message.messageLevel() == ConsoleMessage.MessageLevel.ERROR) error = true
                    return true
                }
            }
            val origin = "https://${java.util.UUID.randomUUID()}.invalid/index.html"
            val headers = mapOf(
                "Content-Security-Policy" to "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data: blob:; base-uri 'none'; form-action 'none'; frame-src 'none'",
                "Cache-Control" to "no-store",
            )
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                    if (request.isForMainFrame && request.url.toString() == origin)
                        WebResourceResponse("text/html", "UTF-8", 200, "OK", headers, data.byteInputStream())
                    else WebResourceResponse("text/plain", "UTF-8", null)
            }
            post { loadUrl(origin) }
        }
    }, onRelease = { it.stopLoading(); it.destroy() })
}
