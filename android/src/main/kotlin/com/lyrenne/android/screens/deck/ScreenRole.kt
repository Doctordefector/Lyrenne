package com.lyrenne.android.screens.deck

/** What Lyrenne puts on a handheld's extra display. */
enum class ScreenRole {
    /** Touch controls for a small screen held under a game: the AYN Thor's bottom panel. */
    DECK,

    /**
     * A big look-at-it view for a large extra screen: the top panel of an AYANEO Pocket DS, a
     * Retroid Pocket Duo or the Retroid dual-screen add-on, which make the small bottom screen the
     * main display, so Lyrenne itself sits below and the extra display is the one above.
     */
    STAGE,
}

/**
 * Picks the role for an extra display from both panels' pixel sizes (orientation does not matter).
 * Pixel area, not inches: handheld panels report made-up dpi, and area orders every known pair
 * correctly (Thor 1920x1080 over 1240x1080, Pocket DS 1024x768 under 1920x1080, Duo 1280x960 under
 * 1920x1080). The extra display only becomes a Stage when clearly larger, so two matched panels,
 * or an unknown main display, keep the deck, which is the one with controls.
 */
fun screenRoleFor(mainWidthPx: Int, mainHeightPx: Int, extraWidthPx: Int, extraHeightPx: Int): ScreenRole {
    if (mainWidthPx <= 0 || mainHeightPx <= 0 || extraWidthPx <= 0 || extraHeightPx <= 0) return ScreenRole.DECK
    val main = mainWidthPx.toLong() * mainHeightPx
    val extra = extraWidthPx.toLong() * extraHeightPx
    return if (extra > main * STAGE_AREA_RATIO) ScreenRole.STAGE else ScreenRole.DECK
}

private const val STAGE_AREA_RATIO = 1.1
