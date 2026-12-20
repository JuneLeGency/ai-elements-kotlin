package dev.ai.elements.ui

import dev.ai.elements.ui.voice.VoicePhase
import dev.ai.elements.ui.voice.commitVoiceUtterance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceModeTest {
    @Test fun commitsOnlyFinalNonBlankListeningUtterancesAndRespectsHostRejection() {
        val sent = mutableListOf<String>()

        // Interim drafts never trigger submission.
        assertFalse(commitVoiceUtterance(VoicePhase.LISTENING, "hello", final = false) { sent += it; true })
        assertTrue(sent.isEmpty())

        // Blank text or non-listening phases never trigger submission.
        assertFalse(commitVoiceUtterance(VoicePhase.LISTENING, "   ", final = true) { sent += it; true })
        assertFalse(commitVoiceUtterance(VoicePhase.THINKING, "hello", final = true) { sent += it; true })
        assertFalse(commitVoiceUtterance(VoicePhase.SPEAKING, "hello", final = true) { sent += it; true })
        assertFalse(commitVoiceUtterance(VoicePhase.MUTED, "hello", final = true) { sent += it; true })
        assertFalse(commitVoiceUtterance(VoicePhase.NEEDS_YOU, "hello", final = true) { sent += it; true })
        assertTrue(sent.isEmpty())

        // Host returning false (e.g., command or background handoff) keeps VoiceMode from hanging in THINKING.
        assertFalse(commitVoiceUtterance(VoicePhase.LISTENING, "/status report", final = true) { sent += it; false })
        assertEquals(listOf("/status report"), sent)

        // Accepted final utterance returns true to advance to THINKING.
        assertTrue(commitVoiceUtterance(VoicePhase.LISTENING, "What is 6 * 7?", final = true) { sent += it; true })
        assertEquals(listOf("/status report", "What is 6 * 7?"), sent)
    }
}
