package com.lyrenne.desktop.demo

import com.lyrenne.desktop.AppPaths
import com.lyrenne.desktop.auth.AuthManager
import com.lyrenne.desktop.auth.AuthState
import com.lyrenne.desktop.db.DatabaseHelper
import com.lyrenne.desktop.lyrics.LyricLine
import com.lyrenne.desktop.lyrics.LyricWord
import com.lyrenne.desktop.lyrics.LyricsManager
import com.lyrenne.desktop.lyrics.LyricsState
import com.lyrenne.desktop.playback.DesktopPlayer
import com.lyrenne.desktop.playback.PlaybackState
import com.lyrenne.desktop.playback.SongInfo
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.skia.Color4f
import org.jetbrains.skia.Gradient
import org.jetbrains.skia.Color as SkColor
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.Paint
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.Point
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Shader
import org.jetbrains.skia.Surface
import java.io.File
import java.time.LocalDateTime

/**
 * The library shown in the README, the site and the clips. Nothing here comes from anyone's
 * account: the songs and artists are made up, except one everybody already knows.
 */
internal object DemoFixtures {
    private data class Demo(val title: String, val artist: String, val album: String, val seconds: Int)

    private val catalogue = listOf(
        Demo("Never Gonna Give You Up", "Rick Astley", "Whenever You Need Somebody", 213),
        Demo("Neon Rain", "Kite Theory", "City Static", 201),
        Demo("Late Train Home", "Odessa Rain", "Low Sun", 242),
        Demo("Satellites", "Low Orbit", "First Light", 187),
        Demo("Paper Boats", "The Paper Lanterns", "Tidewater", 226),
        Demo("Golden Hour Again", "Mira Sol", "Afterglow", 198),
        Demo("Velvet Static", "Static Bloom", "Ghost Notes", 254),
        Demo("Midnight Bakery", "Juniper Vale", "Sideways", 176),
        Demo("Echo Park Lights", "Aurora Lane", "Afterglow", 219),
        Demo("Slow Tide", "Northbound Tide", "Harbour", 263),
        Demo("Glass Houses", "Cass Ember", "Ghost Notes", 205),
        Demo("Wildflower Season", "Mira Sol", "First Light", 191),
        Demo("Ferris Wheel", "Kite Theory", "City Static", 233),
        Demo("Weightless", "Low Orbit", "First Light", 248),
    )

    private val palettes = listOf(
        intArrayOf(0xFFFF5D8F.toInt(), 0xFF3B1C71.toInt(), 0xFFFFD36E.toInt()),
        intArrayOf(0xFF20BDFF.toInt(), 0xFF2B1055.toInt(), 0xFFFF61D2.toInt()),
        intArrayOf(0xFFF9A03F.toInt(), 0xFF7B2D26.toInt(), 0xFFFFE8B8.toInt()),
        intArrayOf(0xFF5EEAD4.toInt(), 0xFF0B2545.toInt(), 0xFFF4F1DE.toInt()),
        intArrayOf(0xFF90BE6D.toInt(), 0xFF1D3557.toInt(), 0xFFF1FAEE.toInt()),
        intArrayOf(0xFFFFC857.toInt(), 0xFFE9724C.toInt(), 0xFF481D24.toInt()),
        intArrayOf(0xFFB388EB.toInt(), 0xFF240046.toInt(), 0xFF72EFDD.toInt()),
    )

    /** Cover art drawn here, so nothing published carries someone else's artwork. */
    private fun cover(index: Int): ByteArray {
        val s = 600f
        val surface = Surface.makeRasterN32Premul(s.toInt(), s.toInt())
        val c = surface.canvas
        val (a, b, accent) = palettes[index % palettes.size]
        fun fill(color: Int) = Paint().apply { this.color = color; isAntiAlias = true }
        fun soft(color: Int, alpha: Int) = fill(SkColor.withA(color, alpha))
        c.drawRect(Rect.makeWH(s, s), Paint().apply { shader = Shader.makeLinearGradient(Point(0f, 0f), Point(0f, s), Gradient(Gradient.Colors(arrayOf(Color4f(b), Color4f(a)), tileMode = org.jetbrains.skia.FilterTileMode.CLAMP))) })
        val rnd = java.util.Random(index * 31L + 5)
        when (if (index == 0) 0 else 1 + index % 4) {
            0 -> { // 1987, in type
                repeat(9) { i -> c.drawRect(Rect.makeXYWH(0f, 330f + i * 32f, s, 3f + i * 1.6f), soft(accent, 150)) }
                c.drawCircle(430f, 190f, 120f, fill(accent))
                val font = Font(FontMgr.default.matchFamilyStyle("Segoe UI", FontStyle.BOLD), 104f)
                listOf("NEVER", "GONNA", "GIVE", "YOU UP").forEachIndexed { i, w ->
                    c.drawString(w, 42f, 190f + i * 106f, font, fill(0x66000000))
                    c.drawString(w, 36f, 184f + i * 106f, font, fill(SkColor.WHITE))
                }
            }
            1 -> { // sun over ridges
                c.drawCircle(300f, 250f, 135f, fill(accent))
                repeat(3) { l ->
                    val path = org.jetbrains.skia.PathBuilder().moveTo(0f, s)
                    var x = 0f
                    while (x <= s) { path.lineTo(x, 340f + l * 75f + 45f * kotlin.math.sin(x / (70f + l * 25f) + index + l)); x += 6f }
                    c.drawPath(path.lineTo(s, s).closePath().detach(), soft(b, 120 + l * 55))
                }
            }
            2 -> repeat(7) { i -> // rings
                c.drawCircle(300f, 300f, 270f - i * 38f, Paint().apply {
                    color = SkColor.withA(accent, 60 + i * 26); mode = PaintMode.STROKE; strokeWidth = 14f; isAntiAlias = true
                })
            }
            3 -> repeat(11) { i -> // skyline
                val h = 130f + rnd.nextInt(280)
                c.drawRect(Rect.makeXYWH(i * 55f, s - h, 50f, h), soft(b, 235))
                for (wy in 0 until (h / 34).toInt()) for (wx in 0..1) if (rnd.nextInt(3) > 0)
                    c.drawRect(Rect.makeXYWH(i * 55f + 10 + wx * 19, s - h + 14 + wy * 34, 10f, 15f), soft(accent, 210))
            }
            else -> repeat(6) { i -> // tilted blocks
                c.save(); c.translate(300f, 300f); c.rotate(20f + i * 15f)
                c.drawRect(Rect.makeXYWH(-230f + i * 30, -230f + i * 30, 460f - i * 60, 460f - i * 60), soft(if (i % 2 == 0) accent else b, 130))
                c.restore()
            }
        }
        return surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
    }

    val songs: List<SongInfo> by lazy {
        val dir = File("build/snapshots/demo/covers").apply { mkdirs() }
        catalogue.mapIndexed { i, d ->
            val f = File(dir, "$i.png").apply { writeBytes(cover(i)) }
            SongInfo("demo$i", d.title, d.artist, f.absolutePath, durationMs = d.seconds * 1000L, album = d.album, duration = d.seconds)
        }
    }

    private var seeded = false

    /** Replaces the test run's database with the demo library. Refuses to run beside a sign-in. */
    fun seedLibrary() {
        if (seeded) return // one JVM, one database
        seeded = true
        check(AppPaths.dataDir.canonicalPath.contains("build${File.separator}")) { "Not a build folder: ${AppPaths.dataDir}" }
        check(!AppPaths.credentialsFile.exists()) { "Signed-in data folder, not a demo one: ${AppPaths.dataDir}" }
        // A leftover copy from UiSnapshot holds the developer's own library
        listOf("lyrenne.db", "lyrenne.db-wal", "lyrenne.db-shm", "preferences.properties", "lyrics-overrides.json", "lyrics-offsets.json")
            .forEach { File(AppPaths.dataDir, it).delete() }
        DatabaseHelper.initialize()
        check(DatabaseHelper.getAllEvents().isEmpty() && DatabaseHelper.getAllPlaylistsOnce().isEmpty()) { "Library was not empty" }
        val now = LocalDateTime.of(2026, 12, 1, 12, 0)
        DatabaseHelper.transaction {
            songs.forEachIndexed { i, s ->
                val at = now.minusHours(i.toLong()).toString()
                DatabaseHelper.insertSong(s.id, s.title, s.duration, s.thumbnailUrl, albumName = s.album, liked = true, likedDate = at, inLibrary = at)
                DatabaseHelper.insertArtistIfMissing("artist-${s.artist}", s.artist)
                DatabaseHelper.insertSongArtistMap(s.id, "artist-${s.artist}", 0)
            }
            listOf("Late night ranked", "Stream starting soon", "Long drives", "Boss fights only").forEachIndexed { p, name ->
                DatabaseHelper.insertPlaylist("LPdemo$p", name, thumbnailUrl = songs[p + 1].thumbnailUrl)
                (if (p == 0) songs.indices.toList() else songs.indices.filter { (it + p) % 3 != 0 })
                    .forEachIndexed { pos, i -> DatabaseHelper.addSongToPlaylist("LPdemo$p", songs[i].id, pos) }
            }
        }
        flow<AuthState>(AuthManager, "_authState").value = AuthState(isLoggedIn = true, accountInfo = com.lyrenne.desktop.auth.AccountInfo("Demo", "", ""))
    }

    private fun line(start: Long, text: String, wordMs: Long): LyricLine {
        var t = start
        val words = text.split(' ').map { w -> LyricWord(w, t, t + wordMs - 40).also { t += wordMs } }
        return LyricLine(start, text, words)
    }

    /** Only the hook of the real song. */
    private val rick = listOf(
        LyricLine(0, ""),
        line(43_000, "Never gonna give you up", 400),
        line(45_200, "Never gonna let you down", 400),
    )

    private val neon = listOf(
        "Neon rain on the window", "Every light in the city is humming", "I can hear you in the static",
        "Hold on, the night is young", "And the trains run late again", "Paper boats on a silver river",
    ).let { text ->
        var t = 1_000L
        text.map { l -> line(t, l, 330).also { t += l.split(' ').size * 330L + 350 } }
    }

    fun lyricsFor(song: SongInfo): List<LyricLine>? = when (song) { songs[0] -> rick; songs[1] -> neon; else -> null }

    @Suppress("UNCHECKED_CAST")
    private fun <T> flow(owner: Any, name: String): MutableStateFlow<T> =
        owner.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(owner) as MutableStateFlow<T>

    /** Stops the song [show] started. */
    fun pause(player: DesktopPlayer) {
        val state = flow<PlaybackState>(player, "_state")
        state.value = state.value.copy(isPlaying = false)
    }

    /** Puts [song] at [positionMs] without a network or VLC. The UI cannot tell the difference. */
    fun show(player: DesktopPlayer, song: SongInfo, positionMs: Long) {
        flow<PlaybackState>(player, "_state").value = PlaybackState(
            isPlaying = true, currentSong = song, position = positionMs, duration = song.durationMs,
            queue = songs, currentIndex = songs.indexOf(song),
        )
        val state = flow<LyricsState>(LyricsManager, "_state")
        if (state.value.songId != song.id || state.value.lyrics == null) {
            state.value = LyricsState(songId = song.id, lyrics = "demo", lines = lyricsFor(song), source = "BetterLyrics")
        }
    }
}
