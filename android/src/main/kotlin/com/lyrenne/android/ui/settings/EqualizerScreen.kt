package com.lyrenne.android.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.lyrenne.android.audio.Eq
import com.lyrenne.android.audio.EqMath
import com.lyrenne.android.ui.components.Pill
import com.lyrenne.android.ui.components.glass
import com.lyrenne.android.ui.screens.BottomClearance
import com.lyrenne.android.ui.theme.LyrenneTokens
import kotlin.math.roundToInt

/**
 * The equalizer: an on/off switch, preset pills and one slider per band of this device's own
 * equalizer. Everything it changes is applied at once and saved by [Eq].
 */
@Composable
fun EqualizerScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    LaunchedEffect(Unit) { Eq.prepare(context) }
    val s by Eq.state.collectAsState()

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding()
            .padding(bottom = BottomClearance),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = LyrenneTokens.gutter, top = 12.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.padding(end = 4.dp)) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = MaterialTheme.colorScheme.onSurface)
            }
            Text("Equalizer", style = MaterialTheme.typography.headlineLarge)
        }

        when {
            !s.ready -> Unit
            !s.available -> Card {
                Text(
                    "This device does not offer an equalizer, so Lyrenne plays every song just as it comes.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(20.dp),
                )
            }
            else -> Controls(s)
        }
    }
}

@Composable
private fun Controls(s: Eq.State) {
    Card {
        Row(
            Modifier.fillMaxWidth().clickable { Eq.setEnabled(!s.enabled) }
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(if (s.enabled) "On" else "Off", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Shapes the sound of everything Lyrenne plays",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = s.enabled,
                onCheckedChange = { Eq.setEnabled(it) },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                    checkedTrackColor = MaterialTheme.colorScheme.primary,
                    uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    uncheckedBorderColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                ),
            )
        }
    }

    Text(
        "Presets",
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.padding(start = LyrenneTokens.gutter, end = LyrenneTokens.gutter, top = LyrenneTokens.sectionGap, bottom = 12.dp),
    )
    LazyRow(
        contentPadding = PaddingValues(horizontal = LyrenneTokens.gutter),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(s.presetNames) { name ->
            Pill(name, selected = name.equals(s.preset, ignoreCase = true)) { Eq.applyPreset(name) }
        }
    }

    Spacer(Modifier.height(20.dp))
    // Dimmed while off: still adjustable, so a curve can be set up before switching it on
    Card(Modifier.alpha(if (s.enabled) 1f else 0.55f)) {
        val many = s.bandCount > 7
        Row(
            Modifier.fillMaxWidth()
                .then(if (many) Modifier.horizontalScroll(rememberScrollState()) else Modifier)
                .padding(horizontal = 8.dp, vertical = 16.dp),
            horizontalArrangement = if (many) Arrangement.spacedBy(4.dp) else Arrangement.SpaceEvenly,
        ) {
            s.levels.forEachIndexed { i, level ->
                Band(
                    hz = s.centersHz.getOrElse(i) { 0f },
                    level = level,
                    min = s.minLevel,
                    max = s.maxLevel,
                    onChange = { Eq.setBand(i, it) },
                    modifier = if (many) Modifier.width(52.dp) else Modifier.weight(1f),
                )
            }
        }
    }

    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.End) {
        com.lyrenne.android.ui.components.LyrenneButton("Reset", { Eq.reset() }, icon = androidx.compose.material.icons.Icons.Rounded.Refresh, compact = true)
    }
}

/** One band: its gain above, a vertical slider, its frequency under it. */
@Composable
private fun Band(hz: Float, level: Int, min: Int, max: Int, onChange: (Int) -> Unit, modifier: Modifier = Modifier) {
    val label = EqMath.formatHz(hz)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            EqMath.formatDb(level, unit = false),
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            color = if (level != 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
        Spacer(Modifier.height(4.dp))
        Slider(
            value = level.toFloat(),
            onValueChange = { onChange(snap(it)) },
            onValueChangeFinished = { Eq.commit() },
            valueRange = min.toFloat()..max.toFloat().coerceAtLeast(min + 1f),
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            ),
            modifier = Modifier.height(220.dp).width(48.dp).vertical()
                .semantics { contentDescription = "$label, ${EqMath.formatDb(level)}" },
        )
        Spacer(Modifier.height(6.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            textAlign = TextAlign.Center,
        )
    }
}

/** Half a decibel at a time: fine enough to hear, coarse enough to land on round numbers. */
private fun snap(v: Float): Int = (v / 50f).roundToInt() * 50

/**
 * Turns a horizontal slider upright, low at the bottom: it is measured on its side and drawn
 * rotated, and touches are rotated with it.
 */
private fun Modifier.vertical(): Modifier = this
    .graphicsLayer { rotationZ = 270f; transformOrigin = TransformOrigin(0f, 0f) }
    .layout { measurable, constraints ->
        val placeable = measurable.measure(
            Constraints(
                minWidth = constraints.minHeight, maxWidth = constraints.maxHeight,
                minHeight = constraints.minWidth, maxHeight = constraints.maxWidth,
            )
        )
        layout(placeable.height, placeable.width) { placeable.place(-placeable.width, 0) }
    }

/** A Lyrenne card: surfaceContainer, radius 12, inset by the screen gutter, no outline. */
@Composable
private fun Card(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier.padding(horizontal = LyrenneTokens.gutter).fillMaxWidth()
            .clip(RoundedCornerShape(LyrenneTokens.radiusCard))
            .background(MaterialTheme.colorScheme.surfaceContainer.glass()),
    ) { content() }
}
