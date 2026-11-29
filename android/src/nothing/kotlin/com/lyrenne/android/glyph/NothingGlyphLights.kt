package com.lyrenne.android.glyph

import android.content.ComponentName
import android.content.Context
import com.nothing.ketchum.Common
import com.nothing.ketchum.Glyph
import com.nothing.ketchum.GlyphManager
import com.nothing.ketchum.GlyphMatrixManager
import timber.log.Timber

/**
 * Nothing's Glyph Developer Kit behind [GlyphLights]. Strips go through `setFrameColors` (one
 * level per zone, our own frame loop; the SDK's animate/toggle are unreliable), the Phone (3) and
 * (4a) Pro matrix through `setAppMatrixFrame`, which a normal app may use (a Glyph Toy outranks it
 * while the user has one selected). Found by name from [GlyphShow].
 */
class NothingGlyphLights(private val context: Context) : GlyphLights {
    private var strip: GlyphManager? = null
    private var matrix: GlyphMatrixManager? = null
    private var sessionOpen = false
    private var matrixShown = false

    private val stripDevice: Pair<String, Int>? = when {
        Common.is20111() -> Glyph.DEVICE_20111 to 15
        Common.is22111() -> Glyph.DEVICE_22111 to 33
        Common.is23111() -> Glyph.DEVICE_23111 to 26
        Common.is23113() -> Glyph.DEVICE_23113 to 26
        Common.is24111() -> Glyph.DEVICE_24111 to 36
        Common.is25111() -> Glyph.DEVICE_25111 to 6
        Common.is25131() -> Glyph.DEVICE_25131 to 4
        else -> null
    }
    private val matrixDevice: String? = when {
        Common.is23112() -> Glyph.DEVICE_23112
        Common.is25111p() -> Glyph.DEVICE_25111p
        else -> null
    }

    override val stripZones get() = stripDevice?.second ?: 0
    override val matrixSize get() = if (matrixDevice != null) Common.getDeviceMatrixLength() else 0

    override fun connect(onReady: () -> Unit): Boolean {
        if (stripDevice == null && matrixDevice == null) return false
        stripDevice?.let { (device, _) ->
            val gm = GlyphManager.getInstance(context)
            gm.init(object : GlyphManager.Callback {
                override fun onServiceConnected(name: ComponentName) {
                    gm.register(device)
                    strip = gm
                    onReady()
                }
                override fun onServiceDisconnected(name: ComponentName) { strip = null }
            })
        }
        matrixDevice?.let { device ->
            val gmm = GlyphMatrixManager.getInstance(context)
            gmm.init(object : GlyphMatrixManager.Callback {
                override fun onServiceConnected(name: ComponentName) {
                    gmm.register(device)
                    matrix = gmm
                    onReady()
                }
                override fun onServiceDisconnected(name: ComponentName) { matrix = null }
            })
        }
        return true
    }

    override fun showStrip(levels: IntArray) {
        val gm = strip ?: return
        try {
            if (!sessionOpen) { gm.openSession(); sessionOpen = true }
            gm.setFrameColors(levels)
        } catch (e: Exception) {
            Timber.w("Glyph strip: ${e.message}")
            sessionOpen = false
        }
    }

    override fun showMatrix(pixels: IntArray) {
        val gmm = matrix ?: return
        try {
            gmm.setAppMatrixFrame(pixels)
            matrixShown = true
        } catch (e: Exception) {
            Timber.w("Glyph matrix: ${e.message}")
        }
    }

    override fun release() {
        runCatching {
            strip?.turnOff()
            if (sessionOpen) strip?.closeSession()
        }
        sessionOpen = false
        if (matrixShown) runCatching { matrix?.closeAppMatrix() }
        matrixShown = false
    }

    override fun disconnect() {
        runCatching { strip?.unInit() }
        runCatching { matrix?.unInit() }
        strip = null
        matrix = null
    }
}
