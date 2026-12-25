package com.lyrenne.desktop.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowScope
import coil3.compose.AsyncImage
import com.lyrenne.desktop.playback.DesktopPlayer
import com.lyrenne.desktop.ui.stage.StagePalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The window is a little larger than the disc, so its shadow and the hover buttons fit. */
const val FLOATING_PLAYER_WINDOW_DP = 176
private const val DISC_DP = 144

/**
 * The floating mini player, drawn as a record (requested in issue #11, reworked as a vinyl in
 * 2.27): the cover is the centre label and turns while the song plays, the title and artist run
 * round the grooves, and the rim is the progress ring, tinted from the cover.
 *
 * Lives in its own undecorated, always-on-top window that Main.kt shows while the main window
 * is minimized or hidden in the tray. The disc is the drag handle; double-click it to bring
 * Lyrenne back. Hovering reveals the transport buttons, a close button, which hides it until the
 * main window is next restored, and an open button for anyone who does not think to double-click.
 */
@Composable
fun WindowScope.FloatingPlayer(
    player: DesktopPlayer,
    onOpenMain: () -> Unit,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val song by remember(player) { player.state.map { it.currentSong }.distinctUntilChanged() }
        .collectAsState(player.state.value.currentSong)
    val isPlaying by remember(player) { player.state.map { it.isPlaying }.distinctUntilChanged() }
        .collectAsState(player.state.value.isPlaying)
    // Thousandths: smooth enough for the rim's head dot, and still only a few recompositions a
    // second rather than one per position tick.
    val progress by remember(player) {
        player.state.map { s ->
            if (s.duration > 0) ((s.position * 1000) / s.duration).coerceIn(0, 1000).toInt() else 0
        }.distinctUntilChanged()
    }.collectAsState(0)

    val hoverSource = remember { MutableInteractionSource() }
    val hovered by hoverSource.collectIsHoveredAsState()
    val art = song?.thumbnailUrl
    val hues by produceState(emptyList<Color>(), art) { value = art?.let { StagePalette.of(it) }.orEmpty() }

    Box(
        modifier = Modifier.fillMaxSize().hoverable(hoverSource),
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.size(DISC_DP.dp).dragWindowAndDoubleClick(window, onOpenMain)) {
            FloatingDisc(
                title = song?.title.orEmpty(),
                artist = song?.artist.orEmpty(),
                isPlaying = isPlaying,
                loading = player.loading.collectAsState().value,
                progress = progress / 1000f,
                hovered = hovered,
                accent = discAccent(hues.firstOrNull()),
                hues = hues,
                onPrevious = { scope.launch { player.playPrevious() } },
                onPlayPause = { player.togglePlayPause() },
                onNext = { scope.launch { player.playNext() } },
            ) {
                if (art != null) {
                    AsyncImage(
                        model = art,
                        contentDescription = song?.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }

        Tonearm(progress / 1000f, lifted = hovered || song == null, Modifier.fillMaxSize())

        // Corner buttons sit in the window's margin, outside the disc, so they never cover the
        // artwork or steal a drag.
        AnimatedVisibility(
            visible = hovered,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopStart)
        ) {
            SmallRoundButton(onClick = onOpenMain) {
                Icon(Icons.AutoMirrored.Filled.OpenInNew, "Open Lyrenne", modifier = Modifier.size(16.dp))
            }
        }
        AnimatedVisibility(
            visible = hovered,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopEnd)
        ) {
            SmallRoundButton(onClick = onClose) {
                Icon(Icons.Default.Close, "Hide the floating player", modifier = Modifier.size(16.dp))
            }
        }
    }
}

/**
 * The cover's strongest hue, made vivid so it reads on near-black vinyl; the theme's primary for
 * a cover with no real colour (StagePalette's greys and near-greys).
 */
@Composable
internal fun discAccent(hue: Color?): Color {
    val target = vivid(hue) ?: MaterialTheme.colorScheme.primary
    val accent by animateColorAsState(target, tween(600))
    return accent
}

/** Saturation and brightness lifted to at least a floor, or null for a colour too grey to carry it. */
internal fun vivid(c: Color?): Color? {
    if (c == null) return null
    val hsv = FloatArray(3)
    java.awt.Color.RGBtoHSB((c.red * 255).toInt(), (c.green * 255).toInt(), (c.blue * 255).toInt(), hsv)
    if (hsv[1] < 0.22f) return null
    val rgb = java.awt.Color.HSBtoRGB(hsv[0], hsv[1].coerceIn(0.55f, 0.85f), hsv[2].coerceAtLeast(0.88f))
    return Color(rgb)
}

/** One revolution every [SPIN_MS] while playing. Slower than 33 rpm on purpose: it is a hint, not a show. */
private const val SPIN_MS = 12_000f

/** The record itself, stateless so the snapshot test can render it without a player or window. */
@Composable
internal fun FloatingDisc(
    title: String,
    artist: String,
    isPlaying: Boolean,
    progress: Float,
    hovered: Boolean,
    accent: Color,
    hues: List<Color> = emptyList(),
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    spin: Float? = null,
    /** Fixed marquee time for snapshots; null runs the real clock. */
    marqueeAt: Long? = null,
    font: DiscFont = DiscFont.Default,
    /** The next song's stream is on its way: a ring turns in the play button. */
    loading: Boolean = false,
    art: @Composable () -> Unit,
) {
    // The angle lives in a float state read only inside graphicsLayer, so turning the label
    // redraws one layer and recomposes nothing. 30 fps is plenty for something this slow and
    // keeps an always-on-top window cheap on battery.
    val angle = remember { mutableFloatStateOf(spin ?: 0f) }
    LaunchedEffect(isPlaying, spin) {
        if (spin != null || !isPlaying) return@LaunchedEffect
        var last = System.nanoTime()
        while (true) {
            delay(33)
            val now = System.nanoTime()
            angle.floatValue = (angle.floatValue + (now - last) / 1e6f / SPIN_MS * 360f) % 360f
            last = now
        }
    }
    val scrim by animateFloatAsState(if (hovered) 0.6f else 0f)
    // Hovered, the label sinks back so the play button stands on clean black, not on a ring of cover.
    // The cover stays the star when hovered: only a light veil so the glass button reads on any cover.
    val labelDim by animateFloatAsState(if (hovered) 0.12f else if (isPlaying) 0f else 0.25f)
    val labelRim by animateFloatAsState(if (hovered) 0f else 0.55f)
    val onAccent = if (accent.luminance() > 0.45f) Color.Black else Color.White
    val textPaint = remember(font) { CurvedText(font) }
    // Clock for the marquee: ticks only while a title or artist is too long to fit, read only in draw.
    val marqueeMs = remember { mutableLongStateOf(0L) }
    LaunchedEffect(textPaint, spin) {
        if (spin != null) return@LaunchedEffect
        var last = System.nanoTime()
        while (true) {
            if (textPaint.overflowing) {
                delay(33)
                val now = System.nanoTime()
                marqueeMs.longValue += (now - last) / 1_000_000
                last = now
            } else {
                delay(400)
                last = System.nanoTime()
                marqueeMs.longValue = 0L
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .shadow(12.dp, CircleShape)
            .clip(CircleShape)
            .background(VINYL_EDGE),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxSize()) { drawVinyl(accent, hues) }

        // The label: the cover, cut round, turning.
        Box(
            Modifier
                .fillMaxSize(LABEL_FRACTION)
                .graphicsLayer { rotationZ = angle.floatValue }
                .clip(CircleShape)
                .background(Color(0xFF2A2A2E))
                .border(1.5.dp, accent.copy(alpha = labelRim), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Default.MusicNote, null, tint = Color.White.copy(alpha = 0.5f), modifier = Modifier.size(26.dp))
            art()
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = labelDim)))
            // The spindle hole.
            Box(Modifier.size(7.dp).clip(CircleShape).background(VINYL_EDGE).border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape))
        }

        // Darkens the grooves under the hover controls and leaves the cover alone.
        Canvas(Modifier.fillMaxSize()) {
            if (scrim > 0f) drawCircle(
                Brush.radialGradient(
                    0f to Color.Transparent, LABEL_FRACTION to Color.Transparent,
                    LABEL_FRACTION + 0.06f to Color.Black.copy(alpha = scrim), 1f to Color.Black.copy(alpha = scrim * 0.8f),
                    center = center, radius = size.minDimension / 2
                )
            )
        }

        Canvas(Modifier.fillMaxSize()) {
            textPaint.draw(this, title, artist, hovered, marqueeAt ?: marqueeMs.longValue)
            drawRim(accent, progress)
        }

        // Paused and not hovered: the same glass mark, smaller, so a stopped record does not read as a still picture.
        AnimatedVisibility(visible = !isPlaying && !hovered, enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.size(32.dp).glass(hovered = false), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.PlayArrow, null, tint = Color.White, modifier = Modifier.size(20.dp))
            }
        }

        AnimatedVisibility(
            visible = hovered,
            enter = fadeIn() + scaleIn(initialScale = 0.85f),
            exit = fadeOut() + scaleOut(targetScale = 0.85f)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SkipButton(onPrevious) { Icon(Icons.Default.SkipPrevious, "Previous", Modifier.size(22.dp)) }
                Spacer(Modifier.width(10.dp))
                PlayButton(onPlayPause, isPlaying, loading, 44.dp)
                Spacer(Modifier.width(10.dp))
                SkipButton(onNext) { Icon(Icons.Default.SkipNext, "Next", Modifier.size(22.dp)) }
            }
        }
    }
}

private const val LABEL_FRACTION = 0.42f
private val VINYL_EDGE = Color(0xFF060607)
private val VINYL_CENTRE = Color(0xFF18181B)

/**
 * Grooves, a wash of the cover's colours, and two static highlights. The light stays put while
 * the record turns, as it would. A black and white cover gets the accent alone.
 */
private fun DrawScope.drawVinyl(accent: Color, hues: List<Color>) {
    val r = size.minDimension / 2
    drawCircle(Brush.radialGradient(listOf(lerp(VINYL_CENTRE, accent, 0.10f), VINYL_EDGE), center, r))
    // The colour: a ring of the cover's hues swept round the record, strongest by the label.
    val ring = hues.mapNotNull { vivid(it) }.ifEmpty { listOf(accent, lerp(accent, Color.Black, 0.5f)) }.take(3)
    val stops = (ring + ring.first()).map { it.copy(alpha = 0.30f) }
    drawCircle(Brush.sweepGradient(stops, center), r)
    drawCircle(
        Brush.radialGradient(
            0f to Color.Transparent, LABEL_FRACTION to Color.Transparent,
            LABEL_FRACTION + 0.02f to VINYL_EDGE.copy(alpha = 0.15f), 0.82f to VINYL_EDGE.copy(alpha = 0.55f),
            1f to VINYL_EDGE.copy(alpha = 0.85f),
            center = center, radius = r
        ),
        r
    )
    drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = 0.28f), Color.Transparent), center, r * 0.75f))
    val groove = 2.2.dp.toPx()
    var gr = r * (LABEL_FRACTION + 0.04f)
    var i = 0
    while (gr < r - 4.dp.toPx()) {
        drawCircle(Color.White.copy(alpha = if (i % 5 == 0) 0.07f else 0.035f), gr, style = Stroke(0.6f))
        gr += groove; i++
    }
    rotate(-35f) {
        drawCircle(
            Brush.sweepGradient(
                0f to Color.Transparent, 0.10f to Color.White.copy(alpha = 0.12f), 0.20f to Color.Transparent,
                0.50f to Color.Transparent, 0.60f to Color.White.copy(alpha = 0.07f), 0.70f to Color.Transparent,
                1f to Color.Transparent,
                center = center
            ),
            r
        )
    }
}

/** The progress rim: a faint track, the played arc in the accent, and a glowing head. */
private fun DrawScope.drawRim(accent: Color, progress: Float) {
    val stroke = 3.5.dp.toPx()
    val inset = stroke / 2 + 1.dp.toPx()
    val arcSize = Size(size.width - inset * 2, size.height - inset * 2)
    drawArc(Color.White.copy(alpha = 0.09f), 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(stroke))
    if (progress <= 0f) return
    val sweep = 360f * progress
    drawArc(accent, -90f, sweep, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
    val a = (-90f + sweep) * PI.toFloat() / 180f
    val rr = arcSize.width / 2
    val head = Offset(center.x + rr * cos(a), center.y + rr * sin(a))
    drawCircle(accent.copy(alpha = 0.30f), 6.dp.toPx(), head)
    drawCircle(Color.White, 2.dp.toPx(), head)
}

/**
 * Title along the top of the grooves, artist along the bottom, both upright. Compose has no text
 * on a path, so each glyph is placed with Skia's RSXform (rotation + position per glyph).
 *
 * Too long for its arc, a line first shrinks a little, then scrolls along the arc as a marquee
 * (rests at the start for a moment each lap, fades at both ends), so a long title is still read
 * in full rather than cut off.
 */
/**
 * The faces for the disc's curved text. Null faces mean the system UI font. [upperTitle] sets the
 * title in capitals (wrong for a small caps face, which does that itself); [scale] evens out faces
 * that run small or condensed; [tracking] is letter spacing in em.
 */
internal data class DiscFont(
    val title: org.jetbrains.skia.Typeface? = null,
    val artist: org.jetbrains.skia.Typeface? = null,
    val upperTitle: Boolean = true,
    val scale: Float = 1f,
    val tracking: Float = 0.08f,
) {
    companion object {
        val System = DiscFont()

        /**
         * Barlow Condensed (OFL, bundled in resources/fonts with its licence): narrow lettering like
         * the markings on hi-fi gear, the same on every OS, and long titles fit before they scroll.
         * Falls back to the system font if the files cannot be read.
         */
        val Default: DiscFont by lazy {
            fun load(name: String) = runCatching {
                DiscFont::class.java.getResourceAsStream("/fonts/$name")?.use { it.readBytes() }
                    ?.let { org.jetbrains.skia.FontMgr.default.makeFromData(org.jetbrains.skia.Data.makeFromBytes(it)) }
            }.getOrNull()
            val title = load("BarlowCondensed-SemiBold.ttf")
            val artist = load("BarlowCondensed-Regular.ttf")
            if (title == null || artist == null) System
            else DiscFont(title, artist, upperTitle = true, scale = 1.2f, tracking = 0.12f)
        }
    }
}

internal class CurvedText(private val face: DiscFont = DiscFont.System) {
    private val bold = face.title ?: typeface(org.jetbrains.skia.FontStyle.BOLD)
    private val regular = face.artist ?: typeface(org.jetbrains.skia.FontStyle.NORMAL)
    private val paint = org.jetbrains.skia.Paint().apply { isAntiAlias = true }

    /** Set while drawing: whether a line needs the marquee, so the clock only ticks then. */
    @Volatile var overflowing = false
        private set

    /** Skia has no default family of its own on every OS, so name the usual UI fonts. */
    private fun typeface(style: org.jetbrains.skia.FontStyle): org.jetbrains.skia.Typeface? =
        org.jetbrains.skia.FontMgr.default.matchFamiliesStyle(
            arrayOf(".AppleSystemUIFont", "Helvetica Neue", "Segoe UI", "Cantarell", "Noto Sans", "DejaVu Sans", "Arial"),
            style
        ) ?: org.jetbrains.skia.FontMgr.default.legacyMakeTypeface("", style)

    /**
     * A title in a script the UI font lacks (Japanese, Korean...) would draw as empty boxes.
     * Compose's own text falls back per character; here the first missing character picks a
     * font that has it, for the whole line.
     */
    private fun fontFor(text: String, base: org.jetbrains.skia.Typeface?, style: org.jetbrains.skia.FontStyle, size: Float): org.jetbrains.skia.Font {
        val font = org.jetbrains.skia.Font(base, size).apply { isSubpixel = true }
        val glyphs = font.getStringGlyphs(text)
        val missing = text.codePoints().toArray().zip(glyphs.toList()).firstOrNull { it.second.toInt() == 0 }?.first
            ?: return font
        val fallback = org.jetbrains.skia.FontMgr.default.matchFamilyStyleCharacter(null, style, null, missing) ?: return font
        return org.jetbrains.skia.Font(fallback, size).apply { isSubpixel = true }
    }

    fun draw(scope: DrawScope, title: String, artist: String, hovered: Boolean, clockMs: Long) = with(scope) {
        val r = size.minDimension / 2
        // Midway between the label and the rim.
        val mid = r * (LABEL_FRACTION + 1f) / 2f - 1.dp.toPx()
        // At most this much of the circle each, so the two never meet at the sides where the
        // hover buttons are.
        val maxSweep = (130f * PI / 180f).toFloat()
        val t = title.trim().let { if (face.upperTitle) it.uppercase() else it }
        val a = artist.trim()
        var over = false
        drawIntoCanvas { canvas ->
            over = line(canvas.nativeCanvas, t, bold, org.jetbrains.skia.FontStyle.BOLD, 9.5.dp.toPx() * face.scale, mid, true, maxSweep,
                Color.White.copy(alpha = if (hovered) 0.95f else 0.88f), clockMs) or over
            over = line(canvas.nativeCanvas, a, regular, org.jetbrains.skia.FontStyle.NORMAL, 9.dp.toPx() * face.scale, mid, false, maxSweep,
                Color.White.copy(alpha = 0.62f), clockMs) or over
        }
        overflowing = over
    }

    /** Letter spacing in em, for the small caps look of a record label. */
    private val tracking = face.tracking

    /** Draws one line; returns true when it needed the marquee. */
    private fun DrawScope.line(
        canvas: org.jetbrains.skia.Canvas, text: String, face: org.jetbrains.skia.Typeface?,
        style: org.jetbrains.skia.FontStyle, size: Float, mid: Float, top: Boolean, maxSweep: Float,
        color: Color, clockMs: Long,
    ): Boolean {
        if (text.isEmpty()) return false
        // Fit as is, then at 85%, then scroll at 85%.
        for (scale in floatArrayOf(1f, 0.85f)) {
            val font = fontFor(text, face, style, size * scale)
            val run = Run(font, text, mid, top)
            if (run.length / run.radius <= maxSweep) {
                with(run) { drawStatic(canvas, color) }
                return false
            }
            if (scale < 1f) {
                with(run) { drawMarquee(canvas, color, maxSweep * run.radius, clockMs, 18.dp.toPx(), 28.dp.toPx()) }
                return true
            }
        }
        return false
    }

    private inner class Run(val font: org.jetbrains.skia.Font, text: String, mid: Float, val top: Boolean) {
        val glyphs: ShortArray = font.getStringGlyphs(text)
        val widths: FloatArray = font.getWidths(glyphs)
        val spacing = font.size * tracking
        /** Each glyph's left edge along the line. */
        val starts = FloatArray(glyphs.size).also { var x = 0f; for (i in it.indices) { it[i] = x; x += widths[i] + spacing } }
        val length = widths.sum() + spacing * (widths.size - 1).coerceAtLeast(0)
        // Top: glyphs grow outward, so the baseline sits inside the middle line; bottom, the reverse.
        private val capHalf = font.metrics.capHeight / 2f
        val radius = if (top) mid - capHalf else mid + capHalf

        /** The transform that puts glyph [i]'s centre at [along] px from the start of a window [span] px long. */
        fun DrawScope.xform(i: Int, along: Float, span: Float): org.jetbrains.skia.RSXform {
            val w = widths[i]
            val a = along / radius
            val half = span / 2 / radius
            val theta = if (top) -PI.toFloat() / 2 - half + a else PI.toFloat() / 2 + half - a
            val phi = if (top) theta + PI.toFloat() / 2 else theta - PI.toFloat() / 2
            val c = cos(phi); val s = sin(phi)
            val px = center.x + radius * cos(theta)
            val py = center.y + radius * sin(theta)
            return org.jetbrains.skia.RSXform(c, s, px - c * w / 2, py - s * w / 2)
        }

        fun DrawScope.drawStatic(canvas: org.jetbrains.skia.Canvas, color: Color) {
            val xf = Array(glyphs.size) { i -> xform(i, starts[i] + widths[i] / 2, length) }
            paint.color = color.toArgb()
            org.jetbrains.skia.TextBlobBuilder().appendRunRSXform(font, glyphs, xf).build()
                ?.let { canvas.drawTextBlob(it, 0f, 0f, paint) }
        }

        /**
         * Two copies a gap apart slide through a window [window] px long. Glyphs fade over
         * [fade] px at each end, so each one is its own blob with its own alpha.
         */
        fun DrawScope.drawMarquee(canvas: org.jetbrains.skia.Canvas, color: Color, window: Float, clockMs: Long, fade: Float, gap: Float) {
            val lap = length + gap
            val speed = 0.028f * density // px per ms, about 28 dp a second
            val restMs = 1800L
            val lapMs = restMs + (lap / speed).toLong()
            val phase = clockMs % lapMs
            val offset = if (phase < restMs) 0f else (phase - restMs) * speed
            for (copy in 0..1) for (i in glyphs.indices) {
                val centre = starts[i] + widths[i] / 2 + copy * lap - offset
                if (centre < -widths[i] || centre > window + widths[i]) continue
                val edge = minOf(centre, window - centre)
                val alpha = (edge / fade).coerceIn(0f, 1f)
                if (alpha <= 0f) continue
                paint.color = color.copy(alpha = color.alpha * alpha).toArgb()
                org.jetbrains.skia.TextBlobBuilder()
                    .appendRunRSXform(font, shortArrayOf(glyphs[i]), arrayOf(xform(i, centre, window)))
                    .build()?.let { canvas.drawTextBlob(it, 0f, 0f, paint) }
            }
        }
    }
}

/**
 * Drags the window from any press the buttons did not take, and reports two presses in quick
 * succession as a double-click.
 *
 * Both jobs have to live in one handler. Compose's own WindowDraggableArea only starts on an
 * unconsumed press, and a double-click detector consumes every press it sees, so with the two
 * stacked the disc could be double-clicked and never dragged. Here the press is observed after
 * the children have had it, and a press the transport buttons consumed is left to them.
 *
 * The move itself tracks the pointer through AWT rather than Compose, as WindowDraggableArea
 * does: once the window starts moving under the cursor, positions relative to it are useless.
 */
private fun Modifier.dragWindowAndDoubleClick(window: java.awt.Window, onDoubleClick: () -> Unit): Modifier =
    pointerInput(window) {
        var lastPress = 0L
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (down.isConsumed) return@awaitEachGesture
            val now = down.uptimeMillis
            if (now - lastPress < DOUBLE_CLICK_MS) {
                lastPress = 0L
                onDoubleClick()
                return@awaitEachGesture
            }
            lastPress = now

            val pointerStart = java.awt.MouseInfo.getPointerInfo()?.location ?: return@awaitEachGesture
            val windowStart = window.location
            do {
                val event = awaitPointerEvent()
                java.awt.MouseInfo.getPointerInfo()?.location?.let { p ->
                    window.setLocation(windowStart.x + p.x - pointerStart.x, windowStart.y + p.y - pointerStart.y)
                }
            } while (event.changes.any { it.pressed })
        }
    }

private const val DOUBLE_CLICK_MS = 400L

@Composable
private fun SmallRoundButton(onClick: () -> Unit, content: @Composable () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    // 32 dp: the corners of the window outside the disc fit it without touching the circle.
    Box(
        Modifier
            .padding(2.dp)
            .size(30.dp)
            .shadow(6.dp, CircleShape)
            .clip(CircleShape)
            .background(Color(0xFF16161A).copy(alpha = 0.92f))
            .border(1.dp, Color.White.copy(alpha = if (hovered) 0.22f else 0.10f), CircleShape)
            .hoverable(source)
            .clickable(interactionSource = source, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        CompositionLocalProvider(LocalContentColor provides Color.White.copy(alpha = if (hovered) 1f else 0.85f)) { content() }
    }
}

/** Previous and next: the glyph alone, with a faint disc under the pointer. */
@Composable
private fun SkipButton(onClick: () -> Unit, icon: @Composable () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.88f else 1f, tween(100))
    Box(
        Modifier
            .size(36.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(Color.White.copy(alpha = if (hovered) 0.12f else 0f))
            .hoverable(source)
            .clickable(interactionSource = source, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        CompositionLocalProvider(LocalContentColor provides Color.White.copy(alpha = if (hovered) 1f else 0.9f)) { icon() }
    }
}

/**
 * Smoked glass laid on the cover: dark and see-through, a hairline rim lit from above, and a
 * faint sheen on the top half. The cover keeps showing through, so the art stays the point.
 */
private fun Modifier.glass(hovered: Boolean): Modifier = this
    .shadow(8.dp, CircleShape, ambientColor = Color.Black, spotColor = Color.Black)
    .clip(CircleShape)
    .background(Color.Black.copy(alpha = if (hovered) 0.52f else 0.38f))
    .drawWithContent {
        drawCircle(
            Brush.verticalGradient(0f to Color.White.copy(alpha = 0.16f), 0.55f to Color.Transparent, 1f to Color.Transparent)
        )
        drawContent()
        val w = 1.dp.toPx()
        drawCircle(
            Brush.verticalGradient(0f to Color.White.copy(alpha = 0.55f), 0.6f to Color.White.copy(alpha = 0.10f), 1f to Color.White.copy(alpha = 0.18f)),
            radius = size.minDimension / 2 - w / 2, style = Stroke(w)
        )
    }

/** Play/pause: a glass button sitting on the turning cover. */
@Composable
private fun PlayButton(onClick: () -> Unit, isPlaying: Boolean, loading: Boolean, size: androidx.compose.ui.unit.Dp) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.92f else if (hovered) 1.05f else 1f, tween(120))
    Box(
        Modifier
            .size(size)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .glass(hovered)
            .hoverable(source)
            .clickable(interactionSource = source, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
            if (isPlaying) "Pause" else "Play",
            tint = Color.White,
            modifier = Modifier.size(size * 0.55f)
        )
        LoadingRing(loading, size - 4.dp, Color.White)
    }
}

/**
 * A small turntable tonearm, pivoting on the record's rim at the lower right. Its needle rides from
 * the outer groove toward the label as the song plays (the rim ring is the exact progress; this is
 * the feel). [lifted], it swings up and off the grooves to rest at the edge, clear of the hover
 * controls, and its shadow falls further away.
 *
 * Geometry is in units of the disc radius from the disc's centre, so it stays inside the record's
 * footprint (only the rest position reaches a little into the window margin). The needle is where
 * the arm's circle meets the groove for this progress, on the record's right-hand side.
 */
@Composable
internal fun Tonearm(progress: Float, lifted: Boolean, modifier: Modifier = Modifier) {
    val lift by animateFloatAsState(if (lifted) 1f else 0f, tween(450))
    val p by animateFloatAsState(progress.coerceIn(0f, 1f), tween(800))
    Canvas(modifier) {
        val r = DISC_DP.dp.toPx() / 2
        val c = center
        val pivot = Offset(c.x + r * 0.70f, c.y + r * 0.70f)
        val arm = r * 0.62f
        val d = r * (0.88f - 0.36f * p)
        val pc = kotlin.math.hypot(pivot.x - c.x, pivot.y - c.y)
        val base = kotlin.math.atan2(c.y - pivot.y, c.x - pivot.x)
        val spread = kotlin.math.acos(((pc * pc + arm * arm - d * d) / (2 * pc * arm)).coerceIn(-1f, 1f))
        val down = base + spread
        val rest = (-PI / 4).toFloat()
        val angle = down + (rest - down) * lift
        val dir = Offset(cos(angle), sin(angle))
        val normal = Offset(-dir.y, dir.x) // the arm's right-hand side; light comes from the upper left
        val tip = pivot + dir * arm
        val px = 1.dp.toPx()

        // Soft shadow on the record: the same shape, offset, drawn wide and faint, then narrow and darker.
        val drop = Offset(1.5f * px, 2.5f * px) * (1f + 1.2f * lift)
        val shadowA = 0.28f - 0.12f * lift
        for ((w, a) in listOf(7f to 0.25f, 4.5f to 0.5f, 2.5f to 1f)) {
            drawLine(Color.Black.copy(alpha = shadowA * a), pivot + drop, tip + drop, strokeWidth = w * px, cap = StrokeCap.Round)
        }
        val headDir = Offset(cos(angle - 0.5f), sin(angle - 0.5f))
        val hStart = tip - dir * 2.5f * px
        val hEnd = hStart + headDir * 8f * px
        for ((w, a) in listOf(9f to 0.25f, 6f to 0.6f)) {
            drawLine(Color.Black.copy(alpha = shadowA * a), hStart + drop, hEnd + drop, strokeWidth = w * px, cap = StrokeCap.Round)
        }

        // Counterweight: a short gunmetal cylinder behind the pivot.
        val back = pivot - dir * (r * 0.17f)
        drawLine(
            Brush.linearGradient(listOf(Color(0xFF6A6A72), Color(0xFF26262B)), pivot - normal * 3f * px, pivot + normal * 3f * px),
            pivot, back, strokeWidth = 6f * px, cap = StrokeCap.Butt
        )
        drawLine(Color.White.copy(alpha = 0.35f), pivot - normal * 2f * px, back - normal * 2f * px, strokeWidth = 0.8f * px)

        // The arm: a chrome tube. Dark body, a bright edge on the lit side, a dark core on the other.
        val armEnd = tip - dir * 2f * px
        drawLine(Color(0xFF7C7C84), pivot, armEnd, strokeWidth = 2.6f * px, cap = StrokeCap.Round)
        drawLine(Color(0xFFF2F2F5), pivot - normal * 0.6f * px, armEnd - normal * 0.6f * px, strokeWidth = 1.0f * px, cap = StrokeCap.Round)
        drawLine(Color(0xFF3C3C42), pivot + normal * 0.9f * px, armEnd + normal * 0.9f * px, strokeWidth = 0.6f * px, cap = StrokeCap.Round)

        // The headshell: a gunmetal slab angled in, with a lit edge and a tiny finger lift.
        drawLine(
            Brush.linearGradient(listOf(Color(0xFF4A4A51), Color(0xFF141417)), hStart - normal * 2.5f * px, hStart + normal * 2.5f * px),
            hStart, hEnd, strokeWidth = 5f * px, cap = StrokeCap.Round
        )
        drawLine(Color.White.copy(alpha = 0.45f), hStart - normal * 1.8f * px, hEnd - normal * 1.8f * px, strokeWidth = 0.7f * px, cap = StrokeCap.Round)
        val liftTab = hStart + headDir * 3f * px
        drawLine(Color(0xFFB8B8C0), liftTab, liftTab - normal * 4.5f * px, strokeWidth = 1.1f * px, cap = StrokeCap.Round)

        // The pivot: a dark base with a lit rim, and a machined chrome cap.
        val baseR = 6.5f * px
        drawCircle(Color.Black.copy(alpha = 0.35f), baseR + 1.5f * px, pivot + drop * 0.6f)
        drawCircle(Brush.radialGradient(listOf(Color(0xFF3E3E45), Color(0xFF111114)), pivot - Offset(2f * px, 2f * px), baseR * 1.4f), baseR, pivot)
        drawCircle(
            Brush.linearGradient(listOf(Color.White.copy(alpha = 0.5f), Color.Transparent), pivot - Offset(baseR, baseR), pivot + Offset(baseR, baseR)),
            baseR - 0.4f * px, pivot, style = Stroke(0.8f * px)
        )
        val capR = 3.6f * px
        drawCircle(
            Brush.sweepGradient(
                listOf(Color(0xFFF4F4F7), Color(0xFF8A8A92), Color(0xFFE2E2E7), Color(0xFF6E6E76), Color(0xFFF4F4F7)),
                pivot
            ),
            capR, pivot
        )
        drawCircle(Color(0xFF2A2A2F), 1.1f * px, pivot)
    }
}

/**
 * Where to open the floating player: where it was last left if that spot is still on a screen,
 * otherwise the bottom-right corner of the primary screen's usable area, clear of the taskbar.
 *
 * The on-screen check is what stops an unplugged second monitor from stranding the player
 * somewhere it can never be dragged back from. Units are AWT user space, which is what Compose
 * dp map to for window geometry.
 */
fun floatingPlayerLocation(savedX: Int?, savedY: Int?): java.awt.Point {
    val size = FLOATING_PLAYER_WINDOW_DP
    val env = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment()
    if (savedX != null && savedY != null) {
        val centre = java.awt.Point(savedX + size / 2, savedY + size / 2)
        val visible = env.screenDevices.any { it.defaultConfiguration.bounds.contains(centre) }
        if (visible) return java.awt.Point(savedX, savedY)
    }
    val usable = env.maximumWindowBounds
    val margin = 24
    return java.awt.Point(usable.x + usable.width - size - margin, usable.y + usable.height - size - margin)
}
