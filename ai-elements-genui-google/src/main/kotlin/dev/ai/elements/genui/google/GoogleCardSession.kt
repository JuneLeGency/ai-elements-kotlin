package dev.ai.elements.genui.google

import androidx.a2ui.compose.runtime.A2uiMessageParser
import androidx.a2ui.compose.runtime.A2uiMessageProcessor
import androidx.a2ui.compose.ui.A2uiCatalog
import androidx.a2ui.model.processor.processInput
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.a2ui.A2uiSurface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier

/** Own one session per conversation negotiated for Google's v0.9 / v0.9.1 catalog. */
class GoogleCardSession(catalog: A2uiCatalog) {
    private val parser = A2uiMessageParser()
    private val processor = A2uiMessageProcessor(listOf(catalog))

    val surfaces get() = processor.activeSurfaces
    val actions get() = processor.outboundEvents

    /** Run in the conversation owner's coroutine scope, independently of list item composition. */
    suspend fun collectMessages() = processor.collectMessages()

    fun receive(message: String) = processor.processInput(parser, message)
}

@Composable
fun GoogleCardSurfaces(session: GoogleCardSession, modifier: Modifier = Modifier) {
    val surfaces by session.surfaces.collectAsState()
    Column(modifier) {
        surfaces.forEach { surface -> key(surface.id) { A2uiSurface(surface) } }
    }
}
