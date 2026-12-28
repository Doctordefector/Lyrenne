package com.lyrenne.desktop.demo

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import com.lyrenne.desktop.playback.DesktopPlayer
import com.lyrenne.desktop.settings.PreferencesManager
import com.lyrenne.desktop.settings.ThemeMode
import com.lyrenne.desktop.ui.App
import com.lyrenne.desktop.ui.theme.LyrenneTheme
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Dev tool: the app's main surfaces in both themes with the demo library and a song playing, for
 * judging the glow, the glass and the menus by eye. Output: build/snapshots/look/.
 *
 *   ./gradlew :desktop:test --tests '*LookSnapshot*' -Psnapshots
 */
@OptIn(ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
class LookSnapshot {
    @Test
    fun look() {
        assumeTrue(System.getProperty("snapshots") != null)
        val out = File("build/snapshots/look").apply { mkdirs() }
        DemoFixtures.seedLibrary()
        PreferencesManager.initialize()
        PreferencesManager.setOnboardingCompleted(true)
        val player = DesktopPlayer()
        for (theme in listOf(ThemeMode.DARK, ThemeMode.LIGHT)) {
            DemoFixtures.show(player, DemoFixtures.songs[1], 4_600)
            val scene = ImageComposeScene(1280, 800, Density(1f)) {
                LyrenneTheme(themeMode = theme) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { App(player) }
                }
            }
            val start = System.nanoTime()
            fun frame() = scene.render(System.nanoTime() - start)
            fun pump(ms: Long) { val end = System.currentTimeMillis() + ms; while (System.currentTimeMillis() < end) { frame(); Thread.sleep(20) } }
            fun press(x: Int, y: Int, right: Boolean = false) {
                val at = Offset(x.toFloat(), y.toFloat())
                val button = if (right) PointerButton.Secondary else PointerButton.Primary
                scene.sendPointerEvent(PointerEventType.Move, at)
                scene.sendPointerEvent(PointerEventType.Press, at, buttons = PointerButtons(isPrimaryPressed = !right, isSecondaryPressed = right), button = button)
                scene.sendPointerEvent(PointerEventType.Release, at, button = button)
                pump(700)
            }
            fun shot(name: String) = File(out, "$name-${theme.name.lowercase()}.png").writeBytes(frame().encodeToData(EncodedImageFormat.PNG)!!.bytes)
            pump(2_000)
            press(38, 335)
            pump(1_200)
            shot("library")
            press(100, 330, right = true)
            shot("menu")
            press(700, 60)
            com.lyrenne.desktop.ui.AppShortcuts.preview(KeyEvent(Key.L, KeyEventType.KeyDown, isCtrlPressed = true))
            pump(1_200)
            shot("lyrics")
            // Another song: the page changes colour with it
            DemoFixtures.show(player, DemoFixtures.songs[3], 30_000)
            com.lyrenne.desktop.ui.AppShortcuts.preview(KeyEvent(Key.Q, KeyEventType.KeyDown, isCtrlPressed = true))
            pump(2_000)
            shot("queue")
            press(38, 750)
            pump(800)
            shot("settings")
            scene.close()
        }
        player.release()
    }
}
