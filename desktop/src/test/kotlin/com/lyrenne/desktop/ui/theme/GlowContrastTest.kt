package com.lyrenne.desktop.ui.theme

import androidx.compose.ui.graphics.Color
import com.lyrenne.desktop.ui.components.menuTint
import com.lyrenne.desktop.ui.stage.StageColors
import com.lyrenne.desktop.ui.stage.StageColors.Companion.contrast
import com.lyrenne.desktop.ui.stage.StageColors.Companion.over
import org.junit.Assert.assertTrue
import org.junit.Test

/** Text stays at 4.5:1 or better over the glow, the glass and the menus, whatever the cover. */
class GlowContrastTest {
    private val hues = (0 until 360 step 10).map { Color.hsv(it.toFloat(), 1f, 1f) }

    private fun check(what: String, text: Color, page: Color) {
        val c = contrast(over(text, page), page)
        assertTrue("$what on $page: %.2f".format(c), c >= 4.5)
    }

    @Test
    fun `text on the page and on glass, over any cover`() {
        for (dark in listOf(true, false)) {
            val scheme = if (dark) DarkColorScheme else LightColorScheme
            val rail = if (dark) scheme.surfaceContainerLowest else scheme.surfaceContainerHigh
            val strength = if (dark) PAGE_GLOW_DARK else PAGE_GLOW_LIGHT
            for (h in hues) for (blob in StageColors.from(listOf(h), dark).blobs) {
                // The loudest moment, at a light's centre with a second one half over it
                val lit = over(blob.copy(alpha = strength * 0.45f), over(blob.copy(alpha = strength), scheme.background))
                for ((name, pane) in listOf(
                    "page" to lit,
                    "panel" to over(glassTint(scheme.surface), lit),
                    "rail" to over(glassTint(rail), lit),
                    "dock" to over(scheme.onSurface.copy(alpha = 0.07f), over(glassTint(scheme.surfaceContainer), lit)),
                    "card" to over(glassTint(scheme.surfaceVariant), lit),
                )) {
                    check("$name text (dark=$dark)", scheme.onSurface, pane)
                    check("$name second line (dark=$dark)", scheme.onSurfaceVariant, pane)
                    check("$name accent (dark=$dark)", scheme.primary, pane)
                }
                // Lines already sung, LyricsPanel's dimmest
                check("sung line (dark=$dark)", scheme.onSurface.copy(alpha = 0.65f), over(glassTint(scheme.surface), lit))
            }
        }
    }

    @Test
    fun `menu text, over the brightest and darkest a page can be`() {
        for (scheme in listOf(DarkColorScheme, LightColorScheme)) for (behind in listOf(Color.White, Color.Black)) {
            val menu = over(menuTint(scheme.surfaceContainer), behind)
            check("menu text", scheme.onSurface, menu)
            check("menu icons", scheme.onSurfaceVariant, menu)
        }
    }
}
