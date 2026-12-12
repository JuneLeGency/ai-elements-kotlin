package dev.ai.elements.demo.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import dev.ai.elements.core.chat.QueuedMessage
import dev.ai.elements.demo.samples.ComponentExamples
import dev.ai.elements.core.model.DataPart
import dev.ai.elements.core.model.FilePart
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.ReasoningPart
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.SourcePart
import dev.ai.elements.core.model.Suggestion
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ToolKind
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.core.model.Usage
import dev.ai.elements.demo.R
import dev.ai.elements.ui.chat.BranchSelector
import dev.ai.elements.ui.chat.ChainOfThought
import dev.ai.elements.ui.chat.Checkpoint
import dev.ai.elements.ui.chat.ContextUsage
import dev.ai.elements.ui.chat.DataPartView
import dev.ai.elements.ui.chat.FileAttachment
import dev.ai.elements.ui.chat.InlineCitation
import dev.ai.elements.ui.chat.MessageItem
import dev.ai.elements.ui.chat.OpenInChat
import dev.ai.elements.ui.chat.Plan
import dev.ai.elements.ui.chat.PromptInput
import dev.ai.elements.ui.chat.Queue
import dev.ai.elements.ui.chat.Reasoning
import dev.ai.elements.ui.chat.Sources
import dev.ai.elements.ui.chat.StepStatus
import dev.ai.elements.ui.chat.Suggestions
import dev.ai.elements.ui.chat.Task
import dev.ai.elements.ui.chat.ToolCall
import dev.ai.elements.ui.chat.ToolPartView
import dev.ai.elements.ui.chat.WorkflowStep
import dev.ai.elements.ui.code.Artifact
import dev.ai.elements.ui.code.WebPreview
import dev.ai.elements.ui.markdown.CodeBlock
import dev.ai.elements.ui.markdown.MarkdownContent
import dev.ai.elements.ui.markdown.MermaidDiagram
import dev.ai.elements.ui.workflow.CanvasEdge
import dev.ai.elements.ui.workflow.CanvasNode
import dev.ai.elements.ui.workflow.NodeTone
import dev.ai.elements.ui.workflow.WorkflowCanvas
import kotlinx.serialization.json.Json

/**
 * Every AI Elements component with sample data, grouped by category ([GalleryCatalog]): filter
 * chips pick a category, a 1–3 column staggered grid by width shows its samples under headings.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GalleryScreen(onBack: (() -> Unit)? = null) {
    var playgroundOpen by rememberSaveable { mutableStateOf(false) }
    if (playgroundOpen) {
        A2uiPlayground(onBack = { playgroundOpen = false })
        return
    }
    var appointmentOpen by rememberSaveable { mutableStateOf(false) }
    if (appointmentOpen) {
        AppointmentDemo(onBack = { appointmentOpen = false })
        return
    }
    var financeOpen by rememberSaveable { mutableStateOf(false) }
    if (financeOpen) {
        FinanceDemo(onBack = { financeOpen = false })
        return
    }
    var category by rememberSaveable { mutableStateOf<GalleryCategory?>(null) }
    val grid = rememberLazyStaggeredGridState()
    LaunchedEffect(category) { grid.scrollToItem(0) }
    val sections = remember(category) {
        GalleryCatalog.filter { category == null || it.category == category }.groupBy { it.category }
    }
    Scaffold(containerColor = Color.Transparent, topBar = {
        Column {
            TopAppBar(
                title = { Text(stringResource(R.string.nav_components)) },
                actions = {
                    TextButton(onClick = { playgroundOpen = true }, modifier = Modifier.testTag("gallery-a2ui-playground")) {
                        Text("A2UI")
                    }
                    TextButton(onClick = { appointmentOpen = true }, modifier = Modifier.testTag("gallery-appointment-demo")) {
                        Text(stringResource(R.string.gallery_appointment_demo))
                    }
                    TextButton(onClick = { financeOpen = true }, modifier = Modifier.testTag("gallery-finance-demo")) {
                        Text(stringResource(R.string.gallery_finance_demo))
                    }
                },
                navigationIcon = { onBack?.let { BackArrow(it) } },
                colors = transparentAppBarColors(),
            )
            // Keep style switching reachable even when the category strip scrolls off its start.
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    modifier = Modifier.weight(1f).testTag("gallery-filters"),
                ) {
                    item(key = "all") {
                        FilterChip(selected = category == null, onClick = { category = null }, label = { Text(stringResource(R.string.gallery_all)) }, modifier = Modifier.testTag("gallery-filter-all"))
                    }
                    items(GalleryCategory.entries, key = { it.slug }) { c ->
                        FilterChip(selected = category == c, onClick = { category = c }, label = { Text(stringResource(c.label)) }, modifier = Modifier.testTag("gallery-filter-${c.slug}"))
                    }
                }
                LocalGalleryLookMenu.current()
            }
        }
    }) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            LazyVerticalStaggeredGrid(
                columns = StaggeredGridCells.Adaptive(360.dp),
                state = grid,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalItemSpacing = 16.dp,
                modifier = Modifier.widthIn(max = 1440.dp).fillMaxSize().testTag("gallery"),
            ) {
                sections.forEach { (group, samples) ->
                    item(key = "section-${group.slug}", contentType = "heading", span = StaggeredGridItemSpan.FullLine) {
                        Text(
                            stringResource(group.label),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(top = 8.dp).testTag("gallery-section-${group.slug}"),
                        )
                    }
                    samples.forEach { sample ->
                        item(
                            key = sample.id,
                            contentType = sample.category,
                            span = if (sample.id in wideGallerySamples) StaggeredGridItemSpan.FullLine else StaggeredGridItemSpan.SingleLane,
                        ) {
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                                GallerySampleSection(
                                    sample.title,
                                    Modifier.widthIn(max = if (sample.id in wideGallerySamples) 960.dp else 480.dp)
                                        .testTag("gallery-card-${sample.id}").traceSampleLayout(sample.id),
                                ) {
                                    sample.content()
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private val wideGallerySamples = setOf("conversation", "agent-computer", "workflow-canvas")

private fun Modifier.traceSampleLayout(id: String): Modifier = layout { measurable, constraints ->
    android.os.Trace.beginSection("Gallery measure: $id")
    val placeable = try {
        measurable.measure(constraints)
    } finally {
        android.os.Trace.endSection()
    }
    layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
}

@Composable
internal fun GallerySampleSection(title: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}

private const val SampleMarkdown = """
### Markdown
Supports **bold**, *italic*, ~~strike~~, `inline code` and [links](https://m3.material.io).

- Bullet lists
  - with nesting
1. Numbered lists

> Block quotes for callouts.

| Component | Web | Compose |
|---|---|---|
| Message | ✅ | ✅ |
| Reasoning | ✅ | ✅ |
| Mermaid | — | ✅ |
"""

private const val FlowchartSample = """flowchart TD
    A[User prompt] --> B{Needs a tool?}
    B -->|yes| C[Call tool]
    C --> D[Observe result]
    D --> B
    B -->|no| E[Stream answer]"""

private const val SequenceSample = """sequenceDiagram
    autonumber
    participant U as User
    participant A as App
    participant M as Model
    U->>A: Ask question
    A->>M: messages + tools
    M-->>A: tool_call
    A->>A: run tool
    A->>M: tool result
    M-->>A: streamed text
    A-->>U: Markdown + diagram"""

private const val ClassSample = """classDiagram
    class ChatBackend {
      <<interface>>
      +stream(history) Flow~ChatEvent~
    }
    ChatBackend <|.. OpenAiChatBackend
    ChatBackend <|.. AnthropicBackend
    ChatBackend <|.. UiMessageStreamBackend
    ChatBackend <|.. MockAgentBackend
    ChatController --> ChatBackend"""

private const val PieSample = """pie title Tokens by part
    "Text" : 62
    "Reasoning" : 28
    "Tool I/O" : 10"""

private val GallerySources = listOf(
    SourcePart("s1", "https://elements.ai-sdk.dev", "AI Elements"),
    SourcePart("s2", "https://m3.material.io/blog/building-with-m3-expressive", "M3 Expressive"),
    SourcePart("s3", "https://developer.android.com/develop/ui/compose/designsystems/material3", "Material 3 in Compose"),
)

private val sampleAssistant = Message(
    id = "gallery-a",
    role = Role.ASSISTANT,
    parts = listOf(
        ReasoningPart("r", "The user wants a summary; I'll keep it short.", durationMs = 2400),
        TextPart("t", "Here's a **short** answer with `inline code`."),
        SourcePart("s1", "https://elements.ai-sdk.dev", "AI Elements"),
        SourcePart("s2", "https://m3.material.io", "Material 3"),
    ),
)

/** A delegation to a researcher sub-agent, live (with a nested tool awaiting approval) or finished. */
private fun sampleDelegation(running: Boolean): ToolPart {
    val nested = Message(
        "g-sub", Role.ASSISTANT,
        listOf(
            ReasoningPart("g-sub-r", "The user wants AG-UI in two sentences; check the docs first.", durationMs = 1800),
            ToolPart("g-sub-t", "search_docs", ToolState.OUTPUT_AVAILABLE, """{"query":"AG-UI"}""", output = "[1] AG-UI protocol: an open, event-based protocol…"),
            ToolPart(
                "g-sub-t2", "notes__save_note",
                if (running) ToolState.APPROVAL_REQUESTED else ToolState.OUTPUT_AVAILABLE,
                """{"title":"AG-UI","content":"Event-based agent ↔ UI protocol"}""",
                output = if (running) null else "Saved note “AG-UI”.",
                title = "Save note", source = "Notes",
            ),
        ) + if (running) emptyList() else listOf(TextPart("g-sub-x", "**AG-UI** is an open, event-based protocol that streams an agent's text, tool calls and state to any UI.")),
    )
    return ToolPart(
        if (running) "g-d1" else "g-d2", "delegate_task",
        if (running) ToolState.INPUT_AVAILABLE else ToolState.OUTPUT_AVAILABLE,
        """{"agent_name":"researcher","task":"Explain the AG-UI protocol in two sentences and save a note about it."}""",
        output = if (running) null else nested.text,
        subagent = nested,
        kind = ToolKind.Delegation("researcher", "Explain the AG-UI protocol in two sentences and save a note about it."),
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
internal val BaseSamples: Map<String, @Composable () -> Unit> = listOf<Pair<String, @Composable () -> Unit>>(
    "Messages" to {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            MessageItem(Message("gallery-u", Role.USER, listOf(TextPart("u", "Summarise AI Elements in one line"))))
            MessageItem(sampleAssistant, onRegenerate = {})
        }
    },
    "Reasoning" to {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Reasoning(ReasoningPart("g-r1", "Comparing the options…\nOption A is simpler.", isStreaming = true))
            Reasoning(ReasoningPart("g-r2", "Weighed three approaches and picked the simplest.", durationMs = 4200))
        }
    },
    "Tool calls" to {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ToolCall(ToolPart("g-t1", "get_current_time", ToolState.INPUT_AVAILABLE, """{"timezone":"Asia/Tokyo"}"""))
            ToolCall(ToolPart("g-t2", "calculate", ToolState.OUTPUT_AVAILABLE, """{"expression":"6*7"}""", output = "42"))
            ToolCall(ToolPart("g-t3", "fetch_url", ToolState.OUTPUT_ERROR, """{"url":"https://x"}""", errorText = "Timed out"))
            // MCP tool with a title, reporting progress; a skill load.
            ToolCall(ToolPart("g-t6", "notes__count_slowly", ToolState.INPUT_AVAILABLE, """{"to":5}""", output = "Counted 3 60%", title = "Count slowly", source = "Notes", preliminary = true))
            ToolCall(ToolPart("g-t7", "load_capability", ToolState.OUTPUT_AVAILABLE, """{"id":"mermaid-diagrams"}""", output = "# Skill: mermaid-diagrams", kind = ToolKind.Skill("mermaid-diagrams")))
        }
    },
    "Sub-agents" to {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ToolPartView(sampleDelegation(running = true), onToolApproval = { _, _ -> })
            ToolPartView(sampleDelegation(running = false))
        }
    },
    "Confirmation (tool approval)" to {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ToolCall(
                ToolPart("g-t4", "copy_to_clipboard", ToolState.APPROVAL_REQUESTED, """{"text":"Hello"}"""),
                onApproval = {},
            )
            ToolCall(ToolPart("g-t5", "delete_files", ToolState.OUTPUT_DENIED, """{"path":"/"}"""))
        }
    },
    "Context (token usage)" to {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ContextUsage(Usage(inputTokens = 12_480, outputTokens = 1_730))
            ContextUsage(Usage(inputTokens = 96_000, outputTokens = 4_000), contextWindow = 128_000)
        }
    },
    "Chain of thought" to {
        ChainOfThought(
            listOf(
                WorkflowStep("Searching the web", "Looked for Compose adaptive layouts", StepStatus.COMPLETE, listOf("developer.android.com", "m3.material.io")),
                WorkflowStep("Reading sources", "Comparing window size classes", StepStatus.COMPLETE),
                WorkflowStep("Drafting the answer", status = StepStatus.ACTIVE),
            ),
        )
    },
    "Agent work queue" to { ComponentExamples.WorkQueueExample() },
    "Agent trace" to { ComponentExamples.TraceExample() },
    "Plan" to {
        Plan(
            title = "Add tablet support",
            description = "Three steps, about an hour",
            steps = listOf(
                WorkflowStep("Measure window width classes", status = StepStatus.COMPLETE),
                WorkflowStep("Swap bottom bar for a navigation rail", status = StepStatus.ACTIVE),
                WorkflowStep("Show history as a side pane"),
            ),
        )
    },
    "Task" to {
        Task(
            "Refactor the chat screen",
            listOf(
                WorkflowStep("Read files", badges = listOf("ChatScreen.kt", "DemoApp.kt"), status = StepStatus.COMPLETE),
                WorkflowStep("Edited 2 files", badges = listOf("Conversation.kt"), status = StepStatus.ACTIVE),
            ),
        )
    },
    "Math (KaTeX)" to {
        MarkdownContent("Inline: \$\\pi r^2\$, \$a \\times b \\leq c\$\n\n\$\$\n\\int_0^\\infty e^{-x^2}\\,dx = \\frac{\\sqrt{\\pi}}{2}\n\$\$")
    },
    "Artifact" to {
        Artifact(
            title = "fibonacci.kt",
            description = "Generated code",
            actions = {
                IconButton(onClick = {}) { Icon(DemoIcons.ContentCopy, "Copy") }
                IconButton(onClick = {}) { Icon(DemoIcons.Download, "Download") }
            },
        ) {
            CodeBlock("fun fib(n: Int): Long =\n    if (n < 2) n.toLong() else fib(n - 1) + fib(n - 2)", "kotlin")
        }
    },
    "Web preview" to {
        WebPreview(
            url = "about:blank",
            html = "<html><body style='font-family:sans-serif;padding:16px'><h2>Generated page</h2>" +
                "<p>Agents can emit HTML that previews here.</p><button onclick=\"this.innerText='Clicked!'\">Try me</button></body></html>",
            height = 200.dp,
        )
    },
    "Image" to {
        val image = rememberGalleryMedia { SampleImageDataUrl }
        androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().height(160.dp)) {
            if (image != null) FileAttachment(FilePart("g-img", "image/png", image), imageHeight = 160.dp)
        }
    },
    "Branch" to {
        var version by remember { mutableStateOf(1) }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(listOf("A concise answer.", "A longer, more detailed answer.", "A playful answer!")[version])
            BranchSelector(version, 3, onSelect = { version = it })
        }
    },
    "Checkpoint" to { Checkpoint(onRestore = {}) },
    "Queue" to {
        Queue(
            items = listOf(
                QueuedMessage("q1", "Also add a dark theme"),
                QueuedMessage("q2", "Then write the release notes"),
            ),
            paused = true,
            onRemove = {},
            onSendNow = {},
        )
    },
    "Inline citation" to {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MarkdownContent(
                "AI Elements ships chat components [1], styled here with M3 Expressive [2][3].",
                citations = GallerySources,
            )
            InlineCitation(GallerySources)
        }
    },
    "Open in chat" to {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Continue this prompt elsewhere", Modifier.weight(1f))
            OpenInChat("Explain Material 3 Expressive in three bullet points")
        }
    },
    "Data parts (data-plan, data-task)" to {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            DataPartView(
                DataPart(
                    "d1", "plan",
                    Json.parseToJsonElement(
                        """{"title":"Ship v1","description":"streamed by the agent","streaming":true,""" +
                            """"steps":[{"label":"Write code","status":"complete"},{"label":"Test","status":"active"},"Release"]}""",
                    ),
                ),
            )
            DataPartView(DataPart("d2", "weather", Json.parseToJsonElement("""{"city":"Tokyo","tempC":21}""")))
        }
    },
    "Canvas / Node / Edge" to {
        val nodes = listOf(
            CanvasNode("a", "Prompt", "User question", DpOffset(80.dp, 0.dp), DemoIcons.Person, NodeTone.NEUTRAL),
            CanvasNode("b", "search_docs", "3 results", DpOffset(0.dp, 120.dp), DemoIcons.Build, NodeTone.TERTIARY),
            CanvasNode("c", "calculate", "42", DpOffset(220.dp, 120.dp), DemoIcons.Build, NodeTone.TERTIARY),
            CanvasNode("d", "Answer", "Streaming…", DpOffset(80.dp, 240.dp), DemoIcons.AutoAwesome, status = StepStatus.ACTIVE),
        )
        val edges = listOf(
            CanvasEdge("a", "b"), CanvasEdge("a", "c"),
            CanvasEdge("b", "d", label = "sources", animated = true), CanvasEdge("c", "d", animated = true),
        )
        WorkflowCanvas(nodes, edges, Modifier.fillMaxWidth().height(300.dp).clip(MaterialTheme.shapes.large), showControls = false)
    },
    "Sources" to {
        Sources(sampleAssistant.parts.filterIsInstance<SourcePart>())
    },
    "Markdown" to { MarkdownContent(SampleMarkdown.trim()) },
    "Code review" to { ComponentExamples.CodeReviewExample() },
    "Code block" to {
        CodeBlock(
            "data class Message(\n    val id: String,\n    val role: Role,\n    val parts: List<Part>,\n)",
            "kotlin",
        )
    },
    "Mermaid · flowchart" to { MermaidDiagram(FlowchartSample) },
    "Mermaid · sequence" to { MermaidDiagram(SequenceSample) },
    "Mermaid · class" to { MermaidDiagram(ClassSample) },
    "Mermaid · pie" to { MermaidDiagram(PieSample) },
    "Mermaid · streaming" to { MermaidDiagram("flowchart LR\n  A --> B", complete = false) },
    "Suggestions" to {
        Suggestions(
            listOf(Suggestion("Plan a trip"), Suggestion("Explain transformers"), Suggestion("Draw an ER diagram")),
            onSelect = {},
        )
    },
    "Prompt input" to {
        var text by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        PromptInput(
            value = text,
            onValueChange = { text = it },
            onSubmit = { busy = true },
            onStop = { busy = false },
            busy = busy,
        )
    },
    "Loading indicators" to {
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
            LoadingIndicator(Modifier.size(48.dp))
            ContainedLoadingIndicator(Modifier.size(48.dp))
        }
    },
).toMap() + NewGallerySamples.toMap()

/** A tiny generated gradient PNG, as a model-returned image would arrive. */
private val SampleImageDataUrl: String by lazy {
    val bitmap = android.graphics.Bitmap.createBitmap(320, 160, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    val paint = android.graphics.Paint().apply {
        shader = android.graphics.LinearGradient(0f, 0f, 320f, 160f, 0xFF6750A4.toInt(), 0xFF7D5260.toInt(), android.graphics.Shader.TileMode.CLAMP)
    }
    canvas.drawRect(0f, 0f, 320f, 160f, paint)
    paint.shader = null
    paint.color = android.graphics.Color.WHITE
    paint.textSize = 28f
    canvas.drawText("Generated image", 60f, 90f, paint)
    val out = java.io.ByteArrayOutputStream()
    bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
    "data:image/png;base64," + android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
}
