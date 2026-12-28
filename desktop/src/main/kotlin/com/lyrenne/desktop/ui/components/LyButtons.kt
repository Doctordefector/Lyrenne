package com.lyrenne.desktop.ui.components

import com.lyrenne.desktop.ui.theme.glassTint
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

// Lyrenne's buttons, the same on desktop, Android and iPad: capsules, flat, the brand doing the
// work instead of Material's stock fills. They take Material's Button parameters, so a call site
// swaps `Button(` for `LyButton(` and nothing else; `shape` and `contentPadding` are honoured,
// `colors` keeps a destructive (error) fill where a screen asks for one.

/**
 * The main action (Play, Sign in, Join): the primary colour with a soft wash a shade deeper at the
 * bottom, dark text. Lifts a little under the pointer, shrinks a touch while pressed.
 */
@Composable
fun LyButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = CircleShape,
    colors: ButtonColors? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val top = colors?.containerColor ?: scheme.primary
    val fg = colors?.contentColor ?: scheme.onPrimary
    LyButtonFrame(onClick, modifier, enabled, shape, contentPadding, fg,
        fill = { hovered -> Brush.verticalGradient(listOf(if (hovered) lerp(top, Color.White, 0.08f) else top, lerp(top, Color.Black, 0.12f))) },
        border = null, content = content)
}

/**
 * A secondary action beside [LyButton] (Shuffle, Retry, Cancel a pairing): a dark capsule with a
 * thin primary-coloured hairline, light text; icons inside take the primary colour.
 */
@Composable
fun LyOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = CircleShape,
    colors: ButtonColors? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val fg = colors?.contentColor ?: scheme.onSurface
    LyButtonFrame(onClick, modifier, enabled, shape, contentPadding, fg,
        fill = { hovered -> SolidColor(if (hovered) scheme.surfaceContainerHighest else glassTint(scheme.surfaceContainerHigh)) },
        border = scheme.primary.copy(alpha = 0.35f), iconTint = scheme.primary, content = content)
}

@Composable
private fun LyButtonFrame(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    shape: Shape,
    contentPadding: PaddingValues,
    contentColor: Color,
    fill: (hovered: Boolean) -> Brush,
    border: Color?,
    iconTint: Color? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val scale by animateFloatAsState(if (pressed) 0.96f else 1f, spring(stiffness = 900f), label = "press")
    Row(
        modifier
            .defaultMinSize(minWidth = 64.dp, minHeight = 40.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (enabled) 1f else 0.45f }
            .clip(shape)
            .background(fill(hovered && enabled))
            .then(if (border != null) Modifier.border(1.dp, border, shape) else Modifier)
            .hoverable(interaction, enabled)
            .clickable(interactionSource = interaction, indication = androidx.compose.material3.ripple(), enabled = enabled, role = Role.Button, onClick = onClick)
            .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .padding(contentPadding),
        // Call sites put their own Spacer between icon and label, as with Material's Button
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Icons read LocalContentColor; on the secondary button they take the accent, text does not
        CompositionLocalProvider(LocalContentColor provides (iconTint ?: contentColor)) {
            ProvideTextStyle(MaterialTheme.typography.labelLarge.copy(color = contentColor)) { content() }
        }
    }
}

/**
 * Two to four choices side by side: an outlined capsule track, the picked one a filled capsule in
 * the primary colour. Replaces Material's SegmentedButton row, whose stock look sat oddly beside
 * everything else.
 */
@Composable
fun <T> LySegmented(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier.height(40.dp).clip(CircleShape).background(glassTint(scheme.surfaceContainer))
            .border(1.dp, scheme.outlineVariant, CircleShape).padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEach { option ->
            val on = option == selected
            val bg by animateColorAsState(if (on) scheme.primary else Color.Transparent, label = "seg")
            Box(
                Modifier.fillMaxHeight().defaultMinSize(minWidth = 64.dp).clip(CircleShape).background(bg)
                    .semantics { this.selected = on; role = Role.Tab }
                    .clickable { onSelect(option) }
                    .pointerHoverIcon(PointerIcon.Hand)
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label(option), style = MaterialTheme.typography.labelLarge, maxLines = 1,
                    color = if (on) scheme.onPrimary else scheme.onSurfaceVariant)
            }
        }
    }
}
