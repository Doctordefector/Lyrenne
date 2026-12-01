package com.lyrenne.android.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class OtherScreenLabelTest {
    @Test
    fun namesTheScreenNotACast() {
        // AYN Thor: the extra panel is the smaller one, under the main screen
        assertEquals("Bottom screen", otherScreenLabel(extraIsSmaller = true, dualScreenHandheld = true))
        // Pocket DS / Retroid Duo: Lyrenne sits on the small screen, the extra one is above
        assertEquals("Top screen", otherScreenLabel(extraIsSmaller = false, dualScreenHandheld = true))
        // A phone with a wireless display or a monitor attached
        assertEquals("Other screen", otherScreenLabel(extraIsSmaller = false, dualScreenHandheld = false))
    }
}
