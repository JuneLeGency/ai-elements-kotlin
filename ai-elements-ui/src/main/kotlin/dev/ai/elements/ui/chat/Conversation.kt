package dev.ai.elements.ui.chat

import dev.ai.elements.ui.theme.LocalAiElementStyle

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.ai.elements.core.chat.ChatState
import dev.ai.elements.core.chat.InputResponse
import dev.ai.elements.core.chat.ToolDecision
import dev.ai.elements.core.model.ChatStatus
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.ui.R
import dev.ai.elements.ui.icons.AiIcons
import dev.ai.elements.ui.theme.AiSpacing
import dev.ai.elements.ui.voice.LocalSpeechOutput
import dev.ai.elements.ui.voice.rememberSpeechOutputState
import kotlinx.coroutines.launch
import java.util.IdentityHashMap

/**
 * An app-owned timeline entry. Use the same [id] for redelivery of a result and epoch
 * milliseconds for [createdAt]. [content] is independent of the model's message history.
 */
class ConversationReport(val id: String, val createdAt: Long, val content: @Composable () -> Unit)

/**
 * Provide one instance per thread via [LocalConversationReportNavigator]. Call [reveal] from
 * a UI coroutine in response to an explicit user action. No report content is stored here.
 */
class ConversationReportNavigator {
    internal val viewers = mutableSetOf<suspend (String) -> Boolean>()

    /** False if the ID is absent or this navigator is detached or shared by multiple lists. */
    suspend fun reveal(reportId: String): Boolean = viewers.singleOrNull()?.invoke(reportId) ?: false
}

/** Optional navigation by [ConversationReport.id] in [Chat], [PersonalAgentChat] or [Conversation]. */
val LocalConversationReportNavigator = staticCompositionLocalOf<ConversationReportNavigator?> { null }

/** Supply reports belonging to this conversation only. Repeated IDs replace the earlier content. */
val LocalConversationReports = staticCompositionLocalOf<List<ConversationReport>> { emptyList() }

/**
 * Vertical alignment when messages and reports fit in the viewport. Defaults to [Alignment.Bottom].
 * Provide [Alignment.Top] around [Chat], [PersonalAgentChat] or [Conversation] for a top-aligned thread.
 * This does not change the initial scroll position of long threads or stream following.
 */
val LocalConversationAlignment = staticCompositionLocalOf<Alignment.Vertical> { Alignment.Bottom }

/** Insert reports after the preceding message, without giving them language-model actions. */
private fun LazyListScope.reports(rows: List<ConversationReport>?, width: androidx.compose.ui.unit.Dp) {
    rows?.forEach { report ->
        item(key = "report-${report.id}", contentType = "report") {
            Box(Modifier.padding(top = AiSpacing.m).widthIn(max = width).fillMaxWidth()) { report.content() }
        }
    }
}

/**
 * The scrolling message list (AI Elements `<Conversation>`).
 *
 * Scrolling is handled by [StickToBottomState]: the list follows the stream
 * while you are at the bottom, stops the instant you scroll up to read (the
 * content you are looking at never moves), and a jump-to-latest button
 * resumes following.
 *
 * @param maxContentWidth readable column width on large screens.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun Conversation(
    state: ChatState,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    maxContentWidth: androidx.compose.ui.unit.Dp = 840.dp,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    onRegenerate: () -> Unit = {},
    onRetry: () -> Unit = onRegenerate,
    onDismissError: () -> Unit = {},
    onToolApproval: ((toolCallId: String, approved: Boolean) -> Unit)? = null,
    onSelectVersion: ((messageId: String, index: Int) -> Unit)? = null,
    onRestoreCheckpoint: ((messageId: String) -> Unit)? = null,
    /** Richer answers to approvals — a reason, edited arguments; shown when set. */
    onToolDecision: ((toolCallId: String, decision: ToolDecision) -> Unit)? = null,
    /** Answers [ChatState.inputRequests], shown as [InputRequestCard]s after the last message. */
    onInputResponse: ((requestId: String, response: InputResponse) -> Unit)? = null,
) {
    // The agent's computer view: the enclosing Chat's, else our own (a bottom sheet or side pane).
    val outer = LocalAgentComputer.current
    val computer = outer ?: rememberAgentComputerState()
    CompositionLocalProvider(
        LocalToolDecision provides onToolDecision,
        // "Read aloud" works without setup; an app can provide its own engine to share it.
        LocalSpeechOutput provides (LocalSpeechOutput.current ?: rememberSpeechOutputState()),
    ) {
        val scope = rememberCoroutineScope()
        val stick = rememberStickToBottomState(listState)
        val turnSpacing = LocalAiElementStyle.current.turnSpacing
        val reports = LocalConversationReports.current
        val ordered = remember(reports) { reports.associateBy { it.id }.values.sortedBy { it.createdAt } }
        val afterMessage = remember(ordered, state.messages) {
            var index = -1
            ordered.groupBy { report ->
                while (index < state.messages.lastIndex && state.messages[index + 1].createdAt <= report.createdAt) index++
                index
            }
        }
        // The prompt each reply answers, for "Open in…".
        val prompts = remember(state.messages) {
            var lastPrompt: String? = null
            state.messages.associate { m ->
                if (m.role == Role.USER) lastPrompt = m.text
                m.id to lastPrompt
            }
        }
        val lastAssistantId = state.messages.lastOrNull()?.takeIf { it.role == Role.ASSISTANT }?.id

        // Rows per message *instance*: settled messages keep their instance, so only
        // the reply that is streaming is re-split on each update.
        val rowCache = remember { IdentityHashMap<Message, List<AssistantRow>>() }
        val rowsFor: (Message) -> List<AssistantRow> = { m -> rowCache.getOrPut(m) { assistantRows(m) } }
        SideEffect { rowCache.keys.retainAll(state.messages.toSet()) }

        fun checkpoint(index: Int, message: Message) = onRestoreCheckpoint != null &&
            index < state.messages.lastIndex && message.role == Role.ASSISTANT && !state.isBusy

        fun messageRows(endExclusive: Int): Int {
            var count = 0
            for (index in 0 until endExclusive) {
                val message = state.messages[index]
                count += if (message.role == Role.USER) 1 else rowsFor(message).size
                if (checkpoint(index, message)) count++
            }
            return count
        }

        val navigator = LocalConversationReportNavigator.current
        if (navigator != null) {
            // Resolve on demand using the same ordering, assistant slices and checkpoints as LazyColumn.
            val locate by rememberUpdatedState<(String) -> Int?> { id ->
                val rank = ordered.indexOfFirst { it.id == id }
                val group = afterMessage.entries.firstOrNull { (_, rows) -> rows.any { it.id == id } }
                group?.let { rank + messageRows(it.key + 1) }
            }
            DisposableEffect(navigator, listState) {
                val reveal: suspend (String) -> Boolean = show@{ id ->
                    val index = locate(id) ?: return@show false
                    val layout = listState.layoutInfo
                    val visible = layout.visibleItemsInfo.firstOrNull { it.key == "report-$id" }
                    if (visible == null || visible.offset < 0 ||
                        visible.offset + visible.size > layout.viewportEndOffset - layout.afterContentPadding) {
                        // Leave context above a short row, especially its original prompt.
                        listState.scrollToItem(index, -(layout.viewportSize.height / 4))
                    }
                    true
                }
                navigator.viewers.add(reveal)
                onDispose { navigator.viewers.remove(reveal) }
            }
        }

        // A conversation may be subcomposed while its parent is measuring. Opening a
        // thread and sending a message must request the next layout, never force one here.
        val conversationKey = state.messages.firstOrNull()?.id ?: ordered.firstOrNull()?.id
        val userCount = state.messages.count { it.role == Role.USER }
        val requested = remember(stick, conversationKey, userCount) { booleanArrayOf(false) }
        SideEffect {
            if (conversationKey != null && !requested[0]) {
                requested[0] = true
                val messages = messageRows(state.messages.size)
                val forms = if (onInputResponse == null) 0 else state.inputRequests.size
                val statusRow = if (state.status == ChatStatus.SUBMITTED ||
                    (state.status == ChatStatus.ERROR && state.error != null)) 1 else 0
                stick.startAtBottom(messages + ordered.size + forms + statusRow - 1)
            }
        }

        MaybeComputerScaffold(if (outer == null) computer else null, state.messages, modifier) {
            Box(Modifier.fillMaxSize().nestedScroll(stick.connection)) {
                LazyColumn(
                    state = listState,
                    contentPadding = contentPadding,
                    verticalArrangement = Arrangement.aligned(LocalConversationAlignment.current),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxSize().testTag("conversation"),
                ) {
                    reports(afterMessage[-1], maxContentWidth)
                    state.messages.forEachIndexed { index, message ->
                        // Space between turns; slices of one reply sit closer together.
                        val firstRow = index == 0 && afterMessage[-1].isNullOrEmpty()
                        val turnGap = Modifier.padding(top = if (firstRow) 0.dp else turnSpacing)
                        if (message.role == Role.USER) {
                            item(key = message.id, contentType = "user") {
                                MessageItem(message, turnGap.widthIn(max = maxContentWidth).fillMaxWidth())
                            }
                        } else {
                            rowsFor(message).forEach { row ->
                                item(key = row.key, contentType = row.contentType) {
                                    AssistantRowItem(
                                        row = row,
                                        prompt = prompts[message.id],
                                        onRegenerate = if (message.id == lastAssistantId && !state.isBusy) onRegenerate else null,
                                        onToolApproval = onToolApproval,
                                        onSelectVersion = onSelectVersion?.takeIf { !state.isBusy }?.let { cb -> { i -> cb(message.id, i) } },
                                        modifier = (if (row.first) turnGap else Modifier.padding(top = AiSpacing.s))
                                            .widthIn(max = maxContentWidth)
                                            .fillMaxWidth(),
                                    )
                                }
                            }
                        }
                        // A checkpoint after every finished turn that has later messages.
                        if (onRestoreCheckpoint != null && checkpoint(index, message)) {
                            item(key = "checkpoint-${message.id}", contentType = "checkpoint") {
                                Checkpoint(
                                    onRestore = { onRestoreCheckpoint(message.id) },
                                    modifier = Modifier.padding(top = AiSpacing.s).widthIn(max = maxContentWidth),
                                )
                            }
                        }
                        reports(afterMessage[index], maxContentWidth)
                    }
                    if (state.status == ChatStatus.SUBMITTED) {
                        item(key = "pending", contentType = "pending") {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.padding(top = turnSpacing).widthIn(max = maxContentWidth).fillMaxWidth().testTag("pending"),
                            ) {
                                AssistantAvatar(active = true)
                                LoadingIndicator(Modifier.size(36.dp))
                            }
                        }
                    }
                    if (onInputResponse != null) {
                        state.inputRequests.forEach { request ->
                            item(key = "input-${request.id}", contentType = "input-request") {
                                InputRequestCard(
                                    request,
                                    onRespond = { onInputResponse(request.id, it) },
                                    modifier = Modifier.padding(top = AiSpacing.l).widthIn(max = minOf(maxContentWidth, 600.dp)),
                                )
                            }
                        }
                    }
                    if (state.status == ChatStatus.ERROR && state.error != null) {
                        item(key = "error", contentType = "error") {
                            ErrorCard(state.error!!, onRetry, onDismissError, Modifier.padding(top = AiSpacing.l).widthIn(max = maxContentWidth))
                        }
                    }
                }

                // A short scroll after expanding the final report must not put a floating
                // button over the last tool action. Keep follow/scroll state independent.
                val clearance = with(LocalDensity.current) { 64.dp.roundToPx() }
                val nearEnd by remember(listState, clearance) {
                    derivedStateOf {
                        val layout = listState.layoutInfo
                        val last = layout.visibleItemsInfo.lastOrNull()
                        last != null && last.index == layout.totalItemsCount - 1 &&
                            last.offset + last.size - layout.viewportEndOffset <= clearance
                    }
                }
                if (!nearEnd) AnimatedVisibility(
                    visible = stick.showJumpToLatest,
                    enter = scaleIn(MaterialTheme.motionScheme.fastSpatialSpec()),
                    exit = scaleOut(MaterialTheme.motionScheme.fastSpatialSpec()),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp),
                ) {
                    SmallFloatingActionButton(onClick = { scope.launch { stick.jumpToLatest(animated = true) } }) {
                        Icon(AiIcons.KeyboardArrowDown, stringResource(R.string.ai_scroll_to_latest))
                    }
                }
            }
        }
    }
}

/** [content] in an [AgentComputerScaffold] of [state], or as is when the caller already has one. */
@Composable
private fun MaybeComputerScaffold(state: AgentComputerState?, messages: List<Message>, modifier: Modifier, content: @Composable () -> Unit) {
    if (state == null) Box(modifier) { content() } else AgentComputerScaffold(state, messages, modifier, content = content)
}

@Composable
private fun ErrorCard(error: String, onRetry: () -> Unit, onDismiss: () -> Unit, modifier: Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = MaterialTheme.shapes.large,
        modifier = modifier.fillMaxWidth().testTag("chat-error"),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = AiSpacing.l, bottom = 4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(AiSpacing.s)) {
                Icon(AiIcons.ErrorOutline, null, Modifier.size(20.dp))
                Text(error, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            }
            Row(Modifier.align(Alignment.End)) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.ai_dismiss)) }
                TextButton(onClick = onRetry) { Text(stringResource(R.string.ai_retry)) }
            }
        }
    }
}
