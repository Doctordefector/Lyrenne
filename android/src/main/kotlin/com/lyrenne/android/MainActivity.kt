package com.lyrenne.android

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import com.lyrenne.android.auth.SignInActivity
import com.lyrenne.android.playback.PlayerHub
import com.lyrenne.android.screens.SecondScreenActivity
import com.lyrenne.android.screens.SecondScreenPresentation
import com.lyrenne.android.ui.AppShell
import com.lyrenne.android.ui.theme.LyrenneTheme
import com.metrolist.innertube.YouTube

class MainActivity : ComponentActivity() {
    private val signedIn = mutableStateOf(YouTube.cookie != null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        PlayerHub.connect(applicationContext)
        setContent {
            LyrenneTheme {
                AppShell(
                    signedIn = signedIn.value,
                    onSignIn = { startActivity(Intent(this, SignInActivity::class.java)) },
                    onSecondScreen = ::toggleSecondScreen,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Coming back from SignInActivity: pick the new session up without a restart
        signedIn.value = YouTube.cookie != null
    }

    /**
     * Presentation first: it never takes the gamepad from a game on the other screen. A full
     * Activity only when the display refuses it (an emulator already owns it).
     */
    private fun toggleSecondScreen(displayId: Int) {
        val host = if (Build.VERSION.SDK_INT >= 31) applicationContext else this
        when {
            SecondScreenPresentation.isShowing -> SecondScreenPresentation.hide()
            !SecondScreenPresentation.show(host, displayId) -> SecondScreenActivity.open(this, displayId)
        }
    }
}
