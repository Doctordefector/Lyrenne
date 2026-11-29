package com.lyrenne.android.screens.deck

import com.lyrenne.android.hardware.DeviceInfo
import com.lyrenne.android.hardware.ExtraDisplay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenRoleTest {
    @Test
    fun thorBottomScreenGetsTheDeck() {
        // Top 1920x1080 is main, the 1240x1080 bottom panel is the extra display
        assertEquals(ScreenRole.DECK, screenRoleFor(1920, 1080, 1240, 1080))
    }

    @Test
    fun pocketDsAndRetroidTopScreensGetTheStage() {
        // AYANEO Pocket DS: the small bottom screen is main, the big top one is extra
        assertEquals(ScreenRole.STAGE, screenRoleFor(1024, 768, 1920, 1080))
        // Retroid Pocket Duo: 1280x960 bottom is main, 1920x1080 top is extra
        assertEquals(ScreenRole.STAGE, screenRoleFor(1280, 960, 1920, 1080))
    }

    @Test
    fun orientationDoesNotMatter() {
        assertEquals(ScreenRole.DECK, screenRoleFor(1080, 1920, 1240, 1080))
        assertEquals(ScreenRole.STAGE, screenRoleFor(960, 1280, 1080, 1920))
    }

    @Test
    fun matchedOrUnknownPanelsKeepTheDeck() {
        assertEquals(ScreenRole.DECK, screenRoleFor(1920, 1080, 1920, 1080))
        // Barely larger is not a big screen
        assertEquals(ScreenRole.DECK, screenRoleFor(1920, 1080, 1920, 1150))
        assertEquals(ScreenRole.DECK, screenRoleFor(0, 0, 1920, 1080))
        assertEquals(ScreenRole.DECK, screenRoleFor(1920, 1080, 0, 0))
    }

    @Test
    fun deviceInfoSaysWhetherTheExtraDisplayIsSmaller() {
        val thor = DeviceInfo("AYN", "AYN Thor", listOf(ExtraDisplay(4, "Screen-2", 1240, 1080)), false, true, 1920, 1080)
        assertTrue(thor.extraIsSmaller)
        assertTrue(thor.separateExtraScreenVolume)
        val duo = DeviceInfo("Retroid", "Retroid Pocket Duo", listOf(ExtraDisplay(2, "Top", 1920, 1080)), false, true, 1280, 960)
        assertFalse(duo.extraIsSmaller)
        assertFalse(duo.separateExtraScreenVolume)
        val noExtra = DeviceInfo("Google", "Pixel", emptyList(), false, false, 1080, 2400)
        assertFalse(noExtra.extraIsSmaller)
    }

    @Test
    fun knownDualScreenModels() {
        val profile = com.lyrenne.android.hardware.DeviceProfile
        assertTrue(profile.isDualScreenModel("AYN Thor"))
        assertTrue(profile.isDualScreenModel("AYANEO Pocket DS"))
        assertTrue(profile.isDualScreenModel("Retroid Pocket Duo"))
        assertFalse(profile.isDualScreenModel("Pixel 9"))
        assertFalse(profile.isDualScreenModel(""))
    }
}
