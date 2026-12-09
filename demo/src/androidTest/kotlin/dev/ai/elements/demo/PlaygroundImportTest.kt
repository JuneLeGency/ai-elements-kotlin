package dev.ai.elements.demo

import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import dev.ai.elements.demo.ui.GalleryScreen
import dev.ai.elements.ui.theme.AiElementsTheme
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class PlaygroundImportTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun importsAJsonlFileThroughTheAndroidPicker() {
        assumeTrue("Pass playgroundImport=true on an English Android test device",
            InstrumentationRegistry.getArguments().getString("playgroundImport") == "true" && Build.VERSION.SDK_INT >= 29)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val resolver = instrumentation.targetContext.contentResolver
        val fileName = "preview-${UUID.randomUUID().toString().take(8)}.jsonl"
        val uri = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/x-ndjson")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        }))
        try {
            val stream = """
                {"version":"1.0","createSurface":{"surfaceId":"imported"}}
                {"version":"1.0","updateComponents":{"surfaceId":"imported","components":[{"id":"root","component":"Text","text":"Imported fixture rendered"}]}}
            """.trimIndent()
            checkNotNull(resolver.openOutputStream(uri)).bufferedWriter().use { it.write(stream) }
            val device = UiDevice.getInstance(instrumentation)
            compose.setContent { AiElementsTheme(dynamicColor = false) { GalleryScreen() } }
            compose.onNodeWithTag("gallery-a2ui-playground").performClick()
            compose.onNodeWithTag("a2ui-playground-import").performClick()

            val item = By.text(fileName)
            if (!device.wait(Until.hasObject(item), 3_000)) {
                device.findObject(By.desc("Show roots"))?.click()
                checkNotNull(device.wait(Until.findObject(By.text("Downloads")), 10_000)).click()
            }
            checkNotNull(device.wait(Until.findObject(item), 15_000)).click()
            compose.waitUntil(10_000) {
                compose.onAllNodes(hasTestTag("a2ui-playground-source") and hasText(stream))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("a2ui-playground-preview").performScrollTo().performClick()
            compose.onNodeWithText("Imported fixture rendered").assertExists()
        } finally {
            resolver.delete(uri, null, null)
        }
    }
}
