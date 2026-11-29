package com.lyrenne.android.audio

import android.content.Context
import android.media.AudioManager
import android.media.audiofx.Equalizer
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.lyrenne.android.settings.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber

/**
 * The equalizer: Android's own [Equalizer] effect on ExoPlayer's audio session. An effect on our
 * own session needs no permission and touches no other app's sound. Some devices and emulators
 * offer no equalizer at all; then [State.available] is false and playback carries on untouched.
 *
 * The settings live in [Prefs] and are applied whenever the effect is (re)created, so the listener
 * can tune it with nothing playing and it takes effect on the next song.
 */
object Eq {
    data class State(
        /** False until the device's equalizer has been asked what it offers. */
        val ready: Boolean = false,
        /** Whether this device offers an equalizer at all. Meaningful once [ready]. */
        val available: Boolean = false,
        val enabled: Boolean = false,
        /** Each band's centre frequency in Hz, low to high. */
        val centersHz: List<Float> = emptyList(),
        /** The band level range in millibels (commonly -1500..1500). */
        val minLevel: Int = -1500,
        val maxLevel: Int = 1500,
        /** Current band levels in millibels, one per band. */
        val levels: List<Int> = emptyList(),
        /** The device's own preset names, as it reports them. */
        val systemPresets: List<String> = emptyList(),
        /** The preset the levels came from, or "" when tuned by hand. */
        val preset: String = EqMath.FLAT,
    ) {
        val bandCount: Int get() = centersHz.size
        /** What the preset pills show: Flat, Lyrenne's own, then the device's, without repeats. */
        val presetNames: List<String> get() = EqMath.presetNames(systemPresets)
    }

    private val _state = MutableStateFlow(State(enabled = Prefs.eqEnabled.value, preset = Prefs.eqPreset.value))
    val state: StateFlow<State> = _state.asStateFlow()

    private var effect: Equalizer? = null
    private var player: ExoPlayer? = null
    private var sessionId = C.AUDIO_SESSION_ID_UNSET
    /** Each device preset's band levels, read once from the effect. */
    private var systemPresetLevels: Map<String, List<Int>> = emptyMap()

    private val listener = object : Player.Listener {
        override fun onAudioSessionIdChanged(audioSessionId: Int) = bind(audioSessionId)
    }

    /** Follows [exoPlayer]'s audio session from now on. Called once by PlaybackService. */
    @OptIn(UnstableApi::class)
    @Synchronized
    fun attach(exoPlayer: ExoPlayer) {
        player?.removeListener(listener)
        player = exoPlayer
        exoPlayer.addListener(listener)
        bind(exoPlayer.audioSessionId)
    }

    /** Lets go of the effect and the player. Settings stay. Called from PlaybackService.onDestroy. */
    @Synchronized
    fun release() {
        player?.removeListener(listener)
        player = null
        dropEffect()
        sessionId = C.AUDIO_SESSION_ID_UNSET
    }

    /**
     * Learns what the device offers without a player, for the screen opened before playback ever
     * started: a throwaway effect on a fresh session, read and released at once.
     */
    @Synchronized
    fun prepare(context: Context) {
        if (_state.value.ready) return
        try {
            val am = context.getSystemService(AudioManager::class.java) ?: error("no AudioManager")
            val probe = Equalizer(0, am.generateAudioSessionId())
            try { readDevice(probe) } finally { runCatching { probe.release() } }
        } catch (t: Throwable) {
            Timber.w(t, "Equalizer: not offered on this device")
            _state.value = _state.value.copy(ready = true, available = false)
        }
    }

    @Synchronized
    fun setEnabled(on: Boolean) {
        Prefs.eqEnabled.set(on)
        _state.value = _state.value.copy(enabled = on)
        effect?.let { e -> guard { e.enabled = on } }
    }

    /** One band while its slider moves. [commit] saves it once the finger lifts. */
    @Synchronized
    fun setBand(band: Int, level: Int) {
        val s = _state.value
        if (band !in s.levels.indices) return
        val v = EqMath.clamp(level, s.minLevel, s.maxLevel)
        _state.value = s.copy(levels = s.levels.toMutableList().also { it[band] = v }, preset = "")
        effect?.let { e -> guard { e.setBandLevel(band.toShort(), v.toShort()) } }
    }

    @Synchronized
    fun commit() {
        val s = _state.value
        Prefs.eqBands.set(EqMath.encode(s.levels))
        Prefs.eqPreset.set(s.preset)
    }

    /** Flat, one of Lyrenne's presets, or one of the device's, by the name the pills show. */
    @Synchronized
    fun applyPreset(name: String) {
        val s = _state.value
        val levels = presetLevels(name, s) ?: return
        _state.value = s.copy(levels = levels, preset = name)
        pushLevels()
        commit()
    }

    fun reset() = applyPreset(EqMath.FLAT)

    // ------------------------------------------------------------------ internals

    @Synchronized
    private fun bind(id: Int) {
        if (id == sessionId && effect != null) return
        dropEffect()
        sessionId = id
        // Session 0 is the global output mix: deprecated, and not ours to change
        if (id == C.AUDIO_SESSION_ID_UNSET) return
        try {
            val e = Equalizer(0, id)
            effect = e
            readDevice(e)
            pushLevels()
            e.enabled = _state.value.enabled
            Timber.i("Equalizer: ${_state.value.bandCount} bands on session $id, ${if (e.enabled) "on" else "off"}")
        } catch (t: Throwable) {
            Timber.w(t, "Equalizer: unavailable on session $id")
            dropEffect()
            _state.value = _state.value.copy(ready = true, available = false)
        }
    }

    /** Band layout, range and presets from [e], then the saved levels fitted to them. */
    private fun readDevice(e: Equalizer) {
        val bands = e.numberOfBands.toInt()
        val range = e.bandLevelRange
        val min = range.getOrNull(0)?.toInt() ?: -1500
        val max = range.getOrNull(1)?.toInt() ?: 1500
        val centers = (0 until bands).map { e.getCenterFreq(it.toShort()) / 1000f }
        val presets = mutableMapOf<String, List<Int>>()
        // A new effect starts disabled, so trying each preset here is never heard
        for (p in 0 until e.numberOfPresets.toInt()) {
            runCatching {
                val name = e.getPresetName(p.toShort()).trim()
                e.usePreset(p.toShort())
                presets[name] = (0 until bands).map { e.getBandLevel(it.toShort()).toInt() }
            }
        }
        systemPresetLevels = presets
        val base = _state.value.copy(
            ready = true, available = true, centersHz = centers, minLevel = min, maxLevel = max,
            systemPresets = presets.keys.toList(), enabled = Prefs.eqEnabled.value, preset = Prefs.eqPreset.value,
        )
        val saved = EqMath.decode(Prefs.eqBands.value, bands)?.map { EqMath.clamp(it, min, max) }
        val fromPreset = presetLevels(base.preset, base)
        _state.value = when {
            saved != null -> base.copy(levels = saved)
            fromPreset != null -> base.copy(levels = fromPreset)
            // Nothing saved fits this device (first run, or bands from another phone): flat
            else -> base.copy(levels = List(bands) { EqMath.clamp(0, min, max) }, preset = EqMath.FLAT)
        }
    }

    private fun presetLevels(name: String, s: State): List<Int>? {
        if (s.bandCount == 0) return null
        if (name.equals(EqMath.FLAT, ignoreCase = true)) return List(s.bandCount) { EqMath.clamp(0, s.minLevel, s.maxLevel) }
        EqMath.preset(name)?.let { return EqMath.levelsFor(it, s.centersHz, s.minLevel, s.maxLevel) }
        return systemPresetLevels[name]?.takeIf { it.size == s.bandCount }?.map { EqMath.clamp(it, s.minLevel, s.maxLevel) }
    }

    private fun pushLevels() {
        val e = effect ?: return
        _state.value.levels.forEachIndexed { i, v -> guard { e.setBandLevel(i.toShort(), v.toShort()) } }
    }

    private fun dropEffect() {
        effect?.let { runCatching { it.release() } }
        effect = null
    }

    /** An effect call that fails (another app took control, a dead session) must not reach playback. */
    private inline fun guard(block: () -> Unit) {
        try { block() } catch (t: Throwable) { Timber.w(t, "Equalizer: call refused") }
    }
}
