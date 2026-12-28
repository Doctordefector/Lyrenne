package com.lyrenne.desktop.playback

import com.lyrenne.desktop.Platform
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import uk.co.caprica.vlcj.player.component.AudioPlayerComponent
import java.io.File
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * [MusicLevel] against the real bundled VLC and the real Windows meter: a wrong COM slot does not
 * throw, it takes the process down. Plays a beat at 2% volume. Only with -Psnapshots.
 */
class MusicLevelLiveCheck {
    @Test
    fun `follows a beat VLC is playing, and lets go when it stops`() {
        assumeTrue(System.getProperty("snapshots") != null && Platform.isWindows)
        val wav = beat()
        System.setProperty("jna.library.path", File("resources/windows-x64/vlc").absolutePath)
        val vlc = AudioPlayerComponent()
        try {
            val player = vlc.mediaPlayer()
            repeat(3) { round ->
                player.media().play(wav.path)
                player.audio().setVolume(2)
                Thread.sleep(3_500)
                val heard = (0 until 90).map { Thread.sleep(33); MusicLevel.now() }.filterNotNull()
                println("round $round: ${heard.size}/90 read, %.2f to %.2f".format(heard.minOrNull() ?: -1f, heard.maxOrNull() ?: -1f))
                assertTrue("only ${heard.size} readings", heard.size > 80)
                assertTrue("flat: ${heard.min()}..${heard.max()}", heard.max() - heard.min() > 0.2f)
                player.controls().stop()
                Thread.sleep(1_500) // the reader ends, and the next round starts it afresh
            }
        } finally {
            vlc.release()
        }
    }

    private fun beat(): File {
        val rate = 22_050
        val pcm = ByteArray(rate * 20 * 2)
        for (i in 0 until rate * 20) {
            val t = i / rate.toDouble()
            val v = ((0.6 * exp(-12 * (t % 0.5)) * sin(2 * PI * 110 * t) + 0.25 * sin(2 * PI * 330 * t)) * 32_000).toInt()
            pcm[i * 2] = v.toByte(); pcm[i * 2 + 1] = (v shr 8).toByte()
        }
        val format = javax.sound.sampled.AudioFormat(rate.toFloat(), 16, 1, true, false)
        return File.createTempFile("beat", ".wav").apply {
            deleteOnExit()
            javax.sound.sampled.AudioSystem.write(
                javax.sound.sampled.AudioInputStream(pcm.inputStream(), format, (pcm.size / 2).toLong()),
                javax.sound.sampled.AudioFileFormat.Type.WAVE, this,
            )
        }
    }
}
