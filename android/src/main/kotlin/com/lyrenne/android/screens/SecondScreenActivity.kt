package com.lyrenne.android.screens

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.sp
import com.lyrenne.android.playback.PlayerHub
import com.lyrenne.android.ui.DeckPlayer
import com.lyrenne.android.ui.theme.LyrenneTheme
import timber.log.Timber

/**
 * Lyrenne on the other screen. On an AYN Thor that is the 3.9" bottom panel: lyrics and controls
 * live there while a game, a browser or the rest of Lyrenne owns the top screen. Its own task
 * (singleInstance, own affinity), so it stays put when the main activity is closed or the top
 * screen switches apps.
 */
class SecondScreenActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PlayerHub.connect(applicationContext)
        setContent {
            LyrenneTheme {
                DeckPlayer(
                    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
                    lyricsSize = 20.sp,
                )
            }
        }
    }

    companion object {
        /** Opens the deck on [displayId]. Returns false when the system refuses that display. */
        fun open(context: Context, displayId: Int): Boolean = try {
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
