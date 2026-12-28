package com.lyrenne.desktop.demo

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import com.lyrenne.desktop.playback.DesktopPlayer
import com.lyrenne.desktop.settings.PreferencesManager
import com.lyrenne.desktop.settings.ThemeMode
import com.lyrenne.desktop.ui.App
import com.lyrenne.desktop.ui.theme.LyrenneTheme
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.Component
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import java.io.File
import java.lang.management.ManagementFactory
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.SwingUtilities
import kotlin.concurrent.thread

/**
 * Dev tool: what the whole app costs in a real 1280x800 window, as share of one core, with the
 * demo library and a song "playing" (its position ticking five times a second, as the player's
 * does). Opens a non-focusable window for under a minute. Skipped unless run with -PstageCpu:
 *
 *   ./gradlew :desktop:test --tests '*AppCpuProbe*' -PstageCpu
 *
 * LYRENNE_PROBE_RENDER=SOFTWARE measures without a GPU, the worst a weak or driverless PC can do.
 * Report: build/app-cpu-<renderer>.txt
 */
@OptIn(androidx.compose.ui.InternalComposeUiApi::class)
class AppCpuProbe {
    @Test
    fun measure() {
        assumeTrue(System.getProperty("stageCpu") != null)
        val renderer = System.getenv("LYRENNE_PROBE_RENDER")
        if (renderer != null) System.setProperty("skiko.renderApi", renderer)
        DemoFixtures.seedLibrary()
        PreferencesManager.initialize()
        PreferencesManager.setOnboardingCompleted(true)
        val player = DesktopPlayer()
        val song = DemoFixtures.songs[1]
        DemoFixtures.show(player, song, 1_000)

        lateinit var window: ComposeWindow
        SwingUtilities.invokeAndWait {
            window = ComposeWindow().apply {
                focusableWindowState = false
                isAutoRequestFocus = false
                title = "App CPU probe"
                setSize(1280, 800)
                setLocation(40, 40)
                setContent {
                    // The window must not take focus, but is measured as if it had it
                    val info = LocalWindowInfo.current
                    CompositionLocalProvider(com.lyrenne.desktop.ui.stage.LocalHasGpu provides !renderApi.name.startsWith("SOFTWARE"), LocalWindowInfo provides object : WindowInfo by info { override val isWindowFocused = true }) {
                        LyrenneTheme(themeMode = ThemeMode.DARK) {
                            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { App(player) }
                        }
                    }
                }
                isVisible = true
            }
        }
        val done = AtomicBoolean(false)
        val ticking = AtomicBoolean(true)
        thread(isDaemon = true) {
            var pos = 1_000L
            while (!done.get()) {
                Thread.sleep(200)
                if (ticking.get()) { pos = 1_000 + (pos - 800) % 12_000; DemoFixtures.show(player, song, pos) }
            }
        }

        fun at(x: Int, y: Int, make: (Component, Int, Int) -> MouseEvent) = SwingUtilities.invokeAndWait {
            val c = SwingUtilities.getDeepestComponentAt(window.contentPane, x, y)
            val p = SwingUtilities.convertPoint(window.contentPane, x, y, c)
            c.dispatchEvent(make(c, p.x, p.y))
        }
        fun mouse(id: Int, x: Int, y: Int, mods: Int, button: Int) = at(x, y) { c, cx, cy ->
            MouseEvent(c, id, System.currentTimeMillis(), mods, cx, cy, 1, false, button)
        }
        fun click(x: Int, y: Int) {
            mouse(MouseEvent.MOUSE_MOVED, x, y, 0, 0)
            mouse(MouseEvent.MOUSE_PRESSED, x, y, InputEvent.BUTTON1_DOWN_MASK, 1)
            mouse(MouseEvent.MOUSE_RELEASED, x, y, 0, 1)
        }
        fun wheel(x: Int, y: Int, by: Int) = at(x, y) { c, cx, cy ->
            MouseWheelEvent(c, MouseEvent.MOUSE_WHEEL, System.currentTimeMillis(), 0, cx, cy, 0, false, MouseWheelEvent.WHEEL_UNIT_SCROLL, 3, by)
        }
        fun shot(name: String) {
            val b = window.bounds
            // The probe's own window only
            javax.imageio.ImageIO.write(java.awt.Robot().createScreenCapture(b), "png", File("build/snapshots/probe-$name.png").apply { parentFile.mkdirs() })
        }

        val os = ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean
        fun sample(ms: Long, during: () -> Unit = { Thread.sleep(ms) }): Double {
            val c0 = os.processCpuTime; val t0 = System.nanoTime()
            during()
            return (os.processCpuTime - c0).toDouble() / (System.nanoTime() - t0) * 100
        }
        fun scroll(ms: Long) {
            val end = System.nanoTime() + ms * 1_000_000
            var i = 0
            while (System.nanoTime() < end) { wheel(400, 450, if (i++ / 12 % 2 == 0) 1 else -1); Thread.sleep(60) }
        }

        Thread.sleep(3_000)
        click(38, 335) // Library
        scroll(9_000)  // warm-up for the JIT, on the thing measured
        val out = LinkedHashMap<String, Double>()
        out["scrolling a list"] = sample(8_000) { scroll(8_000) }
        Thread.sleep(2_000)
        out["song playing, nothing open"] = sample(8_000)
        SwingUtilities.invokeAndWait {
            com.lyrenne.desktop.ui.AppShortcuts.preview(
                androidx.compose.ui.input.key.KeyEvent(androidx.compose.ui.input.key.Key.L, androidx.compose.ui.input.key.KeyEventType.KeyDown, isCtrlPressed = true)
            )
        }
        Thread.sleep(4_000)
        shot("lyrics")
        out["word by word lyrics open"] = sample(8_000)
        ticking.set(false)
        DemoFixtures.pause(player)
        Thread.sleep(3_000)
        out["paused"] = sample(6_000)
        done.set(true)
        val api = window.renderApi
        SwingUtilities.invokeAndWait { window.dispose() }
        val report = out.entries.joinToString("\n") { (k, v) -> "$api $k: %.1f%% of one core".format(v) }
        println(report)
        File("build/app-cpu-${renderer ?: "GPU"}.txt").writeText(report + "\n")
    }
}
