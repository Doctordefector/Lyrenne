package com.lyrenne.android.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.lyrenne.android.ui.components.PAGE_GLOW
import com.lyrenne.android.ui.components.SHEEN
import com.lyrenne.android.ui.components.glass
import com.lyrenne.android.ui.theme.LyrenneDark
import com.lyrenne.android.ui.theme.TintSurface
import org.junit.Assert.assertTrue
import org.junit.Test

/** Text stays at 4.5:1 or better over the glow and every pane of glass, whatever the cover. */
class GlowContrastTest {
    private fun contrast(a: Color, b: Color): Float {
        val (hi, lo) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (hi + 0.05f) / (lo + 0.05f)
    }

    private fun check(what: String, text: Color, page: Color) {
        val c = contrast(text.compositeOver(page), page)
        assertTrue("$what on $page: %.2f".format(c), c >= 4.5f)
    }

    private fun TintSurface.of(hue: Float) = Color.hsv(hue, saturation, value)

    @Test
    fun `text over any cover`() {
        val s = LyrenneDark
        for (hue in 0 until 360 step 10) for (blob in listOf(TintSurface.BlobA, TintSurface.BlobB, TintSurface.BlobC)) {
            val light = blob.of(hue.toFloat())
            // The loudest moment, at a light's centre with a second one half over it
            val lit = light.copy(alpha = PAGE_GLOW * 0.45f).compositeOver(light.copy(alpha = PAGE_GLOW).compositeOver(s.background))
            val sheen = Color.White.copy(alpha = SHEEN)
            for ((name, pane) in listOf(
                "page" to lit,
                "card" to s.surfaceContainer.glass().compositeOver(lit),
                "field" to s.surfaceContainerHigh.glass().compositeOver(lit),
                "rail" to s.surfaceContainerLowest.glass().compositeOver(lit),
                "tab bar" to sheen.compositeOver(s.surfaceContainerLow.glass().compositeOver(lit)),
                "player card" to sheen.compositeOver(TintSurface.Dock.of(hue.toFloat()).glass().compositeOver(lit)),
            )) {
                check("$name text", s.onSurface, pane)
                check("$name second line", s.onSurfaceVariant, pane)
                check("$name accent", s.primary, pane)
            }
            val card = sheen.compositeOver(TintSurface.Dock.of(hue.toFloat()).glass().compositeOver(lit))
            check("player card artist", s.onSurface.copy(alpha = 0.8f), card)
        }
    }
}
