package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.SourcePart
import java.net.URI

/**
 * Up to six distinct web references for this completed [AgentTask.runId]. An inline receipt
 * and a delivered report can use the same projection. Never borrow the latest response
 * for a different run. Legacy records without attempts may use their final assistant message.
 */
fun AgentTask.reportSources(): List<SourcePart> {
    if (status != AgentTaskStatus.COMPLETED) return emptyList()
    val reply = if (attempts.isEmpty()) messages.lastOrNull() else {
        val attempt = attempts.singleOrNull { it.runId == runId && it.status == AgentTaskStatus.COMPLETED }
        val id = attempt?.reportMessageId ?: return emptyList()
        messages.singleOrNull { it.id == id }
    }
    if (reply == null || reply.role != Role.ASSISTANT) return emptyList()
    return reply.parts.asSequence().filterIsInstance<SourcePart>().filter { source ->
        source.url.length <= 2048 && runCatching {
            val uri = URI(source.url)
            uri.scheme?.lowercase() in setOf("http", "https") && uri.host != null && uri.userInfo == null
        }.getOrDefault(false)
    }.distinctBy { it.url }.take(6).mapIndexed { i, source ->
        SourcePart("$runId-source-$i", source.url, source.title.take(200).dropLastWhile { it.isHighSurrogate() })
    }.toList()
}
