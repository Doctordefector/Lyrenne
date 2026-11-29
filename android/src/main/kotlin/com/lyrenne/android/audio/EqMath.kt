package com.lyrenne.android.audio

import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * A Lyrenne preset as a curve: gain in dB at a few frequencies. Devices differ in how many bands
 * their equalizer has and where they sit (five at 60/230/910/3600/14000 Hz on stock Android, ten
 * on some phones), so a preset is a shape that [EqMath.levelsFor] reads at the device's own
 * centre frequencies rather than a list of band numbers.
 */
data class EqCurvePreset(val name: String, val points: List<Pair<Float, Float>>)

/** The equalizer's pure arithmetic, kept free of Android so it is unit tested. */
object EqMath {
    const val FLAT = "Flat"

    /** Lyrenne's own presets. Gentle on purpose: there is no preamp, so big boosts would clip. */
    val presets = listOf(
        EqCurvePreset("Bass boost", listOf(40f to 6f, 100f to 5f, 250f to 2f, 600f to 0f, 16000f to 0f)),
        EqCurvePreset("Vocal", listOf(60f to -2f, 250f to -1f, 1000f to 2f, 3000f to 3f, 6000f to 1.5f, 14000f to -1f)),
        EqCurvePreset("Treble", listOf(60f to 0f, 1000f to 0f, 3500f to 2f, 8000f to 4f, 14000f to 5f)),
        // Quieter rooms, thin walls: tame the thump that carries through floors and the hiss that
        // tires the ears, and lift the middle a little so voices stay clear at low volume
        EqCurvePreset("Late night quiet", listOf(40f to -6f, 120f to -4f, 400f to 0f, 1500f to 1.5f, 5000f to 0f, 12000f to -3f)),
    )

    fun preset(name: String): EqCurvePreset? = presets.firstOrNull { it.name.equals(name, ignoreCase = true) }

    /**
     * The pills, in order: Flat, Lyrenne's own, then the device's. A device preset whose name
     * repeats one already listed (most devices ship a "Flat" of their own) is left out.
     */
    fun presetNames(system: List<String>): List<String> {
        val names = mutableListOf(FLAT)
        presets.forEach { names += it.name }
        system.forEach { s -> if (s.isNotBlank() && names.none { it.equals(s.trim(), ignoreCase = true) }) names += s.trim() }
        return names
    }

    /** Band levels as stored in Prefs: millibels, comma separated. */
    fun encode(levels: List<Int>): String = levels.joinToString(",")

    /**
     * Levels back from [encode]. Null when the text is unreadable or was saved on a device with a
     * different band count, so the caller can fall back to the preset or to flat.
     */
    fun decode(text: String, bandCount: Int): List<Int>? {
        if (text.isBlank() || bandCount <= 0) return null
        val parts = text.split(",").map { it.trim().toIntOrNull() ?: return null }
        return parts.takeIf { it.size == bandCount }
    }

    fun clamp(level: Int, min: Int, max: Int): Int = if (min > max) level else level.coerceIn(min, max)

    /**
     * The curve's gain in dB at [hz]: straight lines between points on a log frequency axis (how
     * ears hear pitch), flat beyond the first and last point.
     */
    fun gainAt(points: List<Pair<Float, Float>>, hz: Float): Float {
        if (points.isEmpty()) return 0f
        val sorted = points.sortedBy { it.first }
        if (hz <= sorted.first().first) return sorted.first().second
        if (hz >= sorted.last().first) return sorted.last().second
        val i = sorted.indexOfLast { it.first <= hz }
        val (f0, g0) = sorted[i]
        val (f1, g1) = sorted[i + 1]
        val t = (ln(hz) - ln(f0)) / (ln(f1) - ln(f0))
        return g0 + (g1 - g0) * t
    }

    /** The preset's band levels in millibels for a device with these centres and this range. */
    fun levelsFor(preset: EqCurvePreset, centersHz: List<Float>, min: Int, max: Int): List<Int> =
        centersHz.map { clamp((gainAt(preset.points, it) * 100f).roundToInt(), min, max) }

    /** "+3.5 dB", "0 dB", "-12 dB" for a level in millibels, or without " dB". No trailing ".0". */
    fun formatDb(millibels: Int, unit: Boolean = true): String {
        val tenths = (millibels / 10.0).roundToInt()
        val whole = tenths / 10
        val frac = kotlin.math.abs(tenths % 10)
        val sign = if (tenths > 0) "+" else if (tenths < 0) "-" else ""
        val body = if (frac == 0) "${kotlin.math.abs(whole)}" else "${kotlin.math.abs(whole)}.$frac"
        return if (unit) "$sign$body dB" else "$sign$body"
    }

    /** "60 Hz", "230 Hz", "3.6 kHz", "14 kHz" for a centre frequency. */
    fun formatHz(hz: Float): String {
        if (hz < 1000f) return "${hz.roundToInt()} Hz"
        val k = (hz / 100f).roundToInt() / 10f
        return if (k % 1f == 0f) "${k.toInt()} kHz" else "$k kHz"
    }
}
