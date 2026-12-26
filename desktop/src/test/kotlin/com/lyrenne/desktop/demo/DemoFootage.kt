package com.lyrenne.desktop.demo

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.lyrenne.desktop.gamemode.OverlayContent
import com.lyrenne.desktop.gamemode.OverlayCorner
import com.lyrenne.desktop.gamemode.OverlayFlash
import com.lyrenne.desktop.gamemode.OverlayView
import com.lyrenne.desktop.playback.DesktopPlayer
import com.lyrenne.desktop.settings.PreferencesManager
import com.lyrenne.desktop.settings.ThemeMode
import com.lyrenne.desktop.ui.App
import com.lyrenne.desktop.ui.stage.StageActions
import com.lyrenne.desktop.ui.stage.StageClock
import com.lyrenne.desktop.ui.stage.StageView
import com.lyrenne.desktop.ui.theme.LyrenneTheme
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.pow
import kotlin.math.sin

/**
 * Dev tool: the screenshots and clip frames for the README and the site, from the real UI with
 * [DemoFixtures]' library. Never shows anyone's account, and draws nothing on the desktop.
 *
 *   ./gradlew :desktop:test --tests '*DemoFootage*' -Psnapshots
 *
 * Output: build/snapshots/demo/ (app.png, and one PNG per frame in overlay/ and stage/).
 * `packaging/site-media.sh` turns those into the files in docs/images. The frames take about five
 * minutes; `--tests '*DemoFootage.app'` alone takes seconds.
 */
@OptIn(ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
class DemoFootage {
    private val out = File("build/snapshots/demo").apply { mkdirs() }

    /** A scene on its own clock, so a slow render never shows as a stutter. */
    private inner class Stage(val w: Int, val h: Int, density: Float, content: @Composable () -> Unit) {
        val scene = ImageComposeScene(w, h, Density(density)) {
            LyrenneTheme(themeMode = ThemeMode.DARK) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() }
            }
        }
        var ms = 0L
        fun frame(stepMs: Long = 33) = scene.render(ms * 1_000_000).also { ms += stepMs }
        /** Real time as well as scene time: covers load on other threads. */
        fun settle(realMs: Long) { val end = System.currentTimeMillis() + realMs; while (System.currentTimeMillis() < end) { frame(); Thread.sleep(20) } }
        fun click(x: Float, y: Float) {
            val at = Offset(x, y)
            scene.sendPointerEvent(PointerEventType.Move, at)
            scene.sendPointerEvent(PointerEventType.Press, at, buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
            scene.sendPointerEvent(PointerEventType.Release, at, button = PointerButton.Primary)
            settle(900)
        }
        fun save(file: File) { file.parentFile.mkdirs(); file.writeBytes(frame(0).encodeToData(EncodedImageFormat.PNG)!!.bytes) }
    }

    /** A made-up night drive, so the overlay sits over something that moves like a game. */
    private fun DrawScope.game(t: Float) {
        val w = size.width; val h = size.height; val horizon = h * 0.47f; val cx = w / 2
        drawRect(Brush.verticalGradient(listOf(Color(0xFF120B2E), Color(0xFF4A1D5E), Color(0xFFE0567A), Color(0xFFFFB36B)), endY = horizon), size = Size(w, horizon))
        val rnd = java.util.Random(4)
        repeat(70) { drawCircle(Color.White.copy(alpha = 0.25f + 0.5f * rnd.nextFloat()), 0.6f + rnd.nextFloat() * 1.4f, Offset(rnd.nextFloat() * w, rnd.nextFloat() * horizon * 0.55f)) }
        val sun = Offset(w * 0.40f, horizon - h * 0.09f); val r = h * 0.15f
        drawCircle(Brush.radialGradient(listOf(Color(0x88FFD08A), Color.Transparent), sun, r * 2.6f), r * 2.6f, sun)
        drawCircle(Brush.verticalGradient(listOf(Color(0xFFFFF0B0), Color(0xFFFF7A8A)), sun.y - r, sun.y + r), r, sun)
        for (layer in 0..1) {
            val p = Path().apply { moveTo(0f, horizon) }
            var x = 0f
            while (x <= w + 8) {
                val u = x / w * 9 + layer * 4 + t * 0.03f * (layer + 1)
                p.lineTo(x, horizon - h * (0.10f - layer * 0.035f) * (0.55f + 0.3f * sin(u) + 0.22f * sin(u * 2.7f + 1))); x += 8
            }
            p.lineTo(w, horizon); p.close()
            drawPath(p, if (layer == 0) Color(0xFF5A2560) else Color(0xFF2A1238))
        }
        drawRect(Brush.verticalGradient(listOf(Color(0xFF3A1A45), Color(0xFF120A1E)), horizon, h), Offset(0f, horizon), Size(w, h - horizon))
        // z runs 0 at the horizon to 1 at the bumper; the road sways a little
        fun mid(z: Float) = cx + sin(t * 0.5f) * w * 0.10f * (1 - z).pow(2)
        fun y(z: Float) = horizon + (h - horizon) * z
        val road = Path().apply {
            moveTo(mid(0f) - w * 0.012f, horizon)
            for (i in 0..24) { val z = i / 24f; lineTo(mid(z) - w * (0.012f + 0.50f * z), y(z)) }
            for (i in 24 downTo 0) { val z = i / 24f; lineTo(mid(z) + w * (0.012f + 0.50f * z), y(z)) }
            close()
        }
        drawPath(road, Brush.verticalGradient(listOf(Color(0xFF3B2C4A), Color(0xFF191522)), horizon, h))
        fun strip(z0: Float, z1: Float, side: Float, half: Float, color: Color) {
            fun px(z: Float, e: Float) = mid(z) + (side * (0.012f + 0.50f * z) + e * half * (0.03f + z)) * w
            drawPath(Path().apply { moveTo(px(z0, -1f), y(z0)); lineTo(px(z0, 1f), y(z0)); lineTo(px(z1, 1f), y(z1)); lineTo(px(z1, -1f), y(z1)); close() }, color)
        }
        for (i in 0 until 14) {
            val phase = (i + (t * 2.4f) % 1f) / 14f
            val z0 = phase.pow(3); val z1 = ((phase + 0.034f).coerceAtMost(1f)).pow(3)
            strip(z0, z1, -0.33f, 0.006f, Color(0xCCFFFFFF)); strip(z0, z1, 0.33f, 0.006f, Color(0xCCFFFFFF))
            strip(z0, z1, -1f, 0.016f, Color(0xFFFF5D8F)); strip(z0, z1, 1f, 0.016f, Color(0xFFFF5D8F))
            for (s in listOf(-1.35f, 1.35f)) { // lamp posts
                val x = mid(z0) + s * (0.012f + 0.50f * z0) * w; val tall = h * 0.42f * z0
                drawLine(Color(0xFF17101F), Offset(x, y(z0)), Offset(x, y(z0) - tall), 1 + 9 * z0)
                drawCircle(Brush.radialGradient(listOf(Color(0xFFFFE2A8), Color(0x00FFB050)), Offset(x, y(z0) - tall), 3 + 60 * z0), 3 + 60 * z0, Offset(x, y(z0) - tall))
            }
        }
        // The car
        val bob = sin(t * 17) * h * 0.0012f; val x = cx + sin(t * 0.8f) * w * 0.03f; val b = h * 0.93f + bob; val u = h * 0.01f
        drawOval(Color(0x99000000), Offset(x - 19 * u, b - 2.5f * u), Size(38 * u, 5 * u))
        for (s in listOf(-1, 1)) drawRoundRect(Color(0xFF08070B), Offset(x + s * 13 * u - 3 * u, b - 6 * u), Size(6 * u, 6.5f * u), androidx.compose.ui.geometry.CornerRadius(1.4f * u))
        drawPath(Path().apply { moveTo(x - 10 * u, b - 21 * u); lineTo(x + 10 * u, b - 21 * u); lineTo(x + 14 * u, b - 13 * u); lineTo(x - 14 * u, b - 13 * u); close() }, Color(0xFF14202E))
        drawRoundRect(Brush.verticalGradient(listOf(Color(0xFF35C3E8), Color(0xFF12456B)), b - 14 * u, b - 3 * u), Offset(x - 17 * u, b - 14 * u), Size(34 * u, 11 * u), androidx.compose.ui.geometry.CornerRadius(3 * u))
        drawRoundRect(Color(0xFF0B1B29), Offset(x - 15 * u, b - 10.5f * u), Size(30 * u, 3.4f * u), androidx.compose.ui.geometry.CornerRadius(1.6f * u))
        for (s in listOf(-1, 1)) {
            val lamp = Offset(x + s * 11.5f * u, b - 8.8f * u)
            drawCircle(Brush.radialGradient(listOf(Color(0xAAFF2D4A), Color.Transparent), lamp, 8 * u), 8 * u, lamp)
            drawRoundRect(Color(0xFFFF4A60), Offset(lamp.x - 3 * u, lamp.y - 0.8f * u), Size(6 * u, 1.7f * u), androidx.compose.ui.geometry.CornerRadius(u))
        }
        // HUD: a rev gauge and a boost bar
        val g = Offset(w * 0.90f, h * 0.84f); val gr = h * 0.095f
        drawCircle(Color(0x88000000), gr * 1.2f, g)
        drawArc(Color(0x55FFFFFF), 135f, 270f, false, g - Offset(gr, gr), Size(gr * 2, gr * 2), style = Stroke(h * 0.011f, cap = StrokeCap.Round))
        drawArc(Color(0xFFFFC857), 135f, 185f + 40f * sin(t * 1.3f), false, g - Offset(gr, gr), Size(gr * 2, gr * 2), style = Stroke(h * 0.011f, cap = StrokeCap.Round))
        drawRoundRect(Color(0x88000000), Offset(w * 0.035f, h * 0.915f), Size(w * 0.17f, h * 0.022f), androidx.compose.ui.geometry.CornerRadius(h * 0.011f))
        drawRoundRect(Color(0xFF35C3E8), Offset(w * 0.035f, h * 0.915f), Size(w * 0.17f * (0.65f + 0.2f * sin(t * 0.7f)), h * 0.022f), androidx.compose.ui.geometry.CornerRadius(h * 0.011f))
    }

    private fun offlinePlayer() = DesktopPlayer().apply {
        downloadedFileFor = { null }; streamFor = { "https://stream.invalid/$it" }; autoplayAllowed = { false }
    }

    private fun frames(name: String) = File(out, name).apply { deleteRecursively(); mkdirs() }

    @Test
    fun overlay() {
        assumeTrue(System.getProperty("snapshots") != null)
        DemoFixtures.seedLibrary(); PreferencesManager.initialize()
        val player = offlinePlayer()
        val (rick, neon) = DemoFixtures.songs
        var t by mutableFloatStateOf(0f)
        var view by mutableStateOf(OverlayView.NONE)
        DemoFixtures.show(player, neon, 0); // both covers are loaded before the camera rolls
        val s = Stage(1280, 720, 1.25f) {
            Box(Modifier.fillMaxSize()) {
                Canvas(Modifier.fillMaxSize()) { game(t) }
                OverlayContent(player, view, OverlayCorner.TOP_RIGHT, Modifier.fillMaxSize().padding(12.dp))
            }
        }
        view = OverlayView(card = true, lyrics = true); s.settle(1200)
        DemoFixtures.show(player, rick, 40_000); s.settle(1200)
        view = OverlayView.NONE; s.settle(700)
        val dir = frames("overlay")
        val skipAt = 6_300L
        for (i in 0 until 330) {
            val ms = i * 1000L / 30
            t = ms / 1000f
            if (ms < skipAt) DemoFixtures.show(player, rick, 41_600 + ms) else DemoFixtures.show(player, neon, ms - skipAt + 300)
            view = OverlayView(card = ms > 500, lyrics = ms > 500, flash = OverlayFlash(OverlayFlash.Kind.NEXT, "Next", 1).takeIf { ms in skipAt..(skipAt + 1400) })
            File(dir, "%04d.png".format(i)).writeBytes(s.frame().encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
        s.scene.close(); player.release()
    }

    @Test
    fun stage() {
        assumeTrue(System.getProperty("snapshots") != null)
        PreferencesManager.initialize()
        val neon = DemoFixtures.songs[1]
        val clock = StageClock()
        val s = Stage(1280, 720, 1f) {
            StageView(neon, true, neon.durationMs, DemoFixtures.songs[2], DemoFixtures.lyricsFor(neon), 0, emptyMap(), clock, null, {}, StageActions({}, {}, {}, {}))
        }
        clock.position.longValue = 4_400; s.settle(2500)
        val dir = frames("stage")
        for (i in 0 until 180) {
            val ms = i * 1000L / 30
            clock.position.longValue = 4_400 + ms; clock.time.floatValue = 12 + ms / 1000f
            File(dir, "%04d.png".format(i)).writeBytes(s.frame().encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
        s.scene.close()
    }

    /** The app itself: Library with the lyrics panel open. */
    @Test
    fun app() {
        assumeTrue(System.getProperty("snapshots") != null)
        DemoFixtures.seedLibrary(); PreferencesManager.initialize()
        PreferencesManager.setOnboardingCompleted(true); PreferencesManager.setRewindReminders(false)
        val player = offlinePlayer()
        val rick = DemoFixtures.songs[0]
        DemoFixtures.show(player, rick, 44_000)
        val s = Stage(1920, 1200, 1.5f) { App(player) }
        s.settle(1500)
        s.click(57f, 500f) // Library in the rail; Home would show YouTube's feed for this region
        s.click(1509f, 1125f) // Lyrics in the dock
        s.scene.sendPointerEvent(PointerEventType.Move, Offset(1100f, 5f)); s.settle(900) // no hover left on the button
        s.save(File(out, "app.png"))
        s.scene.close(); player.release()
    }
}
