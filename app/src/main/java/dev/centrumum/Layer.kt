package dev.centrumum

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.toSize
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * A page above the ones before it, there while [value] isn't null. It grows out of what was tapped if [from] knows that, and shrinks
 * back into it. Otherwise it comes from below if it [rises], or fades in. Swiping back plays the start of the same way out.
 *
 * A leaving page keeps its last [value] and takes no more touches. It must not follow later changes: a mail just marked as spam
 * is no longer a suspect, so the reader could load its pictures.
 */
@Composable
fun <T : Any> Layer(value: T?, onBack: () -> Unit, rises: Boolean = false, from: (T) -> Origin? = { null }, content: @Composable (T) -> Unit) {
    val open = value != null
    // 1 when the page is all there. Already open pages, for example after turning the phone, don't come in again.
    val shown = remember { Animatable(if (open) 1f else 0f) }
    val scope = rememberCoroutineScope()
    // Here even while there is no page, because the last handler wins and that must be the one of the top page.
    PredictiveBackHandler(open) { events ->
        try {
            val before = shown.value
            // Only a part of the way, so it's clear that the page is still open.
            events.collect { shown.snapTo(before * (1f - 0.3f * it.progress)) }
            onBack()
        } catch (e: CancellationException) {
            scope.launch { shown.animateTo(1f, MOVE) }
            throw e
        }
    }
    LaunchedEffect(open) { shown.animateTo(if (open) 1f else 0f, MOVE) }
    val gone by remember { derivedStateOf { shown.value == 0f } }
    if (!open && gone) return
    val last = lastOf(value) ?: return
    val focus = LocalFocusManager.current
    // Closes the keyboard, and nothing more can be typed.
    LaunchedEffect(open) { if (!open) focus.clearFocus() }
    val there by remember { derivedStateOf { shown.value > 0.99f } }
    var settled by remember { mutableStateOf(there) }
    if (there) settled = true

    val origin = from(last)
    val growth = remember(origin) { origin?.let { Growth(it) { shown.value } } }
    val icon = painterResource(R.drawable.ic_edit)
    val colors = MaterialTheme.colorScheme

    // Darkens the pages below, and keeps touches from them until the user goes back.
    Box(Modifier.fillMaxSize().then(if (open) Modifier.ignoreTouches() else Modifier).drawBehind { drawRect(Color.Black, alpha = 0.32f * shown.value.coerceIn(0f, 1f)) })
    Box(
        Modifier.fillMaxSize().graphicsLayer {
            val away = 1f - shown.value
            val round = (away * 4).coerceIn(0f, 1f)
            clip = round > 0f
            if (origin != null) {
                val corner = if (origin.button) 16.dp else 0.dp
                shape = Part(lerp(origin.bounds, size.toRect(), shown.value), lerp(32.dp, corner, away) * round)
                // What moved is not quite the same as in the row, so the last bit fades. The button is drawn below instead.
                if (!origin.button) alpha = (shown.value / 0.06f).coerceIn(0f, 1f)
            } else {
                shape = RoundedCornerShape(32.dp * round)
                if (rises) translationY = away * size.height else {
                    scaleX = 1f - 0.2f * away
                    scaleY = scaleX
                    alpha = (shown.value * 4).coerceIn(0f, 1f)
                }
            }
        }.drawWithContent {
            if (origin == null) return@drawWithContent drawContent()
            val part = lerp(origin.bounds, size.toRect(), shown.value)
            // Moves along, or only the empty end of the page would show at first.
            translate(part.left, part.top) { this@drawWithContent.drawContent() }
            // Looks like the button at first.
            val cover = if (origin.button) (1f - 3 * shown.value).coerceIn(0f, 1f) else 0f
            if (cover == 0f) return@drawWithContent
            drawRect(colors.primaryContainer, alpha = cover)
            val edge = 24.dp.toPx()
            translate(part.center.x - edge / 2, part.center.y - edge / 2) {
                with(icon) { draw(Size(edge, edge), cover, ColorFilter.tint(colors.onPrimaryContainer)) }
            }
        }.then(if (open) Modifier else Modifier.ignoreTouches()),
    ) { CompositionLocalProvider(LocalSettled provides settled, LocalGrowth provides growth) { content(last) } }
}

/** False while the page comes in for the first time. Anything slow waits for it, or the page would stutter. */
val LocalSettled = compositionLocalOf { true }

/** What a page grows out of: a row, or the write [button]. Knows where that is now, or where it was last. */
class Origin(val button: Boolean = false) {
    private val placed = mutableMapOf<String, LayoutCoordinates>()
    private val known = mutableMapOf<String, Rect>()

    val bounds get() = find(WHOLE) ?: Rect.Zero

    /** Where [part] is within the whole. */
    fun offset(part: String) = find(part)?.let { it.topLeft - bounds.topLeft }

    private fun find(part: String): Rect? {
        placed[part]?.takeIf { it.isAttached }?.let { known[part] = Rect(it.positionInRoot(), it.size.toSize()) }
        return known[part]
    }

    /** Marks a [part] that has its own place in the page, see [arrives]. */
    fun mark(part: String = WHOLE) = Modifier.onPlaced { placed[part] = it }

    private companion object {
        const val WHOLE = ""
    }
}

/** How far the page has grown out of [origin], from 0 to 1. */
class Growth(val origin: Origin, val shown: () -> Float)

/** Null in a page that doesn't grow. */
val LocalGrowth = staticCompositionLocalOf<Growth?> { null }

/** Comes from where [part] was marked in the [Origin], where it was [scale] times as large. If it [passes] another part on the way, it hides meanwhile. */
@Composable
fun Modifier.arrives(part: String, scale: Float = 1f, passes: Boolean = false): Modifier {
    val growth = LocalGrowth.current ?: return this
    val own = remember { arrayOfNulls<LayoutCoordinates>(1) }
    return onPlaced { own[0] = it }.graphicsLayer {
        val away = 1f - growth.shown()
        val here = own[0]?.takeIf { it.isAttached && away > 0f }?.positionInRoot() ?: return@graphicsLayer
        val start = growth.origin.offset(part) ?: return@graphicsLayer
        transformOrigin = TransformOrigin(0f, 0f)
        translationX = (start.x - here.x) * away
        translationY = (start.y - here.y) * away
        if (passes) alpha = ((abs(away - 0.6f) - 0.1f) / 0.2f).coerceIn(0f, 1f)
        scaleX = 1f + (scale - 1f) * away
        scaleY = scaleX
    }
}

/** For what the [Origin] doesn't have. */
@Composable
fun Modifier.appears(): Modifier {
    val growth = LocalGrowth.current ?: return this
    return graphicsLayer { alpha = growth.appeared }
}

/** Like [appears], but covers it with the [background], because fading a WebView is slow. */
@Composable
fun Modifier.uncovers(background: Color): Modifier {
    val growth = LocalGrowth.current ?: return this
    return drawWithContent {
        val cover = 1f - growth.appeared
        if (cover < 1f) drawContent()
        if (cover > 0f) drawRect(background, alpha = cover)
    }
}

/** Late, so that what arrives has already passed. Still 1 while swiping back. */
private val Growth.appeared get() = ((shown() - 0.45f) / 0.25f).coerceIn(0f, 1f)

/** Only [bounds] of the page. */
private class Part(val bounds: Rect, val corner: Dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density) =
        Outline.Rounded(RoundRect(bounds, CornerRadius(with(density) { corner.toPx() })))
}

/** Without a bounce, which would show a gap around the page. The threshold is finer than usual, because 1 is the whole screen. */
private val MOVE = spring(stiffness = 400f, visibilityThreshold = 0.0005f)

/** [value], or what it was before it became null. */
@Composable
fun <T : Any> lastOf(value: T?): T? {
    val last = remember { arrayOf<Any?>(null) }
    if (value != null) last[0] = value
    @Suppress("UNCHECKED_CAST")
    return last[0] as T?
}

/** Takes all touches before the content gets them. */
fun Modifier.ignoreTouches() = pointerInput(Unit) {
    awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } }
}
