package dev.ai.elements.demo

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.demo.ui.SettingsPage
import dev.ai.elements.scheduler.WorkScheduler
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class BackgroundGuideTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun openGuide(): ActivityScenario<MainActivity> {
        resetDemoApp(ProviderProfile.Presets.first { it.kind == ProviderKind.MOCK })
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.onNodeWithTag("capabilities-button").performClick()
        compose.onNodeWithTag("capabilities-manage").performClick()
        val tag = "settings-${SettingsPage.BACKGROUND}"
        compose.onNodeWithTag("settings-list").performScrollToNode(hasTestTag(tag))
        compose.onNodeWithTag(tag).performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("probe-toggle"), 10_000)
        return scenario
    }

    @Test
    fun probeCanBeScheduledAndCancelledFromSettings() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val scheduler = WorkScheduler(context)
        scheduler.cancel(BackgroundProbe.NAME, false).result.get()
        openGuide().use {
            try {
                compose.onNodeWithTag("probe-toggle").performClick()
                compose.waitUntilAtLeastOneExists(hasText(context.getString(R.string.scheduler_cancel_probe)), 10_000)
                compose.onNodeWithTag("probe-toggle").performClick()
                compose.waitUntilAtLeastOneExists(hasText(context.getString(R.string.scheduler_start_probe)), 10_000)
                for (item in listOf("notifications", "app-power", "startup", "battery", "saver", "details")) {
                    compose.onNodeWithTag("settings-page").performScrollToNode(hasTestTag("guide-$item"))
                    compose.onNodeWithTag("guide-$item").assertIsDisplayed()
                }
            } finally {
                scheduler.cancel(BackgroundProbe.NAME, false).result.get()
            }
        }
    }

    /** Run on a dedicated emulator with -e settingsRoundTrip true. Never changes a switch. */
    @Test
    fun settingsRoundTrip() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("settingsRoundTrip") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val app = instrumentation.targetContext.packageName
        openGuide().use {
            for (item in listOf("app-power", "startup", "battery", "saver", "details", "notifications")) {
                compose.onNodeWithTag("settings-page").performScrollToNode(hasTestTag("guide-$item"))
                compose.onNodeWithTag("guide-$item").performClick()
                compose.waitUntil(10_000) { device.currentPackageName == "com.android.settings" }
                device.pressBack()
                compose.waitUntil(10_000) { device.currentPackageName == app }
                compose.onNodeWithTag("guide-refresh").performClick()
            }
        }
    }
}
