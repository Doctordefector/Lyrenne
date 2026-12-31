package com.lyrenne.android.settings

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.core.content.edit
import com.lyrenne.android.hardware.DeviceProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Every Lyrenne setting, one place. Each is a [Pref]: read `.value` or collect `.flow`, write with
 * `.set()`. Add new ones at the bottom of [Prefs] with a default that works for someone who never
 * opens Settings. Keys are never renamed: a new meaning gets a new key.
 */
object Prefs {
    private lateinit var sp: SharedPreferences
    private val all = mutableListOf<Pref<*>>()

    fun init(context: Context) {
        sp = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        all.forEach { it.load() }
    }

    class Pref<T>(private val key: String, private val default: T) {
        private val state = MutableStateFlow(default)
        val flow: StateFlow<T> get() = state.asStateFlow()
        val value: T get() = state.value

        init { all += this }

        @Suppress("UNCHECKED_CAST")
        internal fun load() {
            if (!::sp.isInitialized || !sp.contains(key)) return
            state.value = when (default) {
                is Boolean -> sp.getBoolean(key, default)
                is Int -> sp.getInt(key, default)
                is Float -> sp.getFloat(key, default)
                is String -> sp.getString(key, default)
                else -> default
            } as T
        }

        fun set(v: T) {
            state.value = v
            if (!::sp.isInitialized) return
            sp.edit {
                when (v) {
                    is Boolean -> putBoolean(key, v)
                    is Int -> putInt(key, v)
                    is Float -> putFloat(key, v)
                    is String -> putString(key, v)
                }
            }
        }
    }

    // Lights
    val glyphShow = Pref("glyphShow", true)

    // Second screen
    /**
     * Put the deck on the other screen by itself when playback starts. On by default only on known
     * dual-screen handhelds: elsewhere an extra display is usually a TV or a cast screen, where a
     * deck appearing uninvited would be a surprise.
     */
    // Off by default: testers found a deck appearing by itself confusing. Settings turns it on
    val deckAutoOpen = Pref("deckAutoOpen", false)
    /** The deck page last swiped to, so it reopens where the listener left it. */
    val deckPage = Pref("deckPage", 0)

    // Playback
    /** Lyrenne's own volume, 0..1, on top of the system's (and the Thor's bottom-screen gain). */
    val playerVolume = Pref("playerVolume", 1f)
    /** Media3 repeat mode: 0 off, 1 one, 2 all. Kept across restarts, like the desktop. */
    val repeatMode = Pref("repeatMode", 0)
    /** Shuffle as a mode, like repeat: a list started with it on plays shuffled. */
    val shuffle = Pref("shuffle", false)
    val playbackSpeed = Pref("playbackSpeed", 1f)
    /**
     * Queue similar songs when the queue runs out. Off until the listener turns it on, as on iOS:
     * a playlist ends where it ends. The desktop has it on (its issue #12).
     */
    val autoplay = Pref("autoplay", false)

    // System surfaces
    /** The sung line as an Android 16 Live Update (lock screen, status bar chip). */
    val liveLyrics = Pref("liveLyrics", false)
    /** The sung line to Lyricon, the LSPosed status-bar lyrics module, on rooted phones. */
    val statusBarLyrics = Pref("statusBarLyrics", false)
    /** A romanized reading under lines in other scripts (on by default, like the desktop). */
    val lyricsRomanize = Pref("lyricsRomanize", true)

    /** Lyrics sources switched off (LyricsSource names, comma separated), so a new one starts on. */
    val lyricsSourcesOff = Pref("lyricsSourcesOff", "")

    // Equalizer
    /** The system equalizer on our own audio session. Off until the listener turns it on. */
    val eqEnabled = Pref("eqEnabled", false)
    /** Band levels in millibels, comma separated, one per band of this device's equalizer. */
    val eqBands = Pref("eqBands", "")
    /** The preset the bands came from: "Flat", a Lyrenne or device preset, or "" once hand-tuned. */
    val eqPreset = Pref("eqPreset", "Flat")

    // Mix
    /** The blend last picked in the Mix sheet (a MixBlend name). */
    val mixBlend = Pref("mixBlend", "BALANCED")
    /** The song ids of the last few mixes, one mix per line, ids comma separated, newest last. */
    val mixRecent = Pref("mixRecent", "")

    // Search
    /** Recent searches, newest first, one per line. */
    val searchHistory = Pref("searchHistory", "")
    /** Do not record searches. */
    val pauseSearchHistory = Pref("pauseSearchHistory", false)

    // Likes
    /** When the phone last read the whole of Liked Music (epoch ms as text). */
    val likesSyncedAt = Pref("likesSyncedAt", "0")

    // Player card
    /**
     * The fourth button on the player card, the one the listener picks (a CardSlot name): Lyrics,
     * UpNext, Shuffle or Repeat. Defaults to Lyrics, the one most people open from the card.
     */
    val cardSlot = Pref("cardSlot", "Lyrics")

    // Updates
    /** The update last put off on Home, see Updater.snooze. */
    val updateSnoozed = Pref("updateSnoozed", "")
}
