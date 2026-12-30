@file:OptIn(dev.ai.elements.mermaid.ExperimentalNativeMermaidApi::class)

package dev.ai.elements.demo

import dev.ai.elements.ui.voice.LocalSpeechSettings
import dev.ai.elements.demo.data.speech
import dev.ai.elements.ui.chat.LocalAiElementsRenderers
import dev.ai.elements.ui.chat.AiElementsRenderers
import dev.ai.elements.genui.jsx.jsxCodeBlocks
import dev.ai.elements.genui.a2ui.A2uiPresentationCatalog
import dev.ai.elements.genui.a2ui.a2uiRenderer
import dev.ai.elements.genui.a2ui.A2uiAction
import dev.ai.elements.mcpapps.McpAppActions
import dev.ai.elements.mcpapps.McpAppModelContext
import dev.ai.elements.mcpapps.McpAppsHost
import dev.ai.elements.core.model.DataPart
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.result.contract.ActivityResultContracts
import dev.ai.elements.demo.data.PdfMimeType
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import dev.ai.elements.demo.data.AppLocale
import dev.ai.elements.demo.data.DiagramSize
import dev.ai.elements.demo.data.ThemeMode
import dev.ai.elements.demo.ui.DemoApp
import dev.ai.elements.demo.ui.GalleryLookMenu
import dev.ai.elements.demo.ui.LocalGalleryLookMenu
import dev.ai.elements.demo.ui.PersonalTaskPanel
import dev.ai.elements.demo.ui.LocalChatComposer
import dev.ai.elements.demo.ui.ReferenceDraft
import androidx.compose.runtime.mutableStateOf
import dev.ai.elements.demo.ui.family
import dev.ai.elements.demo.ui.style
import dev.ai.elements.mermaid.NativeMermaidRenderer
import dev.ai.elements.ui.markdown.LocalMermaidRenderer
import dev.ai.elements.ui.markdown.LocalMermaidSizing
import dev.ai.elements.ui.markdown.MermaidRenderer
import dev.ai.elements.ui.markdown.MermaidSizing
import dev.ai.elements.ui.theme.AiElementsTheme
import dev.ai.elements.ui.theme.ProvideAiElementStyle
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val viewModel: ChatViewModel by viewModels()
    private val pickA2uiPdf = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        viewModel.finishA2uiPdf(uri)
    }

    private fun onA2uiAction(action: A2uiAction) {
        if (action.name != "attach_supporting_pdf") {
            viewModel.sendA2uiAction(action)
        } else if (viewModel.beginA2uiPdf(action)) {
            pickA2uiPdf.launch(arrayOf(PdfMimeType))
        }
    }

    // Android 12 and below: apply the in-app language (13+ does it natively).
    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(AppLocale.wrap(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        PermissionBroker.attach(this)
        if (savedInstanceState == null) openTask(intent)
        setContent {
            val appearance by viewModel.settings.appearance.collectAsStateWithLifecycle()
            val dark = when (appearance.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            // System bar icons follow the in-app theme, not just the system night mode.
            DisposableEffect(dark) {
                val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose {}
            }
            AiElementsTheme(
                darkTheme = dark,
                dynamicColor = appearance.dynamicColor,
                palette = appearance.palette,
                contrast = appearance.contrast,
                fontFamily = appearance.font.family,
                codeFontFamily = appearance.codeFont.family(appearance.font),
            ) {
                val renderer = if (appearance.nativeMermaid) NativeMermaidRenderer else MermaidRenderer.WebView
                val sizing = when (appearance.diagramSize) {
                    DiagramSize.SMALL -> MermaidSizing.Small
                    DiagramSize.MEDIUM -> MermaidSizing.Medium
                    DiagramSize.LARGE -> MermaidSizing.Large
                }
                // In-app text size multiplies the system font scale, so every sp in the app follows it.
                val density = LocalDensity.current
                val scaled = remember(density, appearance.textSize) {
                    Density(density.density, density.fontScale * appearance.textSize.scale)
                }
                // Generative UI: A2UI surfaces from any transport, ```jsx previews rendered natively,
                // and MCP Apps (interactive views of MCP tools) in a sandbox.
                val appActions = remember(viewModel) {
                    object : McpAppActions {
                        override fun message(text: String) = viewModel.send(text)
                        override fun modelContext(context: McpAppModelContext) = viewModel.setMcpAppContext(context)
                    }
                }
                McpAppsHost({ id -> viewModel.mcpServers.client(id) }, appActions) { mcpApps ->
                    val renderers = remember(viewModel, mcpApps) {
                        val send: (A2uiAction) -> Unit = ::onA2uiAction
                        AiElementsRenderers(
                            data = mapOf(
                                DataPart.A2UI to a2uiRenderer(catalogs = listOf(A2uiPresentationCatalog), onAction = send),
                                DataPart.MCP_APP to mcpApps,
                            ),
                            codeBlocks = mapOf("jsx" to jsxCodeBlocks(send), "tsx" to jsxCodeBlocks(send)),
                        )
                    }
                    val composer = remember(viewModel) { mutableStateOf<ReferenceDraft?>(null) }
                    ProvideAiElementStyle(appearance.elementLook.style()) {
                        CompositionLocalProvider(
                            LocalChatComposer provides composer,
                            LocalMermaidRenderer provides renderer,
                            LocalMermaidSizing provides sizing,
                            LocalDensity provides scaled,
                            LocalAiElementsRenderers provides renderers,
                            LocalSpeechSettings provides appearance.speech,
                            LocalGalleryLookMenu provides {
                                GalleryLookMenu(appearance.elementLook) { look ->
                                    viewModel.settings.update(viewModel.settings.appearance.value.copy(elementLook = look))
                                }
                            },
                        ) {
                            DemoApp(viewModel)
                        }
                        // Main chat's interactive renderers target the main conversation only.
                        CompositionLocalProvider(
                            LocalMermaidRenderer provides renderer,
                            LocalMermaidSizing provides sizing,
                            LocalDensity provides scaled,
                            LocalChatComposer provides composer,
                        ) { PersonalTaskPanel(viewModel) }
                    }
                }
            }
            // The window background only covers startup; once Compose has drawn,
            // it paints every pixel itself, so drop the extra full-screen layer.
            LaunchedEffect(Unit) {
                withFrameNanos { }
                window.setBackgroundDrawable(null)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        (application as DemoApplication).retryTaskAlerts()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openTask(intent)
    }

    private fun openTask(intent: Intent) {
        val conversationId = intent.getStringExtra(EXTRA_PERSONAL_CONVERSATION)
        val taskId = intent.getStringExtra(EXTRA_PERSONAL_TASK) ?: return
        val runId = intent.getStringExtra(EXTRA_PERSONAL_RUN) ?: return
        lifecycleScope.launch {
            val runtime = viewModel.taskRuntime
            val ready = viewModel.taskAction {
                runtime.restore()
                true
            }
            if (ready) {
                val owner = runtime.tasks.value.singleOrNull { it.id == taskId } ?: return@launch
                // Legacy notifications still carry both IDs. Never resolve them by title or latest run.
                if (conversationId != null && conversationId != owner.conversationId) return@launch
                if (owner.runId != runId && owner.attempts.none { it.runId == runId }) return@launch
                val attention = owner.attentionAction().takeIf { owner.runId == runId }
                if (owner.runId == runId && owner.isActive &&
                    (attention != null || intent.action?.startsWith(ATTENTION_PREFIX) == true) &&
                    intent.action != attention) return@launch
                viewModel.openRun(owner.conversationId, taskId, runId, allowLive = true,
                    attentionAction = attention)
            }
        }
    }

    override fun onDestroy() {
        PermissionBroker.detach(this)
        super.onDestroy()
    }
}
