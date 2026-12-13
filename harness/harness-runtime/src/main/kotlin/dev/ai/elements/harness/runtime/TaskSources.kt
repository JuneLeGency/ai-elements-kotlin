package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.SourceDetails
import dev.ai.elements.core.model.SourcePart
import dev.ai.elements.core.model.sourceDetails
import java.net.URI

/**
 * Up to six distinct web references for this completed [AgentTask.runId]. An inline receipt
 * and a delivered report can use the same projection. Never borrow the latest response
 * for a different run. Legacy records without attempts may use their final assistant message.
 */
fun AgentTask.reportSources(): List<SourcePart> {
    val reply = reportReply() ?: return emptyList()
    return reply.reportLinks(runId)
}

/** Provenance and explicit citation evidence for [reportSources], in the same order. */
fun AgentTask.reportSourceDetails(): List<SourceDetails> {
    val reply = reportReply() ?: return emptyList()
    val details = reply.sourceDetails.associateBy { it.url }
    return reply.reportLinks(runId).map { details.getValue(it.url) }
}

private fun AgentTask.reportReply(): Message? {
    if (status != AgentTaskStatus.COMPLETED) return null
    val reply = if (attempts.isEmpty()) messages.lastOrNull() else {
        val attempt = attempts.singleOrNull { it.runId == runId && it.status == AgentTaskStatus.COMPLETED }
        val id = attempt?.reportMessageId ?: return null
        messages.singleOrNull { it.id == id }
    }
    return reply?.takeIf { it.role == Role.ASSISTANT }
}

private fun Message.reportLinks(runId: String): List<SourcePart> {
    return parts.asSequence().filterIsInstance<SourcePart>().filter { source ->
        source.url.length <= 2048 && runCatching {
            val uri = URI(source.url)
            uri.scheme?.lowercase() in setOf("http", "https") && uri.host != null && uri.userInfo == null
        }.getOrDefault(false)
    }.distinctBy { it.url }.take(6).mapIndexed { i, source ->
        SourcePart("$runId-source-$i", source.url, source.title.take(200).dropLastWhile { it.isHighSurrogate() })
    }.toList()
}
