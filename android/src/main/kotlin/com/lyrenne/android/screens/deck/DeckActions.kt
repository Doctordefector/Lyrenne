package com.lyrenne.android.screens.deck

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.view.Display
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.VerticalAlignTop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.lyrenne.android.MainActivity
import timber.log.Timber

/**
 * What the deck's own buttons do, given by whatever hosts it (the activity or the presentation).
 * The deck never takes key focus, so the handheld's Back button cannot reach it: these buttons
 * are the only way off the other screen, and they are always on screen.
 */
class DeckActions(val close: () -> Unit, val backToMain: () -> Unit)

val LocalDeckActions = staticCompositionLocalOf<DeckActions?> { null }

/** Close and "back to the main screen", in the deck's colours. */
@Composable
internal fun DeckButtons(modifier: Modifier = Modifier) {
    val actions = LocalDeckActions.current ?: return
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = actions.backToMain) {
            Icon(Icons.Rounded.VerticalAlignTop, "Back to the main screen", tint = Color(0xFFECE8E2))
        }
        IconButton(onClick = actions.close) {
            Icon(Icons.Rounded.Close, "Close the deck", tint = Color(0xFFECE8E2))
        }
    }
}

/** Opens Lyrenne's full app on the main display, from either screen. */
fun openMainOnPrimary(context: Context) {
    runCatching {
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY)
        context.startActivity(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            options.toBundle(),
        )
    }.onFailure { Timber.w("Back to main screen: ${it.message}") }
}
