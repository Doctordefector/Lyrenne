package com.lyrenne.android.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.lyrenne.android.playback.NowPlaying
import com.lyrenne.android.playback.PlayerHub
import com.lyrenne.android.ui.components.Art
import com.lyrenne.android.ui.theme.LyrenneTokens
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Whether letting go of a swipe carries it out: past [distance], or flicked the same way faster
 * than [speed]. A flick back the other way takes the swipe back, however far it had gone.
 */
fun swipeCommits(offset: Float, velocity: Float, distance: Float, speed: Float): Boolean {
    val along = if (offset < 0) -velocity else velocity
    return offset != 0f && along > -speed && (kotlin.math.abs(offset) > distance || along > speed)
}

/**
 * The cover, dragged sideways to change songs: left for the next one, right for the one before,
 * each following the finger in from its side. With no song that way the cover only leans.
 */
@Composable
fun SwipeCover(now: NowPlaying, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val latest by rememberUpdatedState(now)
    // A fresh offset per song: the cover that just slid in becomes the resting one in the same frame
    val x = remember(now.queueIndex, now.track?.id) { Animatable(0f) }
    val shape = RoundedCornerShape(LyrenneTokens.radiusCard)
    BoxWithConstraints(modifier) {
        val step = with(LocalDensity.current) { (maxWidth + 28.dp).toPx() }
        val flick = with(LocalDensity.current) { 500.dp.toPx() }
        val drag = rememberDraggableState { d ->
            scope.launch {
                val to = x.value + d
                val open = latest.queue.getOrNull(latest.queueIndex + if (to < 0) 1 else -1) != null
                x.snapTo(if (open) to.coerceIn(-step, step) else x.value + d * 0.2f)
            }
        }
        val gesture = Modifier.draggable(drag, Orientation.Horizontal, onDragStopped = { v ->
            val by = if (x.value < 0) 1 else -1
            val target = latest.queueIndex + by
            if (latest.queue.getOrNull(target) != null && swipeCommits(x.value, v, step * 0.3f, flick)) {
                x.animateTo(-by * step, tween(180))
                PlayerHub.playAt(target)
                // The new song replaces x. If it never comes, do not leave an empty frame behind
                delay(1500)
            }
            x.animateTo(0f)
        })
        val cover = Modifier.fillMaxSize().shadow(24.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
        for (side in intArrayOf(-1, 1)) {
            val url = now.queue.getOrNull(now.queueIndex + side)?.artUrl ?: continue
            // Only while dragged: at rest the neighbours would be peeking past the margins
            Art(url, Modifier.graphicsLayer { translationX = x.value + side * step; alpha = if (x.value * side < 0) 1f else 0f }.then(cover), shape)
        }
        Art(now.track?.artUrl, gesture.graphicsLayer { translationX = x.value }.then(cover), shape)
    }
}

/**
 * Drag the whole player down to leave it. Only a drag that starts with nothing left to
 * scroll counts: one that scrolls the page back up stops at its top and closes nothing.
 */
@Composable
fun Modifier.swipeDownToClose(enabled: Boolean, onClose: () -> Unit): Modifier {
    val scope = rememberCoroutineScope()
    val close by rememberUpdatedState(onClose)
    val far = with(LocalDensity.current) { 120.dp.toPx() }
    val flick = with(LocalDensity.current) { 700.dp.toPx() }
    val sheet = remember(far, flick) {
        object : NestedScrollConnection {
            var y by mutableFloatStateOf(0f)
            var settling: Job? = null
            var scrolled = false // this drag has moved the page, so it is a scroll to its end

            fun drag(dy: Float): Float {
                settling?.cancel()
                val before = y
                y = (y + dy).coerceAtLeast(0f)
                return y - before
            }

            fun release(velocity: Float) {
                if (y == 0f) return
                settling?.cancel()
                settling = scope.launch {
                    if (swipeCommits(y, velocity, far, flick)) {
                        close()
                        // Slides away from here. Back in place for a player reopened before it was gone
                        delay(600)
                    }
                    animate(y, 0f) { v, _ -> y = v }
                }
            }

            override fun onPreScroll(available: Offset, source: NestedScrollSource) =
                if (y > 0f && source == NestedScrollSource.UserInput) Offset(0f, drag(available.y)) else Offset.Zero

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput) return Offset.Zero
                if (consumed.y != 0f) scrolled = true
                return if (available.y > 0f && !scrolled) Offset(0f, drag(available.y)) else Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                scrolled = false
                if (y == 0f) return Velocity.Zero
                release(available.y)
                return available
            }
        }
    }
    if (!enabled) return this
    val corners = RoundedCornerShape(topStart = LyrenneTokens.radiusDock, topEnd = LyrenneTokens.radiusDock)
    // Clipped while it moves: the backdrop's glow is drawn past its own edges
    return graphicsLayer { translationY = sheet.y; shape = corners; clip = sheet.y > 0f }
        .nestedScroll(sheet)
        // The landscape player does not scroll, so there the drag comes straight here
        .draggable(rememberDraggableState { sheet.drag(it) }, Orientation.Vertical, onDragStopped = { sheet.release(it) })
}
