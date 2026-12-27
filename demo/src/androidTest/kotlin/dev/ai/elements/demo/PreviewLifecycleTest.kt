package dev.ai.elements.demo

import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.ui.code.Artifact
import dev.ai.elements.ui.code.WebPreview
import dev.ai.elements.ui.theme.AiElementsTheme
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class PreviewLifecycleTest {
    @get:Rule val compose = createComposeRule()

    @Test fun replacementAndRemovalFollowContentIdentity() {
        assumeTrue(android.os.Build.VERSION.SDK_INT >= 29)
        val page = mutableStateOf("one")
        val unrelated = mutableStateOf(0)
        compose.setContent {
            AiElementsTheme {
                if (page.value.isNotEmpty()) {
                    WebPreview("about:blank", html = "<title>${page.value}</title><p>test</p>",
                        height = (240 + unrelated.value).dp)
                }
            }
        }
        fun find(v: View): WebView? = when (v) {
            is WebView -> v
            is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it)) }
            else -> null
        }
        fun current() = android.view.inspector.WindowInspector.getGlobalWindowViews().firstNotNullOfOrNull { find(it) }
        fun waitFor(title: String) = compose.waitUntil(12000) {
            compose.runOnUiThread { current()?.title == title }
        }
        waitFor("one")
        val first = compose.runOnIdle { current()!! }
        unrelated.value++
        compose.runOnIdle { assertSame(first, current()) }
        page.value = "two"
        waitFor("two")
        compose.runOnIdle {
            assertFalse(first.isAttachedToWindow)
            assertFalse(current()!!.canGoBack())
        }
        // Simulate the platform signal on this view only, without killing a shared renderer.
        @Suppress("DEPRECATION") // Android provides the real detail object only on a renderer exit.
        val lost = compose.runOnIdle {
            val second = requireNotNull(current())
            check(second.webViewClient.onRenderProcessGone(second, object : android.webkit.RenderProcessGoneDetail() {
                override fun didCrash() = false
                override fun rendererPriorityAtExit() = 0
            }))
            second
        }
        val retry = InstrumentationRegistry.getInstrumentation().targetContext.getString(dev.ai.elements.ui.R.string.ai_retry)
        compose.onNodeWithText(retry).assertIsDisplayed().performClick()
        waitFor("two")
        compose.runOnIdle { assertFalse(lost.isAttachedToWindow) }
        page.value = ""
        compose.runOnIdle { assertNull(current()) }
    }

    @Test fun largeTypeKeepsTitleAndActionVisible() {
        compose.setContent {
            AiElementsTheme {
                val scale = LocalDensity.current.density
                CompositionLocalProvider(LocalDensity provides Density(scale, 1.65f)) {
                    Box(Modifier.width(272.dp).testTag("narrow")) {
                        Artifact("季度旅行计划", description = "HTML · v2", actions = {
                            Button({}, Modifier.testTag("open")) { Text("打开离线预览") }
                        }) { Text("本地副本") }
                    }
                }
            }
        }
        compose.onNodeWithTag("open").assertIsDisplayed()
        val title = compose.onNodeWithText("季度旅行计划").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val action = compose.onNodeWithTag("open").fetchSemanticsNode().boundsInRoot
        val inst = InstrumentationRegistry.getInstrumentation()
        if (inst.targetContext.packageName.startsWith("dev.ai.elements.demo.recovery.")) {
            inst.targetContext.filesDir.resolve("adaptive.png").outputStream().use {
                inst.uiAutomation.takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        assertTrue("Action should wrap below the title", action.top >= title.bottom)
    }
}
