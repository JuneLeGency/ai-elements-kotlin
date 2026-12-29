package dev.ai.elements.demo.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role as MessageRole
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.demo.R
import dev.ai.elements.demo.data.ElementLook
import dev.ai.elements.ui.chat.UserMessage
import dev.ai.elements.ui.icons.AiIcons
import dev.ai.elements.ui.theme.AiElementSlot
import dev.ai.elements.ui.theme.AiElementStyle
import dev.ai.elements.ui.theme.AiElementStyles
import dev.ai.elements.ui.theme.AiSpacing
import dev.ai.elements.ui.theme.LocalAiElementStyle

/** Resolve inside AiElementsTheme so every choice follows the active palette and light mode. */
@Composable
internal fun ElementLook.style(): AiElementStyle = when (this) {
    ElementLook.PLAIN -> AiElementStyles.Plain
    ElementLook.BLOOM -> {
        val base = AiElementStyles.bloom()
        val colors = MaterialTheme.colorScheme
        val paper = requireNotNull(base[AiElementSlot.Form]).copy(
            shape = RoundedCornerShape(22.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant.copy(alpha = .65f)),
        )
        base.withConversation(turnSpacing = 22.dp, body = base.body.copy(lineHeight = 26.sp, letterSpacing = 0.sp))
            .withSurface(AiElementSlot.UserBubble, paper.copy(
                containerColor = colors.primary.copy(alpha = .095f), contentColor = colors.onSurface,
                border = null, shape = RoundedCornerShape(23.dp, 23.dp, 9.dp, 23.dp)))
            .withSurface(AiElementSlot.Hero, paper.copy(
                containerColor = colors.primary, contentColor = colors.onPrimary,
                border = null, shape = CircleShape, decorated = true, accentColor = colors.tertiaryContainer))
            .withSurface(AiElementSlot.Suggestion, paper.copy(
                containerColor = colors.surfaceContainerLowest, border = null,
                shape = RoundedCornerShape(20.dp), shadowElevation = 1.dp))
            .withSurface(AiElementSlot.Form, paper)
            .withSurface(AiElementSlot.Approval, paper)
            .withSurface(AiElementSlot.Composer, paper.copy(shape = RoundedCornerShape(26.dp), shadowElevation = 1.dp))
            .withSurface(AiElementSlot.Tool, paper.copy(shape = RoundedCornerShape(16.dp)))
            .withSurface(AiElementSlot.Timeline, requireNotNull(base[AiElementSlot.Timeline]).copy(
                shape = RoundedCornerShape(18.dp), containerColor = colors.primary.copy(alpha = .055f)))
    }
    ElementLook.INK -> AiElementStyles.ink()
    ElementLook.MIST -> AiElementStyles.mist()
}

internal val ElementLook.label: Int get() = when (this) {
    ElementLook.PLAIN -> R.string.look_plain
    ElementLook.BLOOM -> R.string.look_bloom
    ElementLook.INK -> R.string.look_ink
    ElementLook.MIST -> R.string.look_mist
}

internal val ElementLook.description: Int get() = when (this) {
    ElementLook.PLAIN -> R.string.look_plain_summary
    ElementLook.BLOOM -> R.string.look_bloom_summary
    ElementLook.INK -> R.string.look_ink_summary
    ElementLook.MIST -> R.string.look_mist_summary
}

/** Only the host activity supplies the action. Standalone gallery previews need no settings. */
internal val LocalGalleryLookMenu = compositionLocalOf<@Composable () -> Unit> { {} }

@Composable
internal fun GalleryLookMenu(current: ElementLook, onSelect: (ElementLook) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.padding(end = AiSpacing.s)) {
        FilledTonalIconButton(
            onClick = { open = true },
            modifier = Modifier.testTag("gallery-element-look"),
        ) {
            Icon(DemoIcons.Palette, stringResource(R.string.element_look) + " · " + stringResource(current.label))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.selectableGroup()) {
            ElementLook.entries.forEach { look ->
                val chosen = current == look
                DropdownMenuItem(
                    text = { Text(stringResource(look.label)) },
                    leadingIcon = { RadioButton(selected = chosen, onClick = null) },
                    modifier = Modifier.testTag("gallery-look-${look.id}").semantics {
                        selected = chosen
                        role = Role.RadioButton
                    },
                    onClick = {
                        open = false
                        onSelect(look)
                    },
                )
            }
        }
    }
}

@Composable
internal fun ElementLookPicker(selected: ElementLook, onSelect: (ElementLook) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = AiSpacing.l)) {
        val tile = 112.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val columns = when {
            maxWidth >= tile * 4 + AiSpacing.m * 3 -> 4
            maxWidth >= tile * 2 + AiSpacing.m -> 2
            else -> 1
        }
        Column(
            Modifier.fillMaxWidth().selectableGroup().testTag("element-looks"),
            verticalArrangement = Arrangement.spacedBy(AiSpacing.m),
        ) {
            ElementLook.entries.chunked(columns).forEach { choices ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(AiSpacing.m)) {
                    choices.forEach { look ->
                        LookChoice(look, look == selected, Modifier.weight(1f)) { onSelect(look) }
                    }
                }
            }
        }
    }
}

@Composable
private fun LookChoice(look: ElementLook, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val name = stringResource(look.label)
    val description = stringResource(look.description)
    val outline by animateColorAsState(if (selected) colors.primary else colors.outlineVariant, label = "look outline")
    val foot by animateColorAsState(if (selected) colors.primaryContainer else colors.surfaceContainer, label = "look label")
    val shape = MaterialTheme.shapes.medium
    Column(
        modifier.clip(shape).border(if (selected) 2.dp else 1.dp, outline, shape)
            .background(colors.surfaceContainerLowest)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = "$name · $description" }
            .testTag("element-look-${look.id}"),
    ) {
        PreviewConversation(look.style())
        Row(
            Modifier.fillMaxWidth().clearAndSetSemantics {}.background(foot).heightIn(min = 42.dp).padding(horizontal = AiSpacing.s),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val foreground = if (selected) colors.onPrimaryContainer else colors.onSurface
            if (selected) Icon(DemoIcons.CheckCircle, null, Modifier.size(16.dp), tint = foreground)
            Text(name, style = MaterialTheme.typography.labelLarge, color = foreground)
        }
    }
}

/** The real user bubble and two inert miniature surfaces. The whole tile is one radio target. */
@Composable
private fun PreviewConversation(style: AiElementStyle) {
    val density = LocalDensity.current
    val previewDensity = remember(density) { Density(density.density * 0.68f, density.fontScale) }
    val colors = MaterialTheme.colorScheme
    val question = stringResource(R.string.look_question)
    val message = remember(question) { Message("preview", MessageRole.USER, listOf(TextPart("question", question))) }
    CompositionLocalProvider(LocalDensity provides previewDensity, LocalAiElementStyle provides style) {
        Column(
            Modifier.fillMaxWidth().clearAndSetSemantics {}.padding(AiSpacing.m),
            verticalArrangement = Arrangement.spacedBy(AiSpacing.s),
        ) {
            Box(Modifier.fillMaxWidth().heightIn(min = 50.dp), contentAlignment = Alignment.CenterEnd) {
                UserMessage(message)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(DemoIcons.AutoAwesome, null, Modifier.size(18.dp), tint = colors.primary)
                Text(stringResource(R.string.look_reply), style = MaterialTheme.typography.bodyMedium)
            }
            val card = style[AiElementSlot.Task]
            Surface(
                color = card?.containerColor ?: colors.surfaceContainerLow,
                shape = card?.shape ?: MaterialTheme.shapes.medium,
                border = card?.border,
                shadowElevation = card?.shadowElevation ?: 0.dp,
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(AiSpacing.s),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(DemoIcons.Schedule, null, Modifier.size(18.dp), tint = card?.accentColor ?: colors.onSurfaceVariant)
                    Text(stringResource(R.string.look_time), color = card?.contentColor ?: colors.onSurface, style = MaterialTheme.typography.labelLarge)
                }
            }
            val composer = style[AiElementSlot.Composer]
            Surface(
                color = composer?.containerColor ?: colors.surfaceContainerHigh,
                shape = composer?.shape ?: RoundedCornerShape(28.dp),
                border = composer?.border,
                shadowElevation = composer?.shadowElevation ?: 0.dp,
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 12.dp, end = 5.dp, top = 5.dp, bottom = 5.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.look_input), color = composer?.supportingColor ?: colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    Icon(
                        AiIcons.ArrowUpward, null,
                        Modifier.size(26.dp).background(colors.primary, CircleShape).padding(4.dp),
                        tint = colors.onPrimary,
                    )
                }
            }
        }
    }
}
