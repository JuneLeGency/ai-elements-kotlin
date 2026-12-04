package dev.ai.elements.genui.google

import androidx.a2ui.compose.ui.catalog.A2uiBasicCatalogV1
import androidx.a2ui.model.protocol.A2uiClientEventMessage
import androidx.compose.material3.a2ui.catalog.MaterialA2uiBasicCatalogV1Defaults
import androidx.compose.material3.a2ui.catalog.materialA2uiBasicCatalogV1
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.test.hasSetTextAction
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class GoogleCardTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun editAndSubmit() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val defaults = MaterialA2uiBasicCatalogV1Defaults
        val session = GoogleCardSession(materialA2uiBasicCatalogV1(
            image = defaults.image { _, _, _, _, _ -> },
            video = defaults.video { _, _, _ -> },
            audioPlayer = defaults.audioPlayer { _, _, _, _ -> },
            functions = A2uiBasicCatalogV1.Functions(context),
        ))
        val action = AtomicReference<A2uiClientEventMessage>()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val component = android.content.ComponentName(context, ComponentActivity::class.java).flattenToString()
        android.os.ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand("am start -W -n $component")
        ).use { check(it.bufferedReader().readText().contains("Status: ok")) }
        instrumentation.runOnMainSync {
            val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<ComponentActivity>().single()
            activity.setContent {
                LaunchedEffect(session) { session.collectMessages() }
                LaunchedEffect(session) { session.actions.collect { if (it is A2uiClientEventMessage) action.set(it) } }
                GoogleCardSurfaces(session)
            }
        }
        session.receive("""{"version":"v0.9","createSurface":{"surfaceId":"form","catalogId":"${A2uiBasicCatalogV1.CatalogId}"}}""")
        session.receive("""{"version":"v0.9","updateComponents":{"surfaceId":"form","components":[
          {"id":"root","component":"Column","children":["field","button"]},
          {"id":"field","component":"TextField","label":"Name","value":{"path":"/guest"}},
          {"id":"label","component":"Text","text":"Confirm"},
          {"id":"button","component":"Button","child":"label","action":{"event":{"name":"confirm","context":{"guest":{"path":"/guest"}}}}}
        ]}}""")
        compose.waitUntil(10000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasSetTextAction()).performTextReplacement("Jane")
        compose.onNodeWithText("Confirm").performClick()
        compose.waitUntil(10000) { action.get() != null }
        assertEquals("form", action.get().surfaceId)
        assertEquals("confirm", action.get().type)
        assertEquals("Jane", action.get().context["guest"])
    }
}
