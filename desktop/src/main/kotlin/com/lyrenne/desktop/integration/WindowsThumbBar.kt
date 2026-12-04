package com.lyrenne.desktop.integration

import com.lyrenne.desktop.Platform
import com.lyrenne.desktop.playback.DesktopPlayer
import com.sun.jna.Callback
import com.sun.jna.Function
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.Guid
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.ptr.PointerByReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import timber.log.Timber
import java.awt.Color
import java.awt.RenderingHints
import java.awt.geom.Path2D
import java.awt.image.BufferedImage
import java.util.concurrent.Executors

/**
 * Previous, Play/Pause and Next under the taskbar thumbnail (issue #30), through
 * `ITaskbarList3::ThumbBarAddButtons`. Clicks arrive as WM_COMMAND on the main window, so its
 * window procedure is subclassed to catch them and hands everything else to AWT's.
 *
 * COM runs on one thread of its own (TaskbarList is apartment threaded). Hand-rolled vtable calls,
 * as in [WindowsStartMenuShortcut]: jna-platform has no ITaskbarList3.
 */
internal object WindowsThumbBar {
    private val CLSID_TaskbarList = Guid.CLSID("{56FDF344-FD6D-11d0-958A-006097C9A090}")
    private val IID_ITaskbarList3 = Guid.IID("{EA1AFB91-9E28-4B86-90E9-9E9F8A5EEFAF}")
    private const val HR_INIT = 3
    private const val THUMBBAR_ADD_BUTTONS = 15
    private const val THUMBBAR_UPDATE_BUTTONS = 16

    private const val ID_PREVIOUS = 0
    private const val ID_PLAY_PAUSE = 1
    private const val ID_NEXT = 2

    private const val WM_COMMAND = 0x0111
    private const val THBN_CLICKED = 0x1800
    private const val GWLP_WNDPROC = -4
    private const val SM_CXSMICON = 49

    /** THUMBBUTTON on x64: mask, id, bitmap, pad, HICON at 16, WCHAR[260] at 24, flags at 544. */
    private const val THUMBBUTTON_SIZE = 552L
    private const val THB_ICON_TOOLTIP_FLAGS = 0x2 or 0x4 or 0x8

    fun interface WndProc : Callback {
        fun callback(hwnd: Pointer, msg: Int, wParam: Pointer?, lParam: Pointer?): Pointer?
    }

    private interface User32 : Library {
        fun SetWindowLongPtrW(hwnd: Pointer, index: Int, proc: WndProc): Pointer?
        fun CallWindowProcW(prev: Pointer, hwnd: Pointer, msg: Int, wParam: Pointer?, lParam: Pointer?): Pointer?
        fun RegisterWindowMessageW(name: WString): Int
        fun GetSystemMetrics(index: Int): Int
        fun CreateIconIndirect(info: Pointer): Pointer?
    }

    private interface Gdi32 : Library {
        fun CreateBitmap(width: Int, height: Int, planes: Int, bitsPerPixel: Int, bits: Pointer?): Pointer?
        fun DeleteObject(handle: Pointer): Boolean
    }

    private val user32 by lazy { Native.load("user32", User32::class.java) }
    private val gdi32 by lazy { Native.load("gdi32", Gdi32::class.java) }

    private val comThread = Executors.newSingleThreadExecutor { Thread(it, "lyrenne-thumbbar").apply { isDaemon = true } }
    private var taskbar: Pointer? = null
    private var hwnd: Pointer? = null
    private var playing = false

    // Held for the life of the process: native code calls these, the GC must not take them.
    private var wndProc: WndProc? = null
    private var previousProc: Pointer? = null
    private val icons = HashMap<String, Pointer>()

    fun install(window: java.awt.Window, player: DesktopPlayer) {
        if (!Platform.isWindows || wndProc != null || !window.isDisplayable) return
        try {
            val handle = Pointer(Native.getWindowID(window))
            hwnd = handle
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            // Sent when the taskbar (re)creates our button, Explorer restarting included.
            val buttonCreated = user32.RegisterWindowMessageW(WString("TaskbarButtonCreated"))
            val proc = WndProc { h, msg, wParam, lParam ->
                try {
                    if (msg == buttonCreated) comThread.execute { showButtons() }
                    if (msg == WM_COMMAND) {
                        val w = Pointer.nativeValue(wParam).toInt()
                        if (w ushr 16 == THBN_CLICKED) {
                            when (w and 0xFFFF) {
                                ID_PREVIOUS -> scope.launch { player.playPrevious() }
                                ID_PLAY_PAUSE -> scope.launch(Dispatchers.Main) { player.togglePlayPause() }
                                ID_NEXT -> scope.launch { player.playNext() }
                            }
                            return@WndProc null
                        }
                    }
                } catch (e: Throwable) {
                    Timber.w("Taskbar button: ${e.message}")
                }
                user32.CallWindowProcW(previousProc!!, h, msg, wParam, lParam)
            }
            wndProc = proc
            previousProc = user32.SetWindowLongPtrW(handle, GWLP_WNDPROC, proc)
            if (previousProc == null) {
                Timber.w("Could not hook the window for taskbar buttons")
                wndProc = null
                return
            }
            comThread.execute {
                val hr = Ole32.INSTANCE.CoInitializeEx(null, 0x2).toInt() // apartment threaded
                if (hr < 0) { Timber.w("Taskbar buttons: CoInitializeEx 0x${hr.toString(16)}"); return@execute }
                val out = PointerByReference()
                val created = Ole32.INSTANCE.CoCreateInstance(CLSID_TaskbarList, null, 0x1, IID_ITaskbarList3, out).toInt()
                if (created < 0) { Timber.w("Taskbar buttons: no ITaskbarList3 (0x${created.toString(16)})"); return@execute }
                taskbar = out.value
                call(out.value, HR_INIT)
                showButtons()
            }
            scope.launch {
                player.state.map { it.isPlaying }.distinctUntilChanged().collect { isPlaying ->
                    comThread.execute { playing = isPlaying; updateButtons() }
                }
            }
        } catch (e: Throwable) {
            Timber.w("Taskbar buttons unavailable: ${e.message}")
        }
    }

    /** Adds the buttons, or updates them when the taskbar already has them (adding twice fails). */
    private fun showButtons() {
        val tb = taskbar ?: return
        val hr = call(tb, THUMBBAR_ADD_BUTTONS, hwnd, 3, buttons())
        if (hr < 0) updateButtons() else Timber.i("Taskbar buttons added")
    }

    private fun updateButtons() {
        val tb = taskbar ?: return
        call(tb, THUMBBAR_UPDATE_BUTTONS, hwnd, 3, buttons())
    }

    private fun buttons(): Memory {
        val mem = Memory(THUMBBUTTON_SIZE * 3).apply { clear() }
        listOf(
            Triple(ID_PREVIOUS, "previous", "Previous"),
            Triple(ID_PLAY_PAUSE, if (playing) "pause" else "play", if (playing) "Pause" else "Play"),
            Triple(ID_NEXT, "next", "Next"),
        ).forEachIndexed { i, (id, glyph, tip) ->
            val at = i * THUMBBUTTON_SIZE
            mem.setInt(at, THB_ICON_TOOLTIP_FLAGS)
            mem.setInt(at + 4, id)
            mem.setPointer(at + 16, icon(glyph))
            mem.setWideString(at + 24, tip)
            mem.setInt(at + 544, 0) // THBF_ENABLED
        }
        return mem
    }

    /**
     * A glyph as an HICON, drawn at the small icon size so it is sharp at any scaling.
     * ponytail: colour picked once from the app's light/dark reading; the taskbar's own theme can
     * differ, and switching theme keeps the first colour until restart. Re-key on SystemTheme if asked.
     */
    private fun icon(glyph: String): Pointer? = icons.getOrPut(glyph) {
        val size = user32.GetSystemMetrics(SM_CXSMICON).takeIf { it > 0 } ?: 16
        val dark = com.lyrenne.desktop.ui.theme.SystemTheme.isDark.value
        val image = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        image.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            color = if (dark) Color.WHITE else Color(0x1A1A1A)
            scale(size / 16.0, size / 16.0)
            fun triangle(x1: Double, x2: Double) = fill(Path2D.Double().apply {
                moveTo(x1, 3.0); lineTo(x2, 8.0); lineTo(x1, 13.0); closePath()
            })
            when (glyph) {
                "play" -> triangle(4.5, 13.0)
                "pause" -> { fillRect(4, 3, 3, 10); fillRect(9, 3, 3, 10) }
                "next" -> { triangle(3.0, 11.0); fillRect(11, 3, 2, 10) }
                "previous" -> { triangle(13.0, 5.0); fillRect(3, 3, 2, 10) }
            }
            dispose()
        }
        val pixels = image.getRGB(0, 0, size, size, null, 0, size)
        // ARGB ints laid out little endian are the BGRA bytes Windows wants, top row first.
        val bits = Memory(pixels.size * 4L).apply { write(0, pixels, 0, pixels.size) }
        val color = gdi32.CreateBitmap(size, size, 1, 32, bits)
        val mask = gdi32.CreateBitmap(size, size, 1, 1, Memory(((size + 15) / 16 * 2 * size).toLong()).apply { clear() })
        // ICONINFO: fIcon, xHotspot, yHotspot, pad, hbmMask at 16, hbmColor at 24
        val info = Memory(32).apply { clear(); setInt(0, 1); setPointer(16, mask); setPointer(24, color) }
        val handle = user32.CreateIconIndirect(info)
        color?.let(gdi32::DeleteObject)
        mask?.let(gdi32::DeleteObject)
        handle ?: return null
    }

    private fun call(obj: Pointer, slot: Int, vararg args: Any?): Int {
        val method = Function.getFunction(obj.getPointer(0).getPointer(slot.toLong() * Native.POINTER_SIZE))
        return method.invokeInt(arrayOf(obj, *args))
    }
}
