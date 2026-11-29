package com.lyrenne.android.glyph

import android.content.ComponentName
import android.content.Context
import com.nothing.ketchum.Common
import com.nothing.ketchum.Glyph
import com.nothing.ketchum.GlyphMatrixManager
import timber.log.Timber

/**
 * The one connection to Nothing's matrix service, shared by the light show and the Glyph Toy.
 *
 * `GlyphMatrixManager.getInstance` is a process-wide singleton with a single ServiceConnection and
 * a single callback: a second `init` replaces the first caller's callback and, the connection being
 * already bound, never calls the new one back; the first `unInit` unbinds it for everybody. Both
 * users therefore go through here, counted, and the binding closes with the last of them.
 */
internal object MatrixLink {
    /** Set once the service is connected and the device registered. */
    private var manager: GlyphMatrixManager? = null
    /** The SDK's instance while a binding is open, connected or not. */
    private var bound: GlyphMatrixManager? = null
    private var binding = false
    private var users = 0
    private val waiting = mutableListOf<(GlyphMatrixManager) -> Unit>()

    /** The matrix this phone has, or null: Phone (3) is 23112, Phone (4a) Pro 25111p. */
    val device: String? get() = when {
        Common.is23112() -> Glyph.DEVICE_23112
        Common.is25111p() -> Glyph.DEVICE_25111p
        else -> null
    }

    /** Calls [onReady] once the matrix can be drawn on (at once when it already can). */
    fun acquire(context: Context, onReady: (GlyphMatrixManager) -> Unit) {
        val ready: GlyphMatrixManager?
        synchronized(this) {
            users++
            ready = manager
            if (ready == null) {
                waiting += onReady
                if (!binding) bind(context)
            }
        }
        ready?.let(onReady)
    }

    /** One user is done. The last one turns the matrix off and unbinds. */
    fun release() {
        val last: GlyphMatrixManager?
        synchronized(this) {
            users = (users - 1).coerceAtLeast(0)
            if (users > 0) return
            last = bound
            bound = null
            manager = null
            binding = false
            waiting.clear()
        }
        last?.let { m ->
            runCatching { m.turnOff() }
            runCatching { m.unInit() }
        }
    }

    private fun bind(context: Context) {
        binding = true
        val m = GlyphMatrixManager.getInstance(context.applicationContext)
        bound = m
        m.init(object : GlyphMatrixManager.Callback {
            override fun onServiceConnected(name: ComponentName) {
                val callbacks: List<(GlyphMatrixManager) -> Unit>
                synchronized(this@MatrixLink) {
                    if (!binding) return
                    device?.let { if (!m.register(it)) Timber.w("Glyph matrix: register($it) refused") }
                    manager = m
                    callbacks = waiting.toList()
                    waiting.clear()
                }
                callbacks.forEach { it(m) }
            }

            override fun onServiceDisconnected(name: ComponentName) {
                synchronized(this@MatrixLink) { manager = null }
            }
        })
    }
}
