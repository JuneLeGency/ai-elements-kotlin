package dev.ai.elements.samples.inspection

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.skills.SkillLibrary
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class InspectionFlowTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as InspectionApp
    private val session get() = requireNotNull(app.session.value)
    private fun tap(tag: String) {
        compose.waitUntilAtLeastOneExists(hasTestTag(tag), 15_000)
        compose.onNodeWithTag(tag).performScrollTo().performClick()
    }

    @Test fun packagedSkillRebindPartialConfirmationAndSeparateApproval() {
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            compose.waitUntil(15_000) { app.session.value != null && !app.busy.value }
            if (session.inspection.value.requests != 0 || session.tasks.value.singleOrNull()?.status == AgentTaskStatus.CANCELLED) {
                tap("new-batch")
            }
            tap("review")
            compose.waitUntilAtLeastOneExists(hasTestTag("answer"), 15_000)
            val original = session.tasks.value.single().input!!.id
            val skill = runBlocking { SkillLibrary.assets(app.assets, "skills").load().skills.single() }
            assertEquals(SKILL, skill.name)
            assertEquals(digest("# Skill: $SKILL\n\n${skill.instructions}"), session.inspection.value.skillDigest)
            activity.recreate()
            compose.waitUntilAtLeastOneExists(hasTestTag("answer"), 15_000)
            assertEquals(original, session.tasks.value.single().input!!.id)
            compose.onNodeWithTag("answer").assertIsNotEnabled()
            tap("choice-/device-same")
            tap("choice-/date-unsure")
            tap("answer")
            tap("ask-again")
            compose.waitUntilAtLeastOneExists(hasTestTag("answer"), 15_000)
            assertNotEquals(original, session.tasks.value.single().input!!.id)
            compose.onNodeWithTag("choice-/device-same").assertDoesNotExist()
            tap("choice-/date-second")
            tap("answer")
            tap("request-save")
            compose.waitUntilAtLeastOneExists(hasTestTag("approve"), 15_000)
            assertEquals(Submission.NONE, session.inspection.value.submission)
            tap("approve")
            compose.waitUntilAtLeastOneExists(hasTestTag("committed"), 15_000)
            // The submission receipt precedes the final task snapshot. Wait for the runtime
            // to finish its atomic rename before enumerating every file in the batch.
            compose.waitUntil(15_000) {
                !app.busy.value && session.tasks.value.singleOrNull()?.status == AgentTaskStatus.COMPLETED
            }
            assertNull(session.storageError.value)
            val batch = session.inspection.value
            assertEquals(1, batch.requests)
            assertEquals("8.1000", batch.row(batch.evidence(Photo.B)).reading)
            assertEquals("2026-03-09", batch.row(batch.evidence(Photo.C)).date)
            val persisted = File(app.filesDir, batch.conversation).listFiles()!!
            assertTrue(persisted.map { it.name }.containsAll(listOf("review.json", "tasks.json")))
            persisted.forEach {
                assertFalse(it.readText().contains("base64,"))
            }
            tap("new-batch")
            tap("review")
            compose.waitUntilAtLeastOneExists(hasTestTag("answer"), 15_000)
            tap("stop")
            compose.waitUntilAtLeastOneExists(hasTestTag("cancelled"), 15_000)
        }
    }
}
