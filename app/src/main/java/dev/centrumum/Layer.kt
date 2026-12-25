package dev.centrumum

import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * A page above the ones before it, there while [value] isn't null. It comes in from the right, or from below if it [rises],
 * and leaves the same way, also when the user swipes back.
 *
 * A leaving page keeps its last [value] and takes no more touches. It must not follow later changes: a mail just marked as spam
 * is no longer a suspect, so the reader could load its pictures.
 */
@Composable
fun <T : Any> Layer(value: T?, onBack: () -> Unit, rises: Boolean = false, content: @Composable (T) -> Unit) {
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

    // Darkens the pages below, and keeps touches from them until the user goes back.
    Box(Modifier.fillMaxSize().then(if (open) Modifier.ignoreTouches() else Modifier).drawBehind { drawRect(Color.Black, alpha = 0.32f * shown.value.coerceIn(0f, 1f)) })
    Box(
        Modifier.fillMaxSize().graphicsLayer {
            val away = 1f - shown.value
            val scale = 1f - 0.1f * pull.value
            scaleX = scale
            scaleY = scale
            // The page may move until it is this close to the edge.
            val gap = 8.dp.toPx()
            val aside = (size.width / 20 - gap).coerceAtLeast(0f) * pull.value * if (edge == BackEventCompat.EDGE_LEFT) 1 else -1
            val along = (size.height / 20 - gap).coerceAtLeast(0f) * pull.value * (lift / size.height).coerceIn(-1f, 1f)
            translationX = aside + if (rises) 0f else away * size.width
            translationY = along + if (rises) away * size.height else 0f
            val round = maxOf(pull.value, away * 4).coerceIn(0f, 1f)
            shape = RoundedCornerShape(32.dp * round)
            clip = round > 0f
        }.then(if (open) Modifier else Modifier.ignoreTouches()),
    ) { CompositionLocalProvider(LocalSettled provides settled) { content(last) } }
}

/** False while the page comes in for the first time. Anything slow waits for it, or the page would stutter. */
val LocalSettled = compositionLocalOf { true }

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
