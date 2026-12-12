package dev.ai.elements.demo

import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.AgentTaskView
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.ui.chat.AgentTaskCard
import dev.ai.elements.ui.chat.AssistantMessage
import dev.ai.elements.ui.chat.Confirmation
import dev.ai.elements.ui.chat.PromptInput
import dev.ai.elements.ui.chat.UserMessage
import dev.ai.elements.ui.icons.AiIcons
import dev.ai.elements.ui.theme.AiElementStyles
import dev.ai.elements.ui.theme.AiElementsTheme
import dev.ai.elements.ui.theme.AiPalette
import dev.ai.elements.ui.theme.ProvideAiElementStyle
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in, app-private native captures for the style guide. See tools/capture-element-styles.sh. */
@RunWith(AndroidJUnit4::class)
class ElementStyleScreenshotsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun compareStyles() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("elementStyles") == "true")
        check(Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish") { "Use a disposable Android emulator" }
        val output = InstrumentationRegistry.getInstrumentation().targetContext.filesDir.resolve("element-styles")
        check(output.isDirectory || output.mkdirs())
        var language by mutableStateOf("en")
        var dark by mutableStateOf(false)
        var preset by mutableStateOf("plain")
        lateinit var layer: GraphicsLayer
        compose.setContent {
            val base = LocalContext.current
            val device = LocalConfiguration.current
            val config = remember(device, language) {
                Configuration(device).apply { setLocale(Locale.forLanguageTag(language)) }
            }
            val context = remember(base, config) { base.createConfigurationContext(config) }
            CompositionLocalProvider(
                LocalContext provides context, LocalConfiguration provides config,
                LocalResources provides context.resources, LocalDensity provides Density(2.5f, 1f),
            ) {
                AiElementsTheme(dynamicColor = false, darkTheme = dark, palette = AiPalette.VIOLET) {
                    val style = when (preset) {
                        "plain" -> AiElementStyles.Plain
                        "bloom" -> AiElementStyles.bloom()
                        "ink" -> AiElementStyles.ink()
                        "mist" -> AiElementStyles.mist()
                        else -> error("Unknown preset")
                    }
                    val capture = rememberGraphicsLayer()
                    layer = capture
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Box(Modifier.requiredSize(400.dp, 704.dp).recordDocumentationLayer(capture).padding(12.dp)) {
                            key(preset, dark, language) {
                                ProvideAiElementStyle(style) { TripConversation(language == "zh-CN") }
                            }
                        }
                    }
                }
            }
        }

        compose.mainClock.autoAdvance = false
        val presets = listOf("plain", "bloom", "ink", "mist")
        for (lang in listOf("en", "zh-CN")) for (night in listOf(false, true)) for (name in presets) {
            compose.runOnIdle { language = lang; dark = night; preset = name }
            compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
            val filename = "$name-${if (night) "dark" else "light"}-$lang.png"
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            val bitmap = documentationBitmap(layer)
            try {
                assertEquals(1000, bitmap.width)
                assertEquals(1760, bitmap.height)
                output.resolve(filename).outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally {
                bitmap.recycle()
            }
            verifyLayout(filename)
        }
    }

    private fun verifyLayout(filename: String) {
        compose.onNodeWithText("AI Elements").assertIsDisplayed()
        for (tag in listOf("user-message", "assistant-message", "agent-task-trains", "confirmation", "approve", "deny", "prompt-input", "add-attachment", "send-button")) {
            val node = compose.onNodeWithTag(tag, useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode()
            val bounds = node.boundsInRoot
            check(bounds.width + 1 >= node.size.width && bounds.height + 1 >= node.size.height) { "Clipped $tag in $filename" }
        }
        val text = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
            .fetchSemanticsNodes()
        compose.runOnIdle {
            val layouts = mutableListOf<TextLayoutResult>()
            text.forEach { node -> check(node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts) == true) }
            check(layouts.isNotEmpty()) { "Missing text in $filename" }
            for (layout in layouts) {
                // Compose may keep the paragraph's available width for a short unwrapped label.
                // Validate its actual glyph span, last line and height against the measured box.
                val fits = (0 until layout.lineCount).all { line ->
                    !layout.isLineEllipsized(line) &&
                        layout.getLineRight(line) - layout.getLineLeft(line) <= layout.size.width + 1f
                }
                check(fits && !layout.didOverflowHeight && layout.getLineEnd(layout.lineCount - 1) == layout.layoutInput.text.length) {
                    "Text overflow in $filename: ${layout.layoutInput.text.text}"
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TripConversation(chinese: Boolean) {
    fun text(en: String, zh: String) = if (chinese) zh else en
    fun message(id: String, role: Role, body: String) = Message(id, role, listOf(TextPart("text", body)))
    Surface(Modifier.fillMaxSize(), shape = RoundedCornerShape(28.dp), shadowElevation = 2.dp) {
        Column {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(AiIcons.AutoAwesome, null, tint = MaterialTheme.colorScheme.primary)
                        Text("AI Elements", style = MaterialTheme.typography.titleLarge)
                    }
                },
                actions = {
                    IconButton(onClick = {}) { Icon(AiIcons.Checklist, text("Tasks", "任务")) }
                },
                windowInsets = WindowInsets(0, 0, 0, 0),
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .55f))
            Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.SpaceBetween) {
                UserMessage(message("question", Role.USER, text("Find a morning train to Kyoto.", "帮我查明早去京都的直达车。")))
                AssistantMessage(message("answer", Role.ASSISTANT, text(
                    "Take the **8:30** train from Tokyo. It arrives in Kyoto at **10:42**.",
                    "建议坐 **8:30** 从东京出发的直达车，**10:42** 就能到京都。",
                )))
                AgentTaskCard(
                    AgentTaskView(
                        "trains", "travel", "morning", text("Compare morning departures", "比较早班车次"), 1L,
                        status = AgentTaskStatus.COMPLETED,
                        messages = listOf(message("result", Role.ASSISTANT, text(
                            "3 direct trains · Fastest trip 2 h 12 min", "3 趟直达列车 · 最快 2 小时 12 分钟",
                        ))),
                        finishedAt = 2L,
                    ),
                    onOpen = {},
                )
                Confirmation(
                    title = text("Add this trip to your calendar?", "把这段行程加入日历？"),
                    description = text("Tomorrow, 8:30–10:42", "明天 8:30–10:42"),
                    onApprove = {}, onDeny = {},
                )
                PromptInput(
                    value = text("Find a café near Kyoto Station", "找一家京都站附近的咖啡馆"),
                    onValueChange = {}, onSubmit = {}, onStop = {}, busy = false, onAddAttachment = {},
                )
            }
        }
    }
}
