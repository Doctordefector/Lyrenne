package com.lyrenne.desktop.integration

import com.lyrenne.desktop.Platform
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import timber.log.Timber

/**
 * Dark or light native title bar on Windows, following the app's theme (issue #24). Windows draws
 * the caption itself and paints it light unless the window opts in through DWM.
 */
internal object WindowsTitleBar {
    private interface Dwm : Library {
        fun DwmSetWindowAttribute(hwnd: Pointer, attribute: Int, value: IntByReference, size: Int): Int
    }

    private interface User32 : Library {
        fun SetWindowPos(hwnd: Pointer, after: Pointer?, x: Int, y: Int, cx: Int, cy: Int, flags: Int): Boolean
    }

    private val dwm by lazy { runCatching { Native.load("dwmapi", Dwm::class.java) }.getOrNull() }
    private val user32 by lazy { runCatching { Native.load("user32", User32::class.java) }.getOrNull() }

    private const val DWMWA_USE_IMMERSIVE_DARK_MODE = 20
    private const val DWMWA_USE_IMMERSIVE_DARK_MODE_OLD = 19 // Windows 10 before 20H1

    /** [window] must be displayable (it has a native handle). */
    fun setDark(window: java.awt.Window, dark: Boolean) {
        if (!Platform.isWindows || !window.isDisplayable) return
        runCatching {
            val dwm = dwm ?: return
            val hwnd = Pointer(Native.getWindowID(window))
            val value = IntByReference(if (dark) 1 else 0)
            if (dwm.DwmSetWindowAttribute(hwnd, DWMWA_USE_IMMERSIVE_DARK_MODE, value, 4) != 0) {
                dwm.DwmSetWindowAttribute(hwnd, DWMWA_USE_IMMERSIVE_DARK_MODE_OLD, value, 4)
            }
            // Repaint the frame now rather than at the next activation.
            // SWP_NOSIZE | SWP_NOMOVE | SWP_NOZORDER | SWP_NOACTIVATE | SWP_FRAMECHANGED
            user32?.SetWindowPos(hwnd, null, 0, 0, 0, 0, 0x1 or 0x2 or 0x4 or 0x10 or 0x20)
        }.onFailure { Timber.w("Could not set the title bar theme: ${it.message}") }
    }
}
