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
) {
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
        _current.value = DeviceInfo(
            manufacturer = manufacturer,
            model = model,
            extraDisplays = extras,
            isNothing = manufacturer.equals("Nothing", ignoreCase = true),
            isDualScreenHandheld = DUAL_SCREEN_MODELS.any { model.contains(it, ignoreCase = true) },
        )
    }

    /** Known dual-screen handhelds. Any device with a second display still gets the feature. */
    private val DUAL_SCREEN_MODELS = listOf("Thor", "Pocket DS", "Pocket Duo", "RG DS")
    private val FAKE_DISPLAYS = setOf("HiddenDisplay", "WebRTC_ScreenCapture")
}
