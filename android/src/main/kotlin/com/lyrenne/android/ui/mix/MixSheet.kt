package com.lyrenne.android.ui.mix

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lyrenne.android.mix.Mix
import com.lyrenne.android.mix.MixBlend
import com.lyrenne.android.mix.MixEntry
import com.lyrenne.android.mix.MixMaker
import com.lyrenne.android.settings.Prefs
import com.lyrenne.android.ui.PlaySource
import com.lyrenne.android.ui.components.Art
import com.lyrenne.android.ui.components.Pill
import com.lyrenne.android.ui.components.Skeleton
import com.lyrenne.android.ui.theme.LyrenneTokens
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** How many of a mix's songs the sheet shows before Play. */
private const val PREVIEW_SONGS = 8

private sealed interface MixUi {
    data object Idle : MixUi
    data object Loading : MixUi
    data class Ready(val mix: Mix) : MixUi
    data class Failed(val message: String, val needsSignIn: Boolean) : MixUi
}

/**
 * Mix: a fresh queue on demand, part songs the listener knows and has not heard lately, part songs
 * they have never played. Pick a blend, make the mix, look at the first songs, play it or ask for
 * another. Shown by whoever owns the entry point; [onDismiss] removes it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MixSheet(onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var blend by remember { mutableStateOf(MixBlend.entries.firstOrNull { it.name == Prefs.mixBlend.value } ?: MixBlend.BALANCED) }
    var ui by remember { mutableStateOf<MixUi>(MixUi.Idle) }
    var job by remember { mutableStateOf<Job?>(null) }

    fun make() {
        job?.cancel()
        ui = MixUi.Loading
        job = scope.launch {
            ui = when (val outcome = MixMaker.make(blend)) {
                is MixMaker.Outcome.Ready -> MixUi.Ready(outcome.mix)
                is MixMaker.Outcome.Failed -> MixUi.Failed(outcome.message, outcome.needsSignIn)
            }
        }
    }

    fun close() {
        scope.launch { sheetState.hide() }.invokeOnCompletion { onDismiss() }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = LyrenneTokens.radiusDock, topEnd = LyrenneTokens.radiusDock),
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = { BottomSheetDefaults.DragHandle(color = MaterialTheme.colorScheme.outlineVariant) },
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding()
                .padding(horizontal = LyrenneTokens.gutter).padding(bottom = 20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.AutoAwesome, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(26.dp))
                Spacer(Modifier.width(10.dp))
                Text("Mix", style = MaterialTheme.typography.headlineLarge)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "A fresh queue of songs you love but have not heard lately, mixed with songs you have never played.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(20.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MixBlend.entries.forEach { b ->
                    Pill(b.label, selected = b == blend) {
                        if (ui == MixUi.Loading || b == blend) return@Pill
                        blend = b
                        Prefs.mixBlend.set(b.name)
                        // A preview built for another blend no longer says what Play would give
                        if (ui is MixUi.Ready) ui = MixUi.Idle
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(blend.hint, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(24.dp))

            when (val state = ui) {
                MixUi.Idle -> GoldButton("Make my mix", Icons.Rounded.AutoAwesome, Modifier.fillMaxWidth().height(56.dp), ::make)
                MixUi.Loading -> Loading()
                is MixUi.Failed -> {
                    Text(
                        state.message,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(LyrenneTokens.radiusCard))
                            .background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp),
                    )
                    Spacer(Modifier.height(16.dp))
                    if (state.needsSignIn) {
                        TextButton(onClick = ::close, modifier = Modifier.align(Alignment.End)) {
                            Text("Close", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        }
                    } else {
                        GoldButton("Try again", Icons.Rounded.Refresh, Modifier.fillMaxWidth().height(56.dp), ::make)
                    }
                }
                is MixUi.Ready -> Preview(
                    mix = state.mix,
                    onPlay = {
                        PlaySource.play(state.mix.tracks, 0, "Mix")
                        close()
                    },
                    onAnother = ::make,
                )
            }
        }
    }
}

@Composable
private fun GoldButton(text: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = modifier,
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
        ),
    ) {
        Icon(icon, null, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun Loading() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(20.dp), color = MaterialTheme.colorScheme.primary, strokeWidth = 2.5.dp)
        Spacer(Modifier.width(12.dp))
        Text("Picking songs", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Spacer(Modifier.height(16.dp))
    repeat(4) {
        Row(Modifier.height(LyrenneTokens.rowHeight), verticalAlignment = Alignment.CenterVertically) {
            Skeleton(Modifier.size(48.dp))
            Spacer(Modifier.width(14.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Skeleton(Modifier.width(180.dp).height(14.dp))
                Skeleton(Modifier.width(110.dp).height(12.dp))
            }
        }
    }
}

@Composable
private fun Preview(mix: Mix, onPlay: () -> Unit, onAnother: () -> Unit) {
    Text(
        "${mix.entries.size} songs, ${mix.newCount} new to you",
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(4.dp))
    mix.entries.take(PREVIEW_SONGS).forEach { MixRow(it) }
    val more = mix.entries.size - PREVIEW_SONGS
    if (more > 0) {
        Text(
            "and $more more",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, start = 62.dp),
        )
    }
    Spacer(Modifier.height(20.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        GoldButton("Play", Icons.Rounded.PlayArrow, Modifier.weight(1f).height(56.dp), onPlay)
        Button(
            onClick = onAnother,
            modifier = Modifier.weight(1f).height(56.dp),
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ),
        ) {
            Icon(Icons.Rounded.Refresh, null, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(8.dp))
            Text("Another", style = MaterialTheme.typography.titleMedium)
        }
    }
}

/** A preview row: the song row's look without the tap, plus the gold "New" label. */
@Composable
private fun MixRow(entry: MixEntry) {
    Row(Modifier.fillMaxWidth().height(LyrenneTokens.rowHeight), verticalAlignment = Alignment.CenterVertically) {
        Art(entry.track.artUrl, Modifier.size(48.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(entry.track.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                entry.track.artist, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (entry.isNew) {
            Spacer(Modifier.width(10.dp))
            Text(
                "New",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
    }
}
