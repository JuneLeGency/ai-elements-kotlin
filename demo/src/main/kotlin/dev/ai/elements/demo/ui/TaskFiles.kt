package dev.ai.elements.demo.ui

import android.annotation.SuppressLint
import android.webkit.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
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
            key(selectedRun, file.id) {
                TaskFileCard(app, task, file, selectedRun, run, ordinal, history, allowed,
                    if (base == null) null else if (original) R.string.art_new else R.string.art_original,
                    switchVersion = { original = !original })
            }
        }
        if (failed || (files?.isEmpty() == true && source == null)) Text(stringResource(R.string.art_error), color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun TaskFileCard(
    app: DemoApplication, task: AgentTask, file: ArtifactHandle, selectedRun: String, run: String,
    ordinal: Int, history: Boolean, allowed: () -> Boolean, versionLabel: Int?, switchVersion: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var failed by remember { mutableStateOf(false) }
    suspend fun load(block: suspend () -> Unit) {
        failed = false
        try { block() } catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true }
    }
    val web = file.mediaType == "text/html"
    val target = remember { artifactStore(app.filesDir, task.id, selectedRun) }
    var title by remember { mutableStateOf<String?>(null) }
    var thumbnail by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var saving by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf(false) }
    val canEdit = !history && file.sizeBytes <= 65536 && task.status == AgentTaskStatus.COMPLETED &&
        app.runtime.coordinates(task)
    val name = file.label.orEmpty()
    suspend fun readContent(): String = withContext(Dispatchers.IO) {
        val body = requireNotNull(target.read(file.id, allowed)).decodeToString()
        if (!web) body else bundlePage(body) {
            val license = app.assets.open("licenses/Three-r128.txt").bufferedReader().use { it.readText() }
            val js = app.assets.open("three-r128.min.js").bufferedReader().use { it.readText() }
            "/*\n$license\n*/\n$js"
        }
    }
    LaunchedEffect(file.id) {
        if (web) load {
            title = withContext(Dispatchers.IO) {
                pageTitle(requireNotNull(target.read(file.id, allowed)).decodeToString())
            }
        }
    }
    fun open() {
        if (busy) return
        busy = true
        scope.launch {
            try { load {
                val text = readContent()
                check(allowed())
                preview = text
            } } finally { busy = false }
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(file.mediaType)) { uri ->
        if (uri != null) scope.launch {
            saving = true
            try { load {
                val bytes = readContent().toByteArray()
                withContext(Dispatchers.IO) {
                    check(allowed() && uri.scheme == "content")
                    requireNotNull(app.contentResolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
                }
                android.widget.Toast.makeText(app, R.string.art_exported, android.widget.Toast.LENGTH_SHORT).show()
            } } finally { saving = false }
        }
    }
    val label = title ?: name
    val action = stringResource(if (web) R.string.art_run else R.string.art_read)
    val caption = if (history) (if (title == null) "" else "$name · ") + stringResource(R.string.art_saved, file.sizeBytes)
        else (if (web) "HTML" else name.substringAfterLast('.').uppercase()) + "   ·   v$ordinal"
    Artifact(label, description = caption, actions = {
        Button(onClick = ::open, enabled = !busy,
            modifier = Modifier.padding(end = 8.dp).testTag(if (history) "history-preview-$run" else "preview-$run"),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) {
            Icon(if (web) DemoIcons.PlayArrow else DemoIcons.Visibility, null, Modifier.size(19.dp))
            Spacer(Modifier.width(4.dp))
            Text(action)
        }
    }) {
        Column {
            thumbnail?.let { image ->
                Image(image.asImageBitmap(), contentDescription = action,
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().height(166.dp).clip(MaterialTheme.shapes.medium)
                        .background(androidx.compose.ui.graphics.Color(image.getPixel(0, 0)))
                        .clickable(onClick = ::open).testTag("thumbnail-$run"))
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                itemVerticalAlignment = Alignment.CenterVertically) {
                if (canEdit) {
                    TextButton(onClick = { editing = true }, modifier = Modifier.testTag("edit-$run")) {
                        Icon(DemoIcons.EditNote, null, Modifier.size(19.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(stringResource(R.string.art_edit))
                    }
                }
                if (versionLabel != null) {
                    TextButton(onClick = switchVersion, enabled = !saving && !busy,
                        modifier = Modifier.testTag("version-$run")) {
                        Text(stringResource(versionLabel))
                    }
                }
                TextButton(onClick = { export.launch(name) }, enabled = !saving && !busy,
                    modifier = Modifier.testTag("export-$run")) {
                    Icon(DemoIcons.Download, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(stringResource(R.string.art_export))
                }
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
                        if (canEdit) TextButton(onClick = { editing = true }, modifier = Modifier.testTag("preview-edit")) {
                            Text(stringResource(R.string.art_edit))
                        }
                        IconButton(onClick = { export.launch(name) }, enabled = !saving) {
                            Icon(DemoIcons.Download, stringResource(R.string.art_export))
                        }
                    }
                    if (web) OfflinePage(data) { if (allowed() && !history) thumbnail = it }
                    else Text(data, Modifier.verticalScroll(rememberScrollState()).padding(16.dp))
                }
            }
        }
    }
    if (editing && canEdit) {
        RevisionDialog(file, dismiss = { editing = false }) { instruction ->
            check(app.requestRevision(task, selectedRun, file, instruction))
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

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun OfflinePage(data: String, capture: (android.graphics.Bitmap) -> Unit) {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    val onFrame by rememberUpdatedState(capture)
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
                // One bounded, in-memory frame from the explicitly opened page only.
                override fun onPageCommitVisible(view: WebView, url: String) {
                    if (url != origin || window == null) return
                    view.postDelayed({
                        if (!view.isAttachedToWindow || !view.hasWindowFocus() || error) return@postDelayed
                        val bounds = android.graphics.Rect()
                        if (!view.getLocalVisibleRect(bounds) || bounds.isEmpty) return@postDelayed
                        val location = IntArray(2)
                        view.getLocationInWindow(location)
                        bounds.offset(location[0], location[1])
                        val height = minOf(bounds.height(), (bounds.width() * 1.18f).toInt())
                        if (height < 1) return@postDelayed
                        val top = bounds.top + (bounds.height() - height) / 2
                        bounds.top = top
                        bounds.bottom = top + height
                        val bitmap = android.graphics.Bitmap.createBitmap(512,
                            (512 * height / bounds.width()).coerceAtLeast(1), android.graphics.Bitmap.Config.ARGB_8888)
                        try {
                            android.view.PixelCopy.request(window, bounds, bitmap, { result ->
                                if (result == android.view.PixelCopy.SUCCESS && view.isAttachedToWindow) onFrame(bitmap)
                            }, view.handler)
                        } catch (_: IllegalArgumentException) { /* Dialog closed before the copy. */ }
                    }, 850)
                }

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
