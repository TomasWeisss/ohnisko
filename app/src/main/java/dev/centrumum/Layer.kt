package dev.centrumum

import androidx.activity.BackEventCompat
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * A page above the ones before it, there while [value] isn't null. It comes in from the right, or from below if it [rises],
 * and leaves the same way, also when the user swipes back. If there is a [button] it grows out of that instead, and shrinks back into it.
 *
 * A leaving page keeps its last [value] and takes no more touches. It must not follow later changes: a mail just marked as spam
 * is no longer a suspect, so the reader could load its pictures.
 */
@Composable
fun <T : Any> Layer(value: T?, onBack: () -> Unit, rises: Boolean = false, button: (T) -> Rect? = { null }, content: @Composable (T) -> Unit) {
    val open = value != null
    // 1 when the page is all there. Already open pages, for example after turning the phone, don't come in again.
    val shown = remember { Animatable(if (open) 1f else 0f) }
    val pull = remember { Animatable(0f) }
    // How far the finger went up or down, as a part of the page.
    var lift by remember { mutableFloatStateOf(0f) }
    var edge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }
    val scope = rememberCoroutineScope()
    // Here even while there is no page, because the last handler wins and that must be the one of the top page.
    PredictiveBackHandler(open) { events ->
        try {
            var start = Float.NaN
            events.collect {
                if (start.isNaN()) start = it.touchY
                edge = it.swipeEdge
                lift = it.touchY - start
                pull.snapTo(it.progress)
            }
            onBack()
        } catch (e: CancellationException) {
            scope.launch { pull.animateTo(0f, SLIDE) }
            throw e
        }
    }
    LaunchedEffect(open) {
        if (open) {
            // It may have been on its way out.
            launch { pull.animateTo(0f, SLIDE) }
            shown.animateTo(1f, SLIDE)
        } else {
            shown.animateTo(0f, SLIDE)
            pull.snapTo(0f)
        }
    }
    val gone by remember { derivedStateOf { shown.value == 0f } }
    if (!open && gone) return
    val last = lastOf(value) ?: return
    val focus = LocalFocusManager.current
    // Closes the keyboard, and nothing more can be typed.
    LaunchedEffect(open) { if (!open) focus.clearFocus() }
    val there by remember { derivedStateOf { shown.value > 0.99f } }
    var settled by remember { mutableStateOf(there) }
    if (there) settled = true

    val from = button(last)
    val icon = painterResource(R.drawable.ic_edit)
    val colors = MaterialTheme.colorScheme

    // Darkens the pages below, and keeps touches from them until the user goes back.
    Box(Modifier.fillMaxSize().then(if (open) Modifier.ignoreTouches() else Modifier).drawBehind { drawRect(Color.Black, alpha = 0.32f * shown.value.coerceIn(0f, 1f)) })
    Box(
        Modifier.fillMaxSize().graphicsLayer {
            val away = 1f - shown.value
            // Back at the button the page must fit it exactly.
            val pulled = if (from == null) pull.value else pull.value * shown.value
            val scale = 1f - 0.1f * pulled
            scaleX = scale
            scaleY = scale
            // The page may move until it is this close to the edge.
            val gap = 8.dp.toPx()
            val aside = (size.width / 20 - gap).coerceAtLeast(0f) * pulled * if (edge == BackEventCompat.EDGE_LEFT) 1 else -1
            val along = (size.height / 20 - gap).coerceAtLeast(0f) * pulled * (lift / size.height).coerceIn(-1f, 1f)
            translationX = aside + if (rises || from != null) 0f else away * size.width
            translationY = along + if (rises && from == null) away * size.height else 0f
            val round = maxOf(pulled, away * 4).coerceIn(0f, 1f)
            // A button has smaller corners than a page.
            shape = if (from == null) RoundedCornerShape(32.dp * round) else Part(lerp(from, size.toRect(), shown.value), (32.dp - 16.dp * away) * round)
            clip = round > 0f
        }.drawWithContent {
            if (from == null) return@drawWithContent drawContent()
            val part = lerp(from, size.toRect(), shown.value)
            // Moves along, or only the empty end of the page would show at first.
            translate(part.left, part.top) { this@drawWithContent.drawContent() }
            // Looks like the button at first.
            val cover = (1f - 3 * shown.value).coerceIn(0f, 1f)
            if (cover == 0f) return@drawWithContent
            drawRect(colors.primaryContainer, alpha = cover)
            val side = 24.dp.toPx()
            translate(part.center.x - side / 2, part.center.y - side / 2) {
                with(icon) { draw(Size(side, side), cover, ColorFilter.tint(colors.onPrimaryContainer)) }
            }
        }.then(if (open) Modifier else Modifier.ignoreTouches()),
    ) { CompositionLocalProvider(LocalSettled provides settled) { content(last) } }
}

/** False while the page comes in for the first time. Anything slow waits for it, or the page would stutter. */
val LocalSettled = compositionLocalOf { true }

/** Only [bounds] of the page. */
private class Part(val bounds: Rect, val corner: Dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density) =
        Outline.Rounded(RoundRect(bounds, CornerRadius(with(density) { corner.toPx() })))
}

/** Without a bounce, which would show a gap next to the page. The threshold is finer than usual, because 1 is the whole screen. */
private val SLIDE = spring(stiffness = 400f, visibilityThreshold = 0.0005f)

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
