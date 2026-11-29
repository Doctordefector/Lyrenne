package com.lyrenne.android.screens

import android.app.Presentation
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.view.Display
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.lyrenne.android.ui.DeckPlayer
import com.lyrenne.android.ui.theme.LyrenneTheme
import timber.log.Timber

/**
 * Lyrenne on a handheld's other screen, the game-friendly way. A Presentation window that never
 * takes focus (FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL, the same as Azahar's and melonDS's
 * bottom screens): taps on lyrics and buttons land, but the controller and keys stay with the game
 * on the other screen. The AYN Thor runs with per-display focus, so a normal Activity here would
 * take the gamepad away the moment it was touched.
 *
 * Only one presentation fits a display; when an emulator already owns the bottom screen, [show]
 * returns false and the caller falls back to [SecondScreenActivity].
 */
class SecondScreenPresentation(context: Context, display: Display) :
    Presentation(context, display), LifecycleOwner, SavedStateRegistryOwner {

    private val registry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

    override fun onCreate(savedInstanceState: Bundle?) {
        savedState.performRestore(savedInstanceState)
        super.onCreate(savedInstanceState)
        window?.addFlags(
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        )
        val view = ComposeView(context).apply {
            setViewTreeLifecycleOwner(this@SecondScreenPresentation)
            setViewTreeSavedStateRegistryOwner(this@SecondScreenPresentation)
            setContent {
                LyrenneTheme {
                    DeckPlayer(
                        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
                        lyricsSize = 20.sp,
                    )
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
        registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
    }

    companion object {
        private var current: SecondScreenPresentation? = null

        val isShowing get() = current?.isShowing == true

        /** Puts the deck on [displayId] without taking focus. False if the display refused it. */
        fun show(context: Context, displayId: Int): Boolean {
            hide()
            val display = context.getSystemService(DisplayManager::class.java).getDisplay(displayId) ?: return false
            return try {
                SecondScreenPresentation(context, display).also { it.show(); current = it }
                true
            } catch (e: Exception) {
                // InvalidDisplayException (display taken by another presentation) or BadTokenException
                Timber.w("Presentation on display $displayId refused: ${e.message}")
                false
            }
        }

        fun hide() {
            current?.dismiss()
            current = null
        }
    }
}
