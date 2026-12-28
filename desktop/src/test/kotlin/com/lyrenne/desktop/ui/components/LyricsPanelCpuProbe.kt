package com.lyrenne.desktop.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.unit.dp
import com.lyrenne.desktop.settings.ThemeMode
import com.lyrenne.desktop.ui.stage.StageRewindFixtures
import com.lyrenne.desktop.ui.theme.LyrenneTheme
import kotlinx.coroutines.delay
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.lang.management.ManagementFactory
import javax.swing.SwingUtilities

/**
 * Dev tool: what the lyrics panel's moving parts cost in a real 1280x720 window, as share of one
 * core. Opens a non-focusable window for under a minute. Skipped unless run with -PstageCpu:
 *
 *   ./gradlew :desktop:test --tests '*LyricsPanelCpuProbe*' -PstageCpu
 */
class LyricsPanelCpuProbe {
    @Test
    fun measure() {
        assumeTrue(System.getProperty("stageCpu") != null)
        val lines = StageRewindFixtures.lyrics()
        val modes = listOf("still", "words")
        val mode = mutableIntStateOf(0)
        lateinit var window: ComposeWindow
        SwingUtilities.invokeAndWait {
            window = ComposeWindow().apply {
                focusableWindowState = false
                isAutoRequestFocus = false
                title = "Lyrics panel CPU probe"
                setSize(1280, 720)
                setLocation(40, 40)
                setContent {
                    LyrenneTheme(themeMode = ThemeMode.DARK) {
                        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                            val m = modes[mode.intValue]
                            var position by remember { mutableLongStateOf(4_000L) }
                            // The player reports about five times a second
                            LaunchedEffect(m) {
                                while (m.startsWith("words")) { delay(200); position = 4_000 + (position - 3_800) % 24_000 }
                            }
                            Box(Modifier.fillMaxSize()) {
                                Box(Modifier.align(Alignment.CenterEnd).width(400.dp).fillMaxHeight().padding(16.dp)) {
                                    SyncedLyricsView(lines, position, isPlaying = m.startsWith("words"), speed = 1f)
                                }
                            }
                        }
                    }
                }
                isVisible = true
            }
        }
        val os = ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean
        fun sample(seconds: Long): Double {
            val c0 = os.processCpuTime; val t0 = System.nanoTime()
            Thread.sleep(seconds * 1000)
            return (os.processCpuTime - c0).toDouble() / (System.nanoTime() - t0) * 100
        }
        Thread.sleep(12_000) // warm-up: the JIT is still busy well after the first frame
        val report = modes.indices.joinToString("\n") { i ->
            // A write from this thread is only noticed once announced, and an idle window has no frame to do it.
            SwingUtilities.invokeAndWait { mode.intValue = i; Snapshot.sendApplyNotifications() }
            Thread.sleep(2000)
            "LYRICS PANEL CPU ${modes[i]}: %.1f%% of one core".format(sample(10))
        }
        SwingUtilities.invokeAndWait { window.dispose() }
        println(report)
        File("build/lyrics-panel-cpu.txt").writeText(report + "\n")
    }
}
