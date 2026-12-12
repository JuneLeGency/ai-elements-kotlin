package dev.ai.elements.demo

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.AgentTaskView
import dev.ai.elements.core.chat.InputRequest
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.ui.chat.AgentTaskList
import dev.ai.elements.ui.icons.AiIcons
import dev.ai.elements.ui.theme.AiElementsTheme
import java.util.Locale
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in homepage images from the public task center. No backend or device locale changes. */
@RunWith(AndroidJUnit4::class)
class PersonalAgentScreenshotsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun taskCenter() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("personalScreenshots") == "true")
        val out = InstrumentationRegistry.getInstrumentation().targetContext.filesDir.resolve("task-screens")
        check(out.isDirectory || out.mkdirs())
        var language by mutableStateOf("en")
        var dark by mutableStateOf(false)
        lateinit var layer: GraphicsLayer
        compose.setContent {
            val base = LocalContext.current
            val device = LocalConfiguration.current
            val config = remember(device, language) {
                Configuration(device).apply { setLocale(Locale.forLanguageTag(language)) }
            }
            val context = remember(base, config) { base.createConfigurationContext(config) }
            CompositionLocalProvider(LocalContext provides context, LocalConfiguration provides config, LocalResources provides context.resources) {
                AiElementsTheme(dynamicColor = false, darkTheme = dark) {
                    val tasks = remember(language) { examples(language) }
                    val capture = rememberGraphicsLayer()
                    layer = capture
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Box(Modifier.recordDocumentationLayer(capture).padding(18.dp)) {
                            Surface(
                                shape = RoundedCornerShape(28.dp),
                                color = MaterialTheme.colorScheme.surface,
                                shadowElevation = 4.dp,
                            ) {
                                Column(Modifier.size(356.dp, 420.dp)) {
                                    Row(
                                        modifier = Modifier.padding(start = 20.dp, top = 20.dp, bottom = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Icon(AiIcons.Checklist, null, tint = MaterialTheme.colorScheme.primary)
                                        Text(stringResource(R.string.personal_center), style = MaterialTheme.typography.titleLarge)
                                    }
                                    AgentTaskList(tasks, onOpen = {}, modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }
        compose.mainClock.autoAdvance = false
        for (lang in listOf("en", "zh-CN")) for (night in listOf(false, true)) {
            compose.runOnIdle {
                language = lang
                dark = night
            }
            compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
            for (task in examples(lang)) {
                compose.onNodeWithTag("agent-task-${task.id}").assertIsDisplayed().assertTextContains(task.goal)
            }
            val bitmap = documentationBitmap(layer)
            val name = "tasks-${if (night) "dark" else "light"}-$lang.png"
            out.resolve(name).outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
    }

    private fun examples(language: String): List<AgentTaskView> {
        fun text(english: String, chinese: String) = if (language == "zh-CN") chinese else english
        return listOf(
            AgentTaskView(
                "trip", "travel", "trip-1", text("Plan my trip to Kyoto", "帮我安排京都之旅"), 1L,
                status = AgentTaskStatus.WAITING_INPUT,
                input = InputRequest("dates", text("When would you like to leave?", "你想哪天出发？")),
            ),
            AgentTaskView(
                "cafes", "travel", "cafes-1", text("Find cafés near Kyoto Station", "找几家京都站附近的咖啡馆"), 2L,
                status = AgentTaskStatus.RUNNING,
            ),
            AgentTaskView(
                "map", "travel", "map-1", text("Save my favorite places", "保存我收藏的地点"), 3L,
                status = AgentTaskStatus.COMPLETED,
                messages = listOf(Message("result", Role.ASSISTANT, listOf(
                    TextPart("summary", text("Added 12 places to your map.", "已把 12 个地点添加到地图。")),
                ))),
                unread = true, finishedAt = 4L,
            ),
        )
    }
}
