package com.lyrenne.android.screens.deck

import android.content.Context
import android.os.Build
import com.lyrenne.android.hardware.DeviceProfile
import com.lyrenne.android.hardware.ExtraDisplay
import com.lyrenne.android.playback.PlayerHub
import com.lyrenne.android.screens.SecondScreenPresentation
import com.lyrenne.android.settings.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import timber.log.Timber

/** What [DeckPresenter] should do after something changed. */
internal sealed interface DeckAction {
    data object None : DeckAction
    /** The display the deck is on has gone (removed, or switched off). */
    data object Close : DeckAction
    data class Open(val display: ExtraDisplay) : DeckAction
}

/**
 * The presenter's whole decision, free of Android so it is unit tested.
 *
 * @param wanted the deck should be on the other screen (auto-opened, or opened by the listener)
 * @param showingOn the display the deck is up on now, or null
 * @param preferredName the display it was last on: the Thor's bottom screen can come back with a
 *   new id, so it is found again by name
 * @param refused the display set a show last failed on (an emulator owns that screen); not retried
 *   until the set changes or playback starts again
 * @param activityOn the display [com.lyrenne.android.screens.SecondScreenActivity] is up on, or null
 */
internal fun deckAction(
    wanted: Boolean,
    showingOn: Int?,
    extras: List<ExtraDisplay>,
    preferredName: String?,
    refused: List<ExtraDisplay>?,
    activityOn: Int? = null,
): DeckAction {
    if (showingOn != null) return if (extras.none { it.id == showingOn }) DeckAction.Close else DeckAction.None
    if (!wanted || extras.isEmpty() || extras == refused) return DeckAction.None
    // The deck activity already owns that screen: a presentation over it would be a second deck,
    // and closing the top one would just reveal the other
    val free = extras.filter { it.id != activityOn }
    if (free.isEmpty()) return DeckAction.None
    return DeckAction.Open(free.firstOrNull { it.name == preferredName } ?: free.first())
}

/**
 * Keeps the deck on a handheld's other screen without the activity: started by PlaybackService,
 * so it appears when playback starts even if Lyrenne's main UI was never opened. Opens it when
 * playback starts (when [Prefs.deckAutoOpen] is on), closes it when its display goes away and puts
 * it back when the display returns. Never launches [com.lyrenne.android.screens.SecondScreenActivity]:
 * Android blocks activity starts from the background, and a focusable activity there would take
 * the gamepad anyway. A refused display is logged and left alone.
 *
 * Only on Android 12+, where a Presentation can be built from the application context. Below
 * that it needs an activity's window token, which a service does not have.
 */
object DeckPresenter {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var appContext: Context? = null

    private var wanted = false
    private var preferredName: String? = null
    private var refused: List<ExtraDisplay>? = null
    /** The queue the listener closed the deck on: auto-open stays quiet until something else plays. */
    private var closedOnQueue: List<String>? = null

    private val canPresentFromService get() = Build.VERSION.SDK_INT >= 31

    fun start(context: Context) {
        if (job != null) return
        val app = context.applicationContext
        appContext = app
        PlayerHub.connect(app)
        job = scope.launch {
            launch {
                PlayerHub.state.map { it.isPlaying }.distinctUntilChanged().collect { playing ->
                    if (playing) onPlaybackStarted()
                }
            }
            launch { DeviceProfile.current.collect { sync() } }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        wanted = false
        SecondScreenPresentation.close()
    }

    /** The listener asked for the deck on [displayId] (the main screen's button). False if refused. */
    fun showManually(context: Context, displayId: Int): Boolean {
        closedOnQueue = null
        val ok = SecondScreenPresentation.open(context, displayId)
        wanted = ok
        if (ok) {
            preferredName = DeviceProfile.current.value.extraDisplays.firstOrNull { it.id == displayId }?.name
            refused = null
        }
        return ok
    }

    /**
     * The deck activity is opening on [displayId]: a presentation already there steps aside, so the
     * screen never holds two decks. Not a close by the listener, so auto-open is not silenced.
     */
    fun yieldTo(displayId: Int) {
        if (SecondScreenPresentation.shownOn == displayId) SecondScreenPresentation.close()
    }

    /** The listener closed the deck: it stays closed until they open it or play something else. */
    fun hideManually() {
        wanted = false
        closedOnQueue = PlayerHub.state.value.queue.map { it.id }
        SecondScreenPresentation.close()
    }

    private fun onPlaybackStarted() {
        refused = null
        if (!Prefs.deckAutoOpen.value || !canPresentFromService) return
        val queue = PlayerHub.state.value.queue.map { it.id }
        if (closedOnQueue != null && closedOnQueue == queue) return
        closedOnQueue = null
        wanted = true
        sync()
    }

    private fun sync() {
        val extras = DeviceProfile.current.value.extraDisplays
        val showingOn = SecondScreenPresentation.shownOn
        val activityOn = com.lyrenne.android.screens.SecondScreenActivity.shownOn
        when (val action = deckAction(wanted, showingOn, extras, preferredName, refused, activityOn)) {
            DeckAction.None -> Unit
            DeckAction.Close -> {
                Timber.i("Deck: display $showingOn went away, closing")
                SecondScreenPresentation.close()
                // Straight back on another extra display, if one is still there
                sync()
            }
            is DeckAction.Open -> {
                val context = appContext ?: return
                if (!canPresentFromService) return
                if (SecondScreenPresentation.open(context, action.display.id)) {
                    preferredName = action.display.name
                    refused = null
                } else {
                    refused = extras
                }
            }
        }
    }
}
