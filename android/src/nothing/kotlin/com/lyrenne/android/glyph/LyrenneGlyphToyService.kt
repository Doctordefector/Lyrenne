package com.lyrenne.android.glyph

import android.app.Service
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Messenger
import com.nothing.ketchum.Common
import com.nothing.ketchum.GlyphException
import com.nothing.ketchum.GlyphMatrixManager
import com.nothing.ketchum.GlyphToy
import timber.log.Timber

/**
 * "Lyrenne" in the Glyph Button toy carousel (Phone (3), Phone (4a) Pro). Nothing's Glyph service
 * binds this while the toy is selected and unbinds when it is not; button and always-on events
 * arrive as [GlyphToy.MSG_GLYPH_TOY] messages on the Messenger returned from [onBind].
 *
 * Only the SDK plumbing lives here. What is drawn is [GlyphToyController], in the main source set.
 * Declared in src/nothing/AndroidManifest.xml, merged only when the SDK AAR is present.
 */
class LyrenneGlyphToyService : Service() {
    private var toy: GlyphToyController? = null
    private var matrix: GlyphMatrixManager? = null
    private var acquired = false

    private val messenger = Messenger(Handler(Looper.getMainLooper()) { msg ->
        if (msg.what == GlyphToy.MSG_GLYPH_TOY) {
            when (msg.data?.getString(GlyphToy.MSG_GLYPH_TOY_DATA)) {
                GlyphToy.EVENT_CHANGE -> toy?.onLongPress()
                GlyphToy.EVENT_AOD -> toy?.onAod()
                GlyphToy.EVENT_ACTION_DOWN -> toy?.onPress()
                else -> Unit
            }
            true
        } else {
            false
        }
    })

    override fun onBind(intent: Intent?): IBinder {
        if (!acquired && MatrixLink.device != null) {
            acquired = true
            MatrixLink.acquire(this) { m ->
                // Called on the main thread once the matrix service is connected
                if (!acquired) return@acquire
                matrix = m
                toy = GlyphToyController(applicationContext, Common.getDeviceMatrixLength(), ::draw).also { it.start() }
            }
        }
        return messenger.binder
    }

    override fun onUnbind(intent: Intent?): Boolean {
        stopToy()
        return false
    }

    override fun onDestroy() {
        stopToy()
        super.onDestroy()
    }

    private fun stopToy() {
        toy?.stop()
        toy = null
        matrix = null
        if (acquired) MatrixLink.release()
        acquired = false
    }

    /** A toy draws with setMatrixFrame; setAppMatrixFrame is for apps outside the toy carousel. */
    private fun draw(frame: IntArray) {
        val m = matrix ?: return
        try {
            m.setMatrixFrame(frame)
        } catch (e: GlyphException) {
            Timber.w("Glyph toy: ${e.message}")
        }
    }
}
