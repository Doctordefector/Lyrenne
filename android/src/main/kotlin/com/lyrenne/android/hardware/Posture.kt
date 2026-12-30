package com.lyrenne.android.hardware

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowLayoutInfo
import androidx.window.layout.WindowMetricsCalculator
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * How a foldable is being held, for layouts that use the fold: lyrics above the hinge and controls
 * below in tabletop, two panes either side of it in book. Every other phone is always [Flat].
 */
sealed interface Posture {
    /** Not folded, or not a foldable. */
    data object Flat : Posture

    /**
     * Half open with the hinge across the window, like a laptop on a desk.
     * [hingeTopPx] and [hingeBottomPx] are in window pixels (equal for a fold with no physical
     * gap); [hingeFraction] is the hinge's middle as a fraction of the window height.
     */
    data class Tabletop(val hingeTopPx: Int, val hingeBottomPx: Int, val hingeFraction: Float) : Posture

    /** Half open with the hinge down the window, like a book. Same units, across the width. */
    data class Book(val hingeLeftPx: Int, val hingeRightPx: Int, val hingeFraction: Float) : Posture
}

/** A fold as [postureOf] needs it: Jetpack's FoldingFeature reduced to plain values. */
data class Fold(
    val halfOpened: Boolean,
    /** True when the hinge runs left to right across the window. */
    val horizontal: Boolean,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
)

/** Pure: the posture for the folds Jetpack reports in a window of this size. */
fun postureOf(folds: List<Fold>, windowWidthPx: Int, windowHeightPx: Int): Posture {
    val fold = folds.firstOrNull { it.halfOpened } ?: return Posture.Flat
    return if (fold.horizontal) {
        if (windowHeightPx <= 0) return Posture.Flat
        Posture.Tabletop(fold.top, fold.bottom, ((fold.top + fold.bottom) / 2f / windowHeightPx).coerceIn(0f, 1f))
    } else {
        if (windowWidthPx <= 0) return Posture.Flat
        Posture.Book(fold.left, fold.right, ((fold.left + fold.right) / 2f / windowWidthPx).coerceIn(0f, 1f))
    }
}

/** The window's fold as the layouts use it: how it is held, and where the hinge is even when flat. */
data class FoldState(val posture: Posture = Posture.Flat, val hinge: Fold? = null)

/**
 * Pure: the fold worth laying out around, or an empty state. Only a hinge near the middle counts:
 * one at the edge (split screen) or a third of the way in (a tri-fold) leaves one side too small
 * to hold anything.
 */
fun foldStateOf(folds: List<Fold>, windowWidthPx: Int, windowHeightPx: Int): FoldState {
    val central = folds.filter {
        val size = if (it.horizontal) windowHeightPx else windowWidthPx
        val middle = if (it.horizontal) (it.top + it.bottom) / 2f else (it.left + it.right) / 2f
        size > 0 && middle / size in 0.35f..0.65f
    }
    return FoldState(
        postureOf(central, windowWidthPx, windowHeightPx),
        central.firstOrNull { it.halfOpened } ?: central.firstOrNull(),
    )
}

/** Jetpack's layout info, in the window it was measured for, as plain [Fold]s. */
fun WindowLayoutInfo.folds(): List<Fold> = displayFeatures.filterIsInstance<FoldingFeature>().map {
    Fold(
        halfOpened = it.state == FoldingFeature.State.HALF_OPENED,
        horizontal = it.orientation == FoldingFeature.Orientation.HORIZONTAL,
        left = it.bounds.left,
        top = it.bounds.top,
        right = it.bounds.right,
        bottom = it.bounds.bottom,
    )
}

/**
 * The activity's current [FoldState], following the hinge as the device is folded and unfolded.
 * Collected only while the activity is at least started.
 */
@Composable
fun rememberFoldState(activity: ComponentActivity): State<FoldState> {
    val flow = remember(activity) {
        WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity)
            .map { info ->
                val bounds = WindowMetricsCalculator.getOrCreate().computeCurrentWindowMetrics(activity).bounds
                foldStateOf(info.folds(), bounds.width(), bounds.height())
            }
            .distinctUntilChanged()
    }
    return flow.collectAsStateWithLifecycle(FoldState())
}
