package com.lyrenne.android.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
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

    // System surfaces
    /** The sung line as an Android 16 Live Update (lock screen, status bar chip). */
    val liveLyrics = Pref("liveLyrics", false)
    /** The sung line to Lyricon, the LSPosed status-bar lyrics module, on rooted phones. */
    val statusBarLyrics = Pref("statusBarLyrics", false)
}
