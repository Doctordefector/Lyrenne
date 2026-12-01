package com.lyrenne.android.screens

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import com.lyrenne.android.hardware.DeviceProfile
import com.lyrenne.android.playback.PlayerHub
import com.lyrenne.android.screens.deck.ScreenRole
import com.lyrenne.android.screens.deck.SecondScreenContent
import com.lyrenne.android.screens.deck.screenRoleFor
import com.lyrenne.android.ui.theme.LyrenneTheme
import timber.log.Timber

/**
 * Lyrenne on the other screen. On an AYN Thor that is the 3.9" bottom panel: lyrics and controls
 * live there while a game, a browser or the rest of Lyrenne owns the top screen. Its own task
 * (singleInstance, own affinity), so it stays put when the main activity is closed or the top
 * screen switches apps. Only ever opened from the foreground (the main screen's button); the
 * automatic path uses the presentation alone.
 */
class SecondScreenActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PlayerHub.connect(applicationContext)
        val role = roleOfThisDisplay()
        // Never takes key focus: on a handheld with per-display focus a focusable window here
        // would pull the controller away from the game on the other screen at the first tap.
        // The deck's own Close and Back-to-main buttons replace the Back key it then cannot get.
        window.addFlags(
            android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        )
        val actions = com.lyrenne.android.screens.deck.DeckActions(
            close = { finish() },
            backToMain = { com.lyrenne.android.screens.deck.openMainOnPrimary(this); finish() },
        )
        setContent {
            LyrenneTheme {
                androidx.compose.runtime.CompositionLocalProvider(com.lyrenne.android.screens.deck.LocalDeckActions provides actions) {
                    SecondScreenContent(role, Modifier.fillMaxSize())
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        shownOn = displayIdNow()
    }

    override fun onStop() {
        if (shownOn == displayIdNow()) shownOn = null
        super.onStop()
    }

    @Suppress("DEPRECATION")
    private fun displayIdNow(): Int? = (if (Build.VERSION.SDK_INT >= 30) display else windowManager.defaultDisplay)?.displayId

    private fun roleOfThisDisplay(): ScreenRole {
        @Suppress("DEPRECATION")
        val display = if (Build.VERSION.SDK_INT >= 30) display else windowManager.defaultDisplay
        val mode = display?.mode ?: return ScreenRole.DECK
        val device = DeviceProfile.current.value
        return screenRoleFor(device.mainWidthPx, device.mainHeightPx, mode.physicalWidth, mode.physicalHeight)
    }

    companion object {
        /** The display this activity is visible on, or null. The presenter leaves that screen alone. */
        @Volatile
        var shownOn: Int? = null
            private set

        /** Opens the deck on [displayId]. Returns false when the system refuses that display. */
        fun open(context: Context, displayId: Int): Boolean = try {
            com.lyrenne.android.screens.deck.DeckPresenter.yieldTo(displayId)
            val options = ActivityOptions.makeBasic().setLaunchDisplayId(displayId)
            val intent = Intent(context, SecondScreenActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
            context.startActivity(intent, options.toBundle())
            true
        } catch (e: Exception) {
            Timber.w("Second screen on display $displayId refused: ${e.message}")
            false
        }
    }
}
