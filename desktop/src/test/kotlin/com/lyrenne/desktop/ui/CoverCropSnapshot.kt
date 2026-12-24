package com.lyrenne.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import com.lyrenne.desktop.art.CoverPicture
import com.lyrenne.desktop.settings.ThemeMode
import com.lyrenne.desktop.ui.components.CoverCropDialog
import com.lyrenne.desktop.ui.theme.LyrenneTheme
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Dev tool: the playlist cover window before and after a drag and a zoom. Needs -Psnapshots. */
class CoverCropSnapshot {
    @Test
    fun render() {
        assumeTrue(System.getProperty("snapshots") != null)
        val picture = CoverPicture.decode(File("src/main/resources/icon.png").readBytes())
        for (theme in listOf(ThemeMode.DARK, ThemeMode.LIGHT)) {
            val scene = ImageComposeScene(560, 620, Density(1f)) {
                LyrenneTheme(themeMode = theme) {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                        CoverCropDialog(picture, onSave = {}, onDismiss = {})
                    }
                }
            }
            var t = 0L
            fun shot(name: String) {
                repeat(40) { t += 16_000_000L; scene.render(t) }
                val out = File("build/snapshots/cover-$name-${theme.name.lowercase()}.png").apply { parentFile.mkdirs() }
                out.writeBytes(scene.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
            shot("open")
            val middle = Offset(280f, 270f)
            repeat(6) { scene.sendPointerEvent(PointerEventType.Scroll, middle, scrollDelta = Offset(0f, -1f)) }
            scene.sendPointerEvent(PointerEventType.Move, middle)
            scene.sendPointerEvent(PointerEventType.Press, middle, buttons = androidx.compose.ui.input.pointer.PointerButtons(isPrimaryPressed = true))
            for (i in 1..8) scene.sendPointerEvent(PointerEventType.Move, middle + Offset(i * 10f, i * 10f), buttons = androidx.compose.ui.input.pointer.PointerButtons(isPrimaryPressed = true))
            scene.sendPointerEvent(PointerEventType.Release, middle + Offset(80f, 80f))
            shot("moved")
            scene.close()
        }
    }
}
