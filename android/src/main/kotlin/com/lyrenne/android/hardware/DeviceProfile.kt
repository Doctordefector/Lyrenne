package com.lyrenne.android.hardware

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * What hardware Lyrenne is running on, and what it can light up. Recomputed whenever a display is
 * added or removed, so plugging a dual-screen add-on in, or a handheld enabling its bottom panel,
 * shows the second-screen option without a restart.
 */
data class DeviceInfo(
    val manufacturer: String,
    val model: String,
    /** Displays other than the one the app opened on, usable for a second Lyrenne surface. */
    val extraDisplays: List<ExtraDisplay>,
    val isNothing: Boolean,
    val isDualScreenHandheld: Boolean,
    /** The display the app opened on, in pixels (0 until known). The Thor's top, a Pocket DS's bottom. */
    val mainWidthPx: Int = 0,
    val mainHeightPx: Int = 0,
) {
    /**
     * Whether the first extra display is smaller than the main one: the Thor's bottom screen under
     * its top one. False on the AYANEO Pocket DS and the Retroid add-on, where the app sits on the
     * small bottom screen and the extra display is the big top one. Pixel area, not inches: panel
     * dpi values on handhelds are often made up, and pixel area orders every known pair correctly.
     */
    val extraIsSmaller: Boolean
        get() = extraDisplays.firstOrNull()?.let { isSmallerThanMain(it) } ?: false

    fun isSmallerThanMain(extra: ExtraDisplay): Boolean =
        mainWidthPx > 0 && mainHeightPx > 0 &&
            extra.widthPx.toLong() * extra.heightPx < mainWidthPx.toLong() * mainHeightPx

    /**
     * AYN applies its own gain to apps on the Thor's bottom screen (Settings.System
     * `secondary_screen_volume_level`) that the volume keys never touch, so the deck there needs a
     * volume control of its own.
     */
    val separateExtraScreenVolume: Boolean get() = model.contains("Thor", ignoreCase = true)

    override fun toString() =
        "$manufacturer $model, ${extraDisplays.size} extra display(s)" +
            (if (isNothing) ", Nothing Glyph" else "") +
            (if (isDualScreenHandheld) ", dual-screen handheld" else "")
}

data class ExtraDisplay(val id: Int, val name: String, val widthPx: Int, val heightPx: Int)

object DeviceProfile {
    private val _current = MutableStateFlow(DeviceInfo("", "", emptyList(), false, false))
    val current: StateFlow<DeviceInfo> = _current.asStateFlow()

    fun init(context: Context) {
        val dm = context.getSystemService(DisplayManager::class.java)
        refresh(dm)
        dm.registerDisplayListener(object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(id: Int) = refresh(dm)
            override fun onDisplayRemoved(id: Int) = refresh(dm)
            override fun onDisplayChanged(id: Int) = refresh(dm)
        }, null)
    }

    private fun refresh(dm: DisplayManager) {
        // Presentation-capable displays only, minus the fakes handhelds carry: the Odin's permanent
        // "HiddenDisplay" and the "WebRTC_ScreenCapture" one Discord adds while screen sharing.
        // Matched by name and flags, never by id (the Thor's bottom screen is 4 today).
        val extras = dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
            .filter {
                it.displayId != Display.DEFAULT_DISPLAY &&
                    it.state != Display.STATE_OFF &&
                    it.flags and Display.FLAG_PRIVATE == 0 &&
                    it.name !in FAKE_DISPLAYS
            }
            .map {
                val mode = it.mode
                ExtraDisplay(it.displayId, it.name, mode.physicalWidth, mode.physicalHeight)
            }
        val manufacturer = Build.MANUFACTURER.orEmpty()
        val model = Build.MODEL.orEmpty()
        val main = dm.getDisplay(Display.DEFAULT_DISPLAY)?.mode
        _current.value = DeviceInfo(
            manufacturer = manufacturer,
            model = model,
            extraDisplays = extras,
            isNothing = manufacturer.equals("Nothing", ignoreCase = true),
            isDualScreenHandheld = isDualScreenModel(model),
            mainWidthPx = main?.physicalWidth ?: 0,
            mainHeightPx = main?.physicalHeight ?: 0,
        )
    }

    /** True for a known dual-screen handheld's model name. Needs no Context, so settings can use it for defaults. */
    fun isDualScreenModel(model: String) = DUAL_SCREEN_MODELS.any { model.contains(it, ignoreCase = true) }

    /** Known dual-screen handhelds. Any device with a second display still gets the feature. */
    private val DUAL_SCREEN_MODELS = listOf("Thor", "Pocket DS", "Pocket Duo", "RG DS")
    private val FAKE_DISPLAYS = setOf("HiddenDisplay", "WebRTC_ScreenCapture")
}
