package dev.ai.elements.harness

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.Capability
import kotlinx.serialization.json.JsonObject

/**
 * Opt in for capabilities whose final tool results are plain text. Bound the text before
 * the loop stores it or sends it back to the model. Preserve the beginning and end, including
 * a visible omission marker in [maxChars] (UTF-16 code units). No hidden storage or retries.
 *
 * Tool arguments, approvals, source links, progress and attachments pass through unchanged.
 * Do not apply to tools that require lossless structured output, e.g. a complete JSON document.
 * This is an output bound, not a token quota or a download limit.
 */
fun Capability.withTextOutputLimit(maxChars: Int): Capability {
    require(maxChars >= 64) { "Allow at least 64 characters for the excerpt and omission marker." }
    val origin = this
    return object : Capability by origin {
        override suspend fun tools(): List<AgentTool> = origin.tools().map { tool ->
            object : AgentTool by tool {
                override suspend fun execute(arguments: JsonObject): String {
                    val output = tool.execute(arguments)
                    if (output.length <= maxChars) return output
                    val marker = "\n[… tool output truncated …]\n"
                    val available = maxChars - marker.length
                    val tail = available / 4
                    val start = output.take(available - tail).dropLastWhile { it.isHighSurrogate() }
                    val end = output.takeLast(tail).dropWhile { it.isLowSurrogate() }
                    return start + marker + end
                }
            }
        }
    }
}
