package com.lyrenne.android.screens

import android.app.Presentation
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.view.Display
import android.view.WindowManager
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.lyrenne.android.hardware.DeviceProfile
import com.lyrenne.android.screens.deck.DeckPresenter
import com.lyrenne.android.screens.deck.ScreenRole
import com.lyrenne.android.screens.deck.SecondScreenContent
import com.lyrenne.android.screens.deck.screenRoleFor
import com.lyrenne.android.ui.theme.LyrenneTheme
import timber.log.Timber

/**
 * Lyrenne on a handheld's other screen, the game-friendly way. A Presentation window that never
 * takes focus (FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL, the same as Azahar's and melonDS's
 * bottom screens): taps on lyrics and buttons land, but the controller and keys stay with the game
 * on the other screen. The AYN Thor runs with per-display focus, so a normal Activity here would
 * take the gamepad away the moment it was touched.
 *
 * Shows the deck on a smaller extra screen and the Stage on a larger one ([screenRoleFor]).
 * Only one presentation fits a display; when an emulator already owns the bottom screen, [show]
 * returns false and the caller falls back to [SecondScreenActivity].
 */
class SecondScreenPresentation(context: Context, display: Display, private val role: ScreenRole) :
    Presentation(context, display), LifecycleOwner, SavedStateRegistryOwner {

    private val registry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

    override fun onCreate(savedInstanceState: Bundle?) {
        savedState.performRestore(savedInstanceState)
        super.onCreate(savedInstanceState)
        // No FLAG_KEEP_SCREEN_ON: the content keeps the screen on only while music plays, so a
        // deck left up over a paused song lets the panel sleep
        window?.addFlags(
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        )
        val view = ComposeView(context).apply {
            setViewTreeLifecycleOwner(this@SecondScreenPresentation)
            setViewTreeSavedStateRegistryOwner(this@SecondScreenPresentation)
            setContent {
                val actions = com.lyrenne.android.screens.deck.DeckActions(
                    close = { com.lyrenne.android.screens.deck.DeckPresenter.hideManually() },
                    backToMain = {
                        com.lyrenne.android.screens.deck.openMainOnPrimary(context)
                        com.lyrenne.android.screens.deck.DeckPresenter.hideManually()
                    },
                )
                LyrenneTheme {
                    androidx.compose.runtime.CompositionLocalProvider(com.lyrenne.android.screens.deck.LocalDeckActions provides actions) {
                        SecondScreenContent(role, Modifier.fillMaxSize())
                    }
                }
            }
        }
        setContentView(view)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
    }

    override fun onStart() {
        super.onStart()
        registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    override fun onStop() {
        registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        super.onStop()
    }

    override fun dismiss() {
        super.dismiss()
        if (registry.currentState != Lifecycle.State.DESTROYED &&
            registry.currentState != Lifecycle.State.INITIALIZED
        ) registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
    }

    companion object {
        private var current: SecondScreenPresentation? = null

        val isShowing get() = current?.isShowing == true

        /** The display the presentation is up on, or null. Android dismisses it itself when that display is removed. */
        internal val shownOn: Int? get() = current?.takeIf { it.isShowing }?.display?.displayId

        /**
         * The listener's own request (the main screen's button): puts Lyrenne on [displayId]
         * without taking focus. False if the display refused it.
         */
        fun show(context: Context, displayId: Int): Boolean = DeckPresenter.showManually(context, displayId)

        /** The listener closed it: auto-open leaves it closed until something else plays. */
        fun hide() = DeckPresenter.hideManually()

        /** Shows the presentation on [displayId], replacing any other. Never throws. */
        internal fun open(context: Context, displayId: Int): Boolean {
            close()
            val display = context.getSystemService(DisplayManager::class.java).getDisplay(displayId) ?: return false
            return try {
                SecondScreenPresentation(context, display, roleFor(display)).also { it.show(); current = it }
                true
            } catch (e: Exception) {
                // InvalidDisplayException (display taken by another presentation) or BadTokenException
                Timber.w("Presentation on display $displayId refused: ${e.message}")
                false
            }
        }

        internal fun close() {
            val p = current ?: return
            current = null
            try {
                p.dismiss()
            } catch (e: Exception) {
                // Its window can already be gone with a removed display
                Timber.w("Presentation dismiss failed: ${e.message}")
            }
        }

        private fun roleFor(display: Display): ScreenRole {
            val device = DeviceProfile.current.value
            val mode = display.mode
            return screenRoleFor(device.mainWidthPx, device.mainHeightPx, mode.physicalWidth, mode.physicalHeight)
        }
    }
}
