package dev.ai.elements.demo.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.ai.elements.demo.R
import dev.ai.elements.genui.a2ui.A2uiCatalog
import dev.ai.elements.genui.a2ui.A2uiPresentationCatalog
import dev.ai.elements.genui.a2ui.A2uiState
import dev.ai.elements.genui.a2ui.A2uiSurfaceView
import dev.ai.elements.genui.a2ui.validatePresentationComponent
import dev.ai.elements.genui.a2ui.validatePresentationHierarchy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

private const val MaxPlaygroundChars = 65_536
private val playgroundCatalogs = listOf(A2uiPresentationCatalog)
private val catalogById = (playgroundCatalogs + A2uiCatalog.Basic).associateBy { it.id }

private val playgroundExample = """
    [
      {"version":"1.0","createSurface":{"surfaceId":"checklist","catalogId":"${A2uiCatalog.Basic.id}"}},
      {"version":"1.0","updateComponents":{"surfaceId":"checklist","components":[
        {"id":"root","component":"Card","child":"body"},
        {"id":"body","component":"Column","children":["caption","send"]},
        {"id":"caption","component":"Text","text":{"@path":"/caption"}},
        {"id":"send","component":"Button","child":"send_label","action":{"event":{
          "name":"review_checklist","context":{"caption":{"@path":"/caption"}}
        }}},
        {"id":"send_label","component":"Text","text":"Review checklist"}
      ]}},
      {"version":"1.0","updateDataModel":{"surfaceId":"checklist","path":"/caption","value":"Three items to review"}}
    ]
""".trimIndent()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun A2uiPlayground(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var source by rememberSaveable { mutableStateOf(playgroundExample) }
    var session by remember { mutableStateOf<PlaygroundSession?>(null) }
    var issue by remember { mutableStateOf<String?>(null) }
    var action by remember { mutableStateOf<String?>(null) }
    val invalidInput = stringResource(R.string.playground_invalid)
    val importError = stringResource(R.string.playground_import_failed)
    fun replaceSource(value: String) {
        source = value
        session = null
        issue = null
        action = null
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val imported = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                        val buffer = CharArray(MaxPlaygroundChars + 1)
                        var length = 0
                        while (length < buffer.size) {
                            val count = reader.read(buffer, length, buffer.size - length)
                            if (count < 0) break
                            length += count
                        }
                        check(length <= MaxPlaygroundChars)
                        String(buffer, 0, length)
                    }
                }.getOrNull()
            }
            if (imported == null) issue = importError else replaceSource(imported)
        }
    }
    fun start(applyAll: Boolean) {
        val messages = parsePlaygroundMessages(source)
        if (messages == null) {
            issue = invalidInput
            return
        }
        action = null
        val next = PlaygroundSession(messages)
        session = next
        issue = next.advance(applyAll)
    }
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.gallery_a2ui_playground)) },
            navigationIcon = { BackArrow(onBack) },
        )
    }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        picker.launch(arrayOf("application/json", "text/plain", "application/x-ndjson", "application/jsonl", "application/octet-stream"))
                    },
                    modifier = Modifier.testTag("a2ui-playground-import"),
                ) {
                    Text(stringResource(R.string.playground_import))
                }
                OutlinedButton(onClick = { replaceSource(playgroundExample) }) {
                    Text(stringResource(R.string.playground_example))
                }
            }
            OutlinedTextField(
                value = source,
                onValueChange = { if (it.length <= MaxPlaygroundChars) replaceSource(it) },
                modifier = Modifier.fillMaxWidth().testTag("a2ui-playground-source"),
                label = { Text("A2UI JSON / JSONL") },
                minLines = 4,
                maxLines = 8,
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { start(applyAll = true) }, modifier = Modifier.testTag("a2ui-playground-preview")) {
                    Text(stringResource(R.string.playground_preview))
                }
                OutlinedButton(
                    onClick = {
                        val current = session
                        if (current == null || !current.hasNext) start(applyAll = false)
                        else issue = current.advance(applyAll = false)
                    },
                    modifier = Modifier.testTag("a2ui-playground-step"),
                ) { Text(stringResource(R.string.playground_step)) }
            }
            issue?.let {
                Text(it, Modifier.testTag("a2ui-playground-error"), color = MaterialTheme.colorScheme.error)
            }
            session?.let { current ->
                Text(stringResource(R.string.playground_position, current.position, current.total))
                current.state.surfaces.forEach { surface ->
                    A2uiSurfaceView(surface, catalogs = playgroundCatalogs, onAction = { action = it.toMessage().toString() })
                }
            }
            action?.let {
                Text(stringResource(R.string.playground_action), style = MaterialTheme.typography.titleSmall)
                SelectionContainer {
                    Text(it, Modifier.testTag("a2ui-playground-action"), fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}

private fun parsePlaygroundMessages(source: String): List<JsonObject>? {
    val text = source.trim().removePrefix("\uFEFF")
    val parsed = runCatching { Json.parseToJsonElement(text) }.getOrNull()
    val values = when (parsed) {
        is JsonArray -> parsed
        is JsonObject -> (parsed["messages"] as? JsonArray) ?: listOf(parsed)
        null -> runCatching { text.lineSequence().filter(String::isNotBlank).map(Json::parseToJsonElement).toList() }.getOrNull()
        else -> null
    } ?: return null
    return values.filterIsInstance<JsonObject>().takeIf { it.isNotEmpty() && it.size == values.size }
}

private class PlaygroundSession(private val messages: List<JsonObject>) {
    val state = A2uiState(catalogs = playgroundCatalogs)
    private val surfaceComponents = mutableMapOf<String, MutableMap<String, JsonObject>>()
    var position by mutableStateOf(0)
        private set
    val total: Int get() = messages.size
    val hasNext: Boolean get() = position < total

    fun advance(applyAll: Boolean): String? {
        do {
            val message = messages[position++]
            val error = catalogError(message) ?: state.process(message).firstNotNullOfOrNull {
                (it["error"] as? JsonObject)?.text("message")
            }
            if (error != null) return "#$position · $error"
            recordComponents(message)
        } while (applyAll && hasNext)
        return null
    }

    private fun recordComponents(message: JsonObject) {
        (message["deleteSurface"] as? JsonObject)?.text("surfaceId")?.let { surfaceComponents.remove(it); return }
        val body = (message["createSurface"] as? JsonObject) ?: (message["updateComponents"] as? JsonObject) ?: return
        val id = body.text("surfaceId") ?: return
        val target = surfaceComponents.getOrPut(id) { mutableMapOf() }
        for (comp in (body["components"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()) {
            comp.text("id")?.let { target[it] = comp }
        }
    }

    private fun catalogError(message: JsonObject): String? {
        val create = message["createSurface"] as? JsonObject
        val body = create ?: message["updateComponents"] as? JsonObject ?: return null
        val catalogId = if (create != null) body.text("catalogId")
        else body.text("surfaceId")?.let { state.surface(it)?.catalogId }
        if (catalogId != null && catalogId !in catalogById) return "Unknown Catalog: $catalogId"
        val incoming = (body["components"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        for (component in incoming) {
            val type = component.text("component") ?: return "A component is missing its component type"
            val selected = component.text("@catalogId") ?: component.text("catalogId") ?: catalogId
            val actual = if (selected == null) A2uiCatalog.Basic else catalogById[selected]
            if (actual == null || type !in actual.components) return "Unsupported component: $type"
            if (actual == A2uiPresentationCatalog) {
                validatePresentationComponent(component)?.let { return it }
            }
        }
        val surfaceId = body.text("surfaceId")
        val candidate = buildMap {
            if (create == null && surfaceId != null) surfaceComponents[surfaceId]?.let(::putAll)
            for (comp in incoming) {
                comp.text("id")?.let { put(it, comp) }
            }
        }
        return validatePresentationHierarchy(candidate)
    }
}

private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
