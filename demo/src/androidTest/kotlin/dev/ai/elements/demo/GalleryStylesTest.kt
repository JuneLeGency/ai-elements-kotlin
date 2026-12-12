package dev.ai.elements.demo

import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.demo.data.ElementLook
import dev.ai.elements.demo.ui.GalleryCatalog
import dev.ai.elements.demo.ui.GallerySample
import dev.ai.elements.demo.ui.GallerySampleSection
import dev.ai.elements.demo.ui.style
import dev.ai.elements.ui.theme.AiElementsTheme
import dev.ai.elements.ui.theme.ProvideAiElementStyle
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in layout smoke test. Every catalog addition participates automatically. */
@RunWith(AndroidJUnit4::class)
class GalleryStylesTest {
    @get:Rule val compose = createComposeRule()

    @Test fun everySampleChangesStyleInPlace() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("styleMatrix") == "true")
        check(Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish") { "Use a disposable emulator" }
        val filter = args.getString("catalogFilter")?.split(",")
        val samples = GalleryCatalog.filter { filter == null || it.id in filter }
        check(samples.isNotEmpty() && (filter == null || samples.size == filter.size))
        var current by mutableStateOf<GallerySample?>(null)
        var look by mutableStateOf(ElementLook.PLAIN)
        var dark by mutableStateOf(false)
        val seen = mutableSetOf<String>()
        compose.setContent {
            AiElementsTheme(dynamicColor = false, darkTheme = dark) {
                ProvideAiElementStyle(look.style()) {
                    current?.let { sample ->
                        // Key the sample only. A style change must recompose the same controls.
                        key(sample.id) {
                            val token = "${sample.id}/${look.id}/$dark"
                            Box(Modifier.verticalScroll(rememberScrollState())) {
                                Box(Modifier.testTag(token)) {
                                    GallerySampleSection(sample.title, Modifier.width(360.dp)) { sample.content() }
                                }
                            }
                            SideEffect { seen += token }
                        }
                    }
                }
            }
        }
        compose.mainClock.autoAdvance = false
        for (sample in samples) {
            android.util.Log.i("GalleryStyles", sample.id)
            for (night in listOf(false, true)) for (preset in ElementLook.entries) {
                compose.runOnIdle { current = sample; dark = night; look = preset }
                compose.mainClock.advanceTimeBy(160)
                compose.waitForIdle()
                val token = "${sample.id}/${preset.id}/$night"
                val size = compose.onNodeWithTag(token, useUnmergedTree = true).fetchSemanticsNode().size
                check(size.width > 0 && size.height > 0) { "Empty render: $token" }
            }
        }
        compose.runOnIdle { assertEquals(samples.size * 2 * ElementLook.entries.size, seen.size) }
        android.util.Log.i("GalleryStyles", "Rendered ${seen.size} sample, style and theme combinations")
    }
}
