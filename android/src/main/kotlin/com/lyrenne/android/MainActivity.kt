package com.lyrenne.android

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.webkit.CookieManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import com.lyrenne.android.auth.AccountStore
import com.lyrenne.android.auth.SignInActivity
import com.lyrenne.android.hardware.rememberFoldState
import com.lyrenne.android.playback.PlayerHub
import com.lyrenne.android.screens.SecondScreenActivity
import com.lyrenne.android.screens.SecondScreenPresentation
import com.lyrenne.android.ui.AppShell
import com.lyrenne.android.ui.mix.MixSheet
import com.lyrenne.android.ui.settings.EqualizerScreen
import com.lyrenne.android.ui.theme.LyrenneTheme
import com.lyrenne.android.update.Updater
import com.metrolist.innertube.YouTube
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val signedIn = mutableStateOf(YouTube.cookie != null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        PlayerHub.connect(applicationContext)
        // A queue cut short last time (reboot, killed app) carries on now the app is in front
        com.lyrenne.android.download.Downloads.resume()
        setContent {
            LyrenneTheme {
                val fold by rememberFoldState(this)
                AppShell(
                    fold = fold,
                    signedIn = signedIn.value,
                    onSignIn = { startActivity(Intent(this, SignInActivity::class.java)) },
                    onSignOut = ::signOut,
                    onSecondScreen = ::moveToOtherScreen,
                    equalizer = { onBack -> EqualizerScreen(onBack) },
                    mixSheet = { onDismiss -> MixSheet(onDismiss) },
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // Not onCreate: music keeps the app alive for days, and it would never look again
        Updater.checkInBackground()
    }

    override fun onResume() {
        super.onResume()
        // Coming back from SignInActivity: pick the new session up without a restart
        signedIn.value = YouTube.cookie != null
        // Hearts match YouTube without opening Liked Music first
        lifecycleScope.launch { com.lyrenne.android.library.Likes.refreshIfStale() }
    }

    /**
     * Forget the account on this device: the stored cookie, the live one, and the WebView's own
     * cookie jar, or the next sign-in would silently reuse the old session.
     */
    private fun signOut() {
        AccountStore.save(this, null)
        YouTube.cookie = null
        com.lyrenne.android.auth.Session.reset()
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        signedIn.value = false
    }

    /**
     * Moves Lyrenne to the other screen: the deck opens there as an activity of its own and this
     * one steps back, leaving the main screen to a game. An activity, not an overlay, because a
     * handheld like the AYN Thor attributes sound to the screen an app's activity is on, which is
     * what lets the bottom screen's volume control the music. Falls back to the overlay when the
     * display refuses an activity.
     */
    private fun moveToOtherScreen(displayId: Int) {
        if (SecondScreenActivity.open(this, displayId)) {
            moveTaskToBack(true)
            // Said once per move: the app just left this screen, and where it went is not obvious
            android.widget.Toast.makeText(this, "Lyrenne is on the other screen. Its top-right buttons bring it back here or close it.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val host = if (Build.VERSION.SDK_INT >= 31) applicationContext else this
        SecondScreenPresentation.show(host, displayId)
    }
}
