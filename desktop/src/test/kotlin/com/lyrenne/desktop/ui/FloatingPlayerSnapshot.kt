package com.lyrenne.desktop.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.lyrenne.desktop.settings.ThemeMode
import com.lyrenne.desktop.ui.components.FLOATING_PLAYER_WINDOW_DP
import com.lyrenne.desktop.ui.components.FloatingDisc
import com.lyrenne.desktop.ui.components.Tonearm
import com.lyrenne.desktop.ui.components.discAccent
import com.lyrenne.desktop.ui.stage.StagePalette
import com.lyrenne.desktop.ui.theme.LyrenneTheme
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Dev tool like UiSnapshot: the floating player's disc in its states over a desktop-ish backdrop,
 * to build/snapshots/floating-player.png. Skipped unless -Psnapshots.
 *
 * Covers are read from build/snapshots/covers/<name>.jpg when present (any square JPEG or PNG;
 * not in git), else a gradient stands in. Hues come from the cover through StagePalette, as live.
 *
 *   ./gradlew :desktop:test --tests '*FloatingPlayerSnapshot*' -Psnapshots
 */
class FloatingPlayerSnapshot {

    private data class Case(
        val cover: String, val title: String, val artist: String,
        val playing: Boolean, val hovered: Boolean, val progress: Float, val marqueeAt: Long = 0L,
    )

    private fun load(name: String): Pair<ImageBitmap?, List<Color>> {
        val f = File("build/snapshots/covers/$name.jpg")
        if (!f.exists()) return null to emptyList()
        val img = Image.makeFromEncoded(f.readBytes())
        val bmp = Bitmap.makeFromImage(img)
        val px = IntArray(16 * 16)
        var i = 0
        for (y in 0 until 16) for (x in 0 until 16) px[i++] = bmp.getColor(x * bmp.width / 16, y * bmp.height / 16)
        return img.toComposeImageBitmap() to StagePalette.dominant(px)
    }

    @Test
    fun render() {
        assumeTrue(System.getProperty("snapshots") != null)
        // Row 1 hovered (the controls, the arm lifted), row 2 playing and paused at rest.
        val rows = listOf(
            listOf(
                Case("acdc", "Back in Black", "AC/DC", true, true, 0.12f),
                Case("m83", "Midnight City", "M83", false, true, 0.34f),
                Case("queen", "Bohemian Rhapsody - Remastered 2011", "Queen", true, true, 0.87f),
            ),
            listOf(
                Case("yoasobi", "夜に駆ける", "YOASOBI", false, false, 0.2f),
                Case("daft", "Harder, Better, Faster, Stronger", "Daft Punk", true, false, 0.5f),
                Case("eagles", "Hotel California - 2013 Remaster (Live On MTV, 1994)", "Eagles", true, false, 0.8f, 5200L),
            ),
        )
        val cell = FLOATING_PLAYER_WINDOW_DP
        val scale = 2.5f
        val cols = rows.maxOf { it.size }
        val w = (cell * cols * scale).toInt()
        val h = (cell * rows.size * scale).toInt()
        val loaded = rows.flatten().map { it.cover }.distinct().associateWith { load(it) }
        val scene = ImageComposeScene(w, h, Density(scale)) {
            LyrenneTheme(themeMode = ThemeMode.DARK) {
                Column(
                    Modifier.fillMaxSize().background(
                        Brush.linearGradient(listOf(Color(0xFF0A2BD6), Color(0xFF3F7BFF), Color(0xFF8FA8D8)))
                    )
                ) {
                    rows.forEachIndexed { r, row ->
                        Row {
                            row.forEachIndexed { i, c ->
                                val (img, hues) = loaded.getValue(c.cover)
                                Box(Modifier.size(cell.dp), contentAlignment = Alignment.Center) {
                                    Box(Modifier.size(144.dp)) {
                                        FloatingDisc(
                                            title = c.title, artist = c.artist, isPlaying = c.playing,
                                            progress = c.progress, hovered = c.hovered,
                                            accent = discAccent(hues.firstOrNull()), hues = hues,
                                            onPrevious = {}, onPlayPause = {}, onNext = {},
                                            spin = 25f * (i + r * 3), marqueeAt = c.marqueeAt,
                                        ) {
                                            if (img != null) Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                            else Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF3A1C71), Color(0xFFFFAF7B)))))
                                        }
                                    }
                                    Tonearm(c.progress, lifted = c.hovered, modifier = Modifier.fillMaxSize())
                                }
                            }
                        }
                    }
                }
            }
        }
        val start = System.nanoTime()
        repeat(40) { scene.render(System.nanoTime() - start); Thread.sleep(30) }
        val data = scene.render(System.nanoTime() - start).encodeToData(EncodedImageFormat.PNG)!!
        File("build/snapshots").mkdirs()
        File("build/snapshots/floating-player.png").writeBytes(data.bytes)
        scene.close()
    }
}
