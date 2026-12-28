package com.lyrenne.desktop.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

/** What is drawn under the menus, recorded only while one is open ([users]). */
@Stable
class MenuBackdrop(internal val layer: GraphicsLayer) {
    internal var users by mutableIntStateOf(0)
}

/** The app's [MenuBackdrop]; null in windows without one, where a menu is simply opaque. */
val LocalMenuBackdrop = staticCompositionLocalOf<MenuBackdrop?> { null }

@Composable
fun rememberMenuBackdrop(): MenuBackdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer) { MenuBackdrop(layer) }
}

/** Marks what menus blur. With no menu open this draws its content and nothing else. */
fun Modifier.menuBackdropSource(backdrop: MenuBackdrop): Modifier = drawWithContent {
    if (backdrop.users == 0) drawContent()
    else {
        backdrop.layer.record { this@drawWithContent.drawContent() }
        drawLayer(backdrop.layer)
    }
}

private val MENU_SHAPE = RoundedCornerShape(12.dp)

/** How much of the menu's own colour covers the blurred page. `GlowContrastTest` checks text on it over any page. */
internal fun menuTint(color: Color) = color.copy(alpha = 0.78f)

/**
 * Every dropdown and context menu: frosted glass over the page. The blur is real, because covers
 * and text sit behind a menu, and it only exists while the menu is open.
 */
@Composable
fun LyMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset.Zero,
    content: @Composable ColumnScope.() -> Unit,
) {
    val backdrop = LocalMenuBackdrop.current
    val colors = MaterialTheme.colorScheme
    val blurred = rememberGraphicsLayer()
    var at by remember { mutableStateOf(Offset.Zero) }
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        offset = offset,
        shape = MENU_SHAPE,
        containerColor = if (backdrop == null) colors.surfaceContainer else Color.Transparent,
        tonalElevation = 0.dp,
        shadowElevation = 10.dp,
        border = BorderStroke(0.5.dp, colors.onSurface.copy(alpha = 0.16f)),
        modifier = if (backdrop == null) modifier else Modifier
            .onGloballyPositioned { at = it.positionInWindow() }
            .drawBehind {
                val radius = 22.dp.toPx()
                blurred.renderEffect = BlurEffect(radius, radius, TileMode.Clamp)
                // Blurred with a margin around the menu: a blur fades out at its own edges, and the
                // menu's shadow would show through there
                val margin = radius * 2
                blurred.record(size = IntSize((size.width + margin * 2).toInt(), (size.height + margin * 2).toInt())) {
                    translate(margin - at.x, margin - at.y) { drawLayer(backdrop.layer) }
                }
                drawRect(colors.background)
                translate(-margin, -margin) { drawLayer(blurred) }
                drawRect(menuTint(colors.surfaceContainer))
            }
            .then(modifier),
    ) {
        if (backdrop != null) DisposableEffect(backdrop) {
            backdrop.users++
            onDispose { backdrop.users-- }
        }
        content()
    }
}
