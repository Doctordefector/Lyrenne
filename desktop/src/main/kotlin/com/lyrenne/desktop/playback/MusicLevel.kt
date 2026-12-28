package com.lyrenne.desktop.playback

import com.lyrenne.desktop.Platform
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.COM.Unknown
import com.sun.jna.platform.win32.Guid.CLSID
import com.sun.jna.platform.win32.Guid.IID
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.platform.win32.WTypes
import com.sun.jna.ptr.FloatByReference
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import timber.log.Timber
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * How strongly the music is playing right now, 0 to 1, for the glow behind the app.
 *
 * libVLC keeps its audio to itself unless we take over playing it, so on Windows this reads the
 * level meter the volume mixer draws for Lyrenne (`IAudioMeterInformation` of our own session):
 * one number per read, no audio captured, and nothing but Lyrenne in it. Linux and macOS have no
 * equally cheap one; [now] is null there, and the glow breathes slowly on its own instead.
 *
 * Nothing runs unless someone asked within the last second, so a paused, hidden or unfocused
 * Lyrenne costs nothing.
 */
object MusicLevel {
    private const val SAMPLE_MS = 33L
    private const val WANTED_NANOS = 1_000_000_000L
    private const val LOOK_AGAIN_MS = 2_000L

    @Volatile private var wantedUntil = 0L
    @Volatile private var level: Float? = null
    private var reader: Thread? = null
    @Volatile private var broken = false

    /** The level now, or null when it cannot be known. Asking is what keeps it being read. */
    fun now(): Float? {
        if (!Platform.isWindows || broken) return null
        wantedUntil = System.nanoTime() + WANTED_NANOS
        synchronized(this) {
            if (reader == null) reader = thread(isDaemon = true, name = "music-level", priority = Thread.MIN_PRIORITY + 1) { read() }
        }
        return level
    }

    private fun read() {
        var meter: Unknown? = null
        try {
            Ole32.INSTANCE.CoInitializeEx(null, Ole32.COINIT_MULTITHREADED)
            val follower = LevelFollower()
            var lastLook = 0L
            while (true) {
                synchronized(this) {
                    if (System.nanoTime() > wantedUntil) { reader = null; level = null; return }
                }
                if (meter == null && System.currentTimeMillis() - lastLook > LOOK_AGAIN_MS) {
                    lastLook = System.currentTimeMillis()
                    meter = AudioMeters.ownSession()
                }
                val peak = meter?.let { AudioMeters.peak(it) }
                if (peak == null) { meter?.Release(); meter = null; level = null }
                else level = follower.step(peak)
                Thread.sleep(SAMPLE_MS)
            }
        } catch (t: Throwable) {
            // Decoration only: never tried again this run, never in the way of the music
            Timber.w("Music level unavailable: ${t.message}")
            broken = true
            level = null
            synchronized(this) { reader = null }
        } finally {
            runCatching { meter?.Release() }
            runCatching { Ole32.INSTANCE.CoUninitialize() }
        }
    }
}

/**
 * Turns raw peaks into something worth looking at. Modern masters sit near full scale all the time,
 * so a peak on its own is a flat line; this measures it against the song's own recent average and
 * how much it usually swings, which also makes the result the same at any volume setting. Rises
 * quickly and falls slowly, so it swells instead of flickering. Pure; one [step] per ~33 ms.
 */
class LevelFollower {
    private var average = -1f
    private var swing = 0.05f
    private var out = 0f

    fun step(peak: Float): Float {
        val p = peak.coerceIn(0f, 1f)
        val target = if (p < SILENCE) 0f else {
            if (average < 0f) average = p
            average += 0.02f * (p - average)
            swing += 0.02f * (abs(p - average) - swing)
            (0.5f + (p - average) / (4f * swing.coerceAtLeast(average * 0.04f))).coerceIn(0f, 1f)
        }
        out += (if (target > out) 0.45f else 0.10f) * (target - out)
        return out
    }

    private companion object {
        const val SILENCE = 0.002f
    }
}

/** The few Core Audio calls [MusicLevel] needs, by vtable slot. */
private object AudioMeters {
    private val ENUMERATOR = CLSID("{BCDE0395-E52F-467C-8E3D-C4579291692E}")
    private val I_ENUMERATOR = IID("{A95664D2-9614-4F35-A746-DE8DB63617E6}")
    private val I_SESSION_MANAGER = IID("{77AA99A0-1BD6-484F-8BC7-2C654C9A9B6F}")
    private val I_SESSION_CONTROL = IID("{BFB7FF88-7239-4FC9-8FA2-07C950BE9C6D}")
    private val I_METER = IID("{C02216F6-8C67-4B5B-9D00-D008E73E0064}")
    private const val RENDER = 0
    private const val ACTIVE = 1

    private class Com(p: Pointer) : Unknown(p) {
        fun call(slot: Int, vararg args: Any?): Int = _invokeNativeInt(slot, arrayOf(pointer, *args))
        fun get(slot: Int, vararg args: Any?): Com? {
            val out = PointerByReference()
            return if (call(slot, *args, out) >= 0 && out.value != null) Com(out.value) else null
        }
        fun count(slot: Int): Int = IntByReference().let { if (call(slot, it) >= 0) it.value else 0 }
        fun cast(iid: IID): Com? {
            val out = PointerByReference()
            return if (QueryInterface(com.sun.jna.platform.win32.Guid.REFIID(iid), out).toInt() >= 0 && out.value != null) Com(out.value) else null
        }
        inline fun <T> use(block: (Com) -> T): T = try { block(this) } finally { Release() }
    }

    /** The meter of the session this process plays through, on whichever output it plays. The caller releases it. */
    fun ownSession(): Unknown? {
        val out = PointerByReference()
        val hr = Ole32.INSTANCE.CoCreateInstance(ENUMERATOR, null, WTypes.CLSCTX_ALL, I_ENUMERATOR, out)
        if (hr.toInt() < 0) return null
        val pid = ProcessHandle.current().pid().toInt()
        return Com(out.value).use { enumerator ->
            enumerator.get(3, RENDER, ACTIVE)?.use { devices ->
                for (d in 0 until devices.count(3)) devices.get(4, d)?.use { device ->
                    device.get(3, com.sun.jna.platform.win32.Guid.REFIID(I_SESSION_MANAGER), WTypes.CLSCTX_ALL, null)?.use { manager ->
                        manager.get(5)?.use { sessions ->
                            for (s in 0 until sessions.count(3)) sessions.get(4, s)?.use { session ->
                                val own = session.cast(I_SESSION_CONTROL)?.use { c ->
                                    // 0 is "active": a session left from an earlier output reads silence for ever
                                    c.count(14) == pid && c.count(3) == 1
                                } ?: false
                                if (own) session.cast(I_METER)?.let { return it }
                            }
                        }
                    }
                }
                null
            }
        }
    }

    fun peak(meter: Unknown): Float? {
        val v = FloatByReference()
        return if ((meter as Com).call(3, v) >= 0) v.value else null
    }
}
