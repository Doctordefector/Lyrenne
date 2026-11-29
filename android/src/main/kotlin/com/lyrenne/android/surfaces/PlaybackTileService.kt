package com.lyrenne.android.surfaces

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.lyrenne.android.playback.NowPlaying
import com.lyrenne.android.playback.PlayerHub
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** What the tile shows for a player state. */
data class TileModel(val active: Boolean, val subtitle: String?, val stateText: String)

/**
 * The "Lyrenne" Quick Settings tile: tap to play or pause, the song as its subtitle, lit while
 * music plays. With nothing loaded a tap opens the app instead. Long-press opens the app too, via
 * the QS_TILE_PREFERENCES alias on MainActivity in the manifest (without it Android would open the
 * app info page).
 */
class PlaybackTileService : TileService() {
    private var scope: CoroutineScope? = null

    override fun onStartListening() {
        super.onStartListening()
        PlayerHub.connect(applicationContext)
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = s
        s.launch {
            // PlayerHub reports position five times a second; the tile only changes with the song
            // or play state
            PlayerHub.state.map { tileModel(it) }.distinctUntilChanged().collect { render(it) }
        }
    }

    override fun onStopListening() {
        scope?.cancel()
        scope = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        if (PlayerHub.state.value.track == null) {
            if (isLocked) unlockAndRun { openApp() } else openApp()
        } else {
            PlayerHub.togglePlay()
        }
    }

    private fun render(model: TileModel) {
        val tile = qsTile ?: return
        tile.label = "Lyrenne"
        tile.state = if (model.active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = model.subtitle
        if (Build.VERSION.SDK_INT >= 30) tile.stateDescription = model.stateText
        tile.updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openApp() {
        val intent = packageManager.getLaunchIntentForPackage(packageName) ?: return
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

/** Pure: lit while playing, the song's title underneath, and words for TalkBack. */
fun tileModel(now: NowPlaying): TileModel {
    val track = now.track
    return TileModel(
        active = track != null && now.isPlaying,
        subtitle = track?.title,
        stateText = when {
            track == null -> "Nothing playing"
            now.isPlaying -> "Playing"
            else -> "Paused"
        },
    )
}
