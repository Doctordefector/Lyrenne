package com.lyrenne.desktop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.lyrenne.desktop.playback.DesktopPlayer
import kotlinx.coroutines.launch

/**
 * The right-hand panel's three views. One panel with tabs, where Lyrics and Queue used to be two
 * panels fighting over the same slot with a toggle each.
 */
enum class SidePanelTab(val label: String) { UpNext("Up next"), Lyrics("Lyrics"), History("History") }

/**
 * A button the player dock can carry on its right. Two are pinned there (`dockSlots`); the rest
 * are in the dock's ⋯ menu, where right-clicking a pinned one also lets it be swapped.
 */
enum class DockSlot(val label: String, val icon: ImageVector) {
    Lyrics("Lyrics", PlayerIcons.Lyrics),
    Queue("Queue", PlayerIcons.Queue),
    History("History", Icons.Outlined.History),
    Stage("Stage", Icons.Outlined.Fullscreen);

    /** The panel tab this button opens, or null when it opens something else (Stage). */
    val tab: SidePanelTab?
        get() = when (this) {
            Lyrics -> SidePanelTab.Lyrics
            Queue -> SidePanelTab.UpNext
            History -> SidePanelTab.History
            Stage -> null
        }

    companion object {
        val DEFAULT = listOf(Lyrics, Queue)

        /**
         * The two pinned slots from the stored text. Unknown names and repeats are dropped and the
         * defaults fill any gap, so a hand-edited or stale value still gives two distinct buttons.
         */
        fun parse(stored: String?): List<DockSlot> {
            val picked = stored.orEmpty().split(',').mapNotNull { n -> entries.firstOrNull { it.name == n.trim() } }.distinct().take(2)
            return (picked + DEFAULT.filter { it !in picked } + entries.filter { it !in picked && it !in DEFAULT }).take(2)
        }

        /** Pins [slot] in [position] (0 or 1); if it was already the other one, the two swap. */
        fun pin(current: List<DockSlot>, position: Int, slot: DockSlot): List<DockSlot> {
            val other = 1 - position
            val result = current.toMutableList()
            if (result[other] == slot) result[other] = result[position]
            result[position] = slot
            return result
        }

        fun store(slots: List<DockSlot>) = slots.joinToString(",") { it.name }
    }
}

/** The tab strip across the top of the panel, with a close button at its end. */
@Composable
fun SidePanelTabs(selected: SidePanelTab, onSelect: (SidePanelTab) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        SidePanelTab.entries.forEach { t ->
            val on = t == selected
            Text(
                t.label,
                style = MaterialTheme.typography.labelLarge,
                color = if (on) colors.onPrimaryContainer else colors.onSurfaceVariant,
                modifier = Modifier.clip(CircleShape)
                    .background(if (on) colors.primaryContainer else Color.Transparent)
                    .clickable(role = Role.Tab, onClickLabel = t.label) { onSelect(t) }
                    .padding(horizontal = 14.dp, vertical = 7.dp),
            )
        }
        Spacer(Modifier.weight(1f))
        Tip("Close panel (Esc)") {
            IconButton(onClick = onClose, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Outlined.Close, "Close panel", tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
            }
        }
    }
}

/** What played this session, newest first. Clicking one plays it again on its own. */
@Composable
fun HistoryPanel(player: DesktopPlayer, modifier: Modifier = Modifier) {
    val recent by player.select { it.recentlyPlayed }
    val currentId by player.select { it.currentSong?.id }
    val scope = rememberCoroutineScope()
    if (recent.isEmpty()) {
        Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).padding(24.dp), contentAlignment = Alignment.Center) {
            Text("Songs you play show up here", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    androidx.compose.material3.Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
        ScrollbarLazyColumn(Modifier.fillMaxSize()) {
            itemsIndexed(recent) { _, song ->
                TrackRow(song, player, onClick = { scope.launch { player.playSong(song) } }, isPlaying = song.id == currentId)
            }
        }
    }
}
