package tomasweiss.ohnisko

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The app that opens it may read this one file. */
internal fun viewFile(file: Saved) = Intent(Intent.ACTION_VIEW).setDataAndType(file.uri, file.type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

internal fun shareFile(file: Saved): Intent {
    val send = Intent(Intent.ACTION_SEND).setType(file.type).putExtra(Intent.EXTRA_STREAM, file.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    // Or the share menu itself may not read the file, and shows a number as its name.
    send.clipData = ClipData.newRawUri(file.name, file.uri)
    return Intent.createChooser(send, null)
}

/** The files of a [mail] below its text. A tap opens one. */
@Composable
fun Attachments(mail: Mail, body: MailBody, state: MailState, vm: MailViewModel, modifier: Modifier) = Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val (files, inline) = remember(body) { body.split() }
    // Usually only logos in a signature.
    var all by rememberSaveable(mail.id) { mutableStateOf(false) }
    val automatic = remember(body) { vm.files.automatic(files + inline) }
    if (files.isNotEmpty()) Cards(mail, files, automatic, state, vm)
    if (all) Cards(mail, inline, automatic, state, vm)
    else if (inline.isNotEmpty()) TextButton(onClick = { all = true }) { Text(pluralStringResource(R.plurals.show_inline, inline.size, inline.size)) }
}

@Composable
private fun Cards(mail: Mail, files: List<Attachment>, automatic: Set<String>, state: MailState, vm: MailViewModel) = BoxWithConstraints {
    val columns = (maxWidth / 220.dp).toInt().coerceAtLeast(2)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        files.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { FileCard(mail, it, it.id in automatic, state, vm, Modifier.weight(1f)) }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** The card that was tapped last. The file grows out of it. */
class TappedFile {
    var key = ""
    var origin: Origin? = null
}

val LocalTappedFile = staticCompositionLocalOf { TappedFile() }

private const val PREVIEW = "preview"

@Composable
private fun FileCard(mail: Mail, file: Attachment, automatic: Boolean, state: MailState, vm: MailViewModel, modifier: Modifier) {
    val key = fileKey(mail, file)
    val opening = key in state.opening
    val allowed = state.showsPreviews(mail)
    val tapped = LocalTappedFile.current
    val origin = remember { Origin(corner = 12.dp) }
    // Once it was opened it is there, also if it was too large to load by itself.
    val preview by produceState(if (allowed) vm.files.known(mail, file) else null, key, allowed, opening) {
        value = if (allowed) vm.files.preview(mail, file, automatic) else null
    }
    val open = {
        origin.look = {
            Column {
                val growth = LocalGrowth.current
                // The first page itself comes from there. This is for the very start, when it isn't there yet, and for the way back from another page.
                Box(if (preview == null) Modifier else Modifier.leaves(PREVIEW).graphicsLayer { alpha = if (growth?.unfolded == true) 0f else 1f }) { Picture(file, preview?.image, state.isSuspect(mail)) }
                val color = MaterialTheme.colorScheme.surfaceContainer
                // Stays at the lower edge.
                Caption(file, Modifier.graphicsLayer { if (growth != null) translationY = growth.size.height - origin.bounds.height }.drawBehind { drawRect(color, size = Size(growth?.size?.width ?: size.width, size.height)) }) { Spacer(Modifier.size(40.dp)) }
            }
        }
        tapped.key = key
        tapped.origin = origin
        vm.openFile(mail, file)
    }
    Surface(onClick = open, modifier = modifier.then(origin.mark()), shape = RoundedCornerShape(origin.corner), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column {
            Box(origin.mark(PREVIEW), contentAlignment = Alignment.Center) {
                Picture(file, preview?.image, state.isSuspect(mail))
                if (opening) Loading()
            }
            Caption(file) {
                if (key in state.downloading) Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) }
                else SmallIcon(R.drawable.ic_download, stringResource(R.string.download)) { vm.download(mail, file) }
            }
        }
    }
}

private val PICTURE = 112.dp

/** The preview, or an icon. */
@Composable
private fun Picture(file: Attachment, preview: ImageBitmap?, suspect: Boolean) = Box(Modifier.fillMaxWidth().height(PICTURE).background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
    // A page starts at the top.
    if (preview != null) Image(preview, contentDescription = null, contentScale = ContentScale.Crop, alignment = if (isPicture(file.name)) Alignment.Center else Alignment.TopCenter, modifier = Modifier.fillMaxSize())
    else Icon(
        painterResource(if (suspect || opening(file.name) == Opening.SAVE) R.drawable.ic_warning else if (file.calendar) R.drawable.ic_event else if (isPicture(file.name)) R.drawable.ic_image else R.drawable.ic_file),
        contentDescription = if (suspect) stringResource(R.string.suspect_warning) else null, tint = if (suspect) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(36.dp),
    )
}

@Composable
private fun Caption(file: Attachment, modifier: Modifier = Modifier, button: @Composable () -> Unit) = Row(modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
        // The ending always shows, because that is what the file really is.
        Text(file.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        val facts = listOf(ending(file.name).uppercase().take(8), if (file.size > 0) fileSize(file.size) else "").filter { it.isNotEmpty() }
        Text(facts.joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 1)
    }
    button()
}

/** Only if it takes a moment, or it would flicker for files that are already here. */
@Composable
private fun Loading() {
    var long by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(200)
        long = true
    }
    if (long) Box(Modifier.size(44.dp).background(MaterialTheme.colorScheme.surfaceContainer, CircleShape), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp) }
}

@Composable
fun DoubtDialog(doubt: Doubt, vm: MailViewModel) = Confirm(
    stringResource(if (doubt.save) R.string.save_file else R.string.open_file), doubt.attachment.name + "\n\n" + stringResource(doubt.why),
    stringResource(if (doubt.save) R.string.save else R.string.open_anyway), vm::doubtShown,
) { if (doubt.save) vm.download(doubt.mail, doubt.attachment, sure = true) else vm.openFile(doubt.mail, doubt.attachment, sure = true) }

/** Shows a picture or a PDF. Only its pixels get here, see [Decoder], so links and scripts in it do nothing. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileViewer(opened: Opened, onSave: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val file = opened.shared
    var noApp by remember { mutableStateOf(false) }
    val openIn = { try { context.startActivity(viewFile(file)) } catch (_: ActivityNotFoundException) { noApp = true } }
    var failed by remember(opened) { mutableStateOf(false) }
    val decoder by produceState<Decoder?>(null, opened) {
        val new = Decoder.open(context.applicationContext, opened.file)
        value = new
        failed = new == null
        awaitDispose { new?.close() }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                // Or it would hide what comes from the card.
                modifier = Modifier.appears(), colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                title = { Text(file.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis) },
                navigationIcon = { SmallIcon(R.drawable.ic_back, stringResource(R.string.back), onClose) },
                actions = {
                    SmallIcon(R.drawable.ic_open_in, stringResource(R.string.open_in), openIn)
                    SmallIcon(R.drawable.ic_share, stringResource(R.string.share)) { context.startActivity(shareFile(file)) }
                    SmallIcon(R.drawable.ic_download, stringResource(R.string.download), onSave)
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
            val now = decoder
            if (failed) Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(stringResource(R.string.cannot_show))
                FilledTonalButton(onClick = openIn) { Text(stringResource(R.string.open_in)) }
            } else if (now == null && opened.preview == null) Waiting() else Pages(now, opened.preview, picture = isPicture(file.name)) { failed = true }
            if (noApp) Text(stringResource(R.string.no_app, file.name), color = MaterialTheme.colorScheme.error, modifier = Modifier.align(Alignment.BottomCenter).padding(24.dp))
        }
    }
}

/** Shows the [preview] until the [decoder] is ready. */
@Composable
private fun Pages(decoder: Decoder?, preview: Preview?, picture: Boolean, onFail: () -> Unit) {
    val whole = remember { arrayOfNulls<LayoutCoordinates>(1) }
    // A state, because it comes after the first frame.
    var first by remember { mutableStateOf<LayoutCoordinates?>(null, neverEqualPolicy()) }
    // Without the zoom. When the first page isn't there any more, the rest shrinks into the card.
    val page = {
        val list = whole[0]?.takeIf { it.isAttached }
        first?.takeIf { it.isAttached }?.let { list?.localBoundingBoxOf(it, clipBounds = false) } ?: Rect(Offset.Zero, list?.size?.toSize() ?: Size.Zero)
    }
    val growth = LocalGrowth.current
    val onFirst = { place: LayoutCoordinates? ->
        first = place
        growth?.unfolded = place != null
    }
    BoxWithConstraints(Modifier.fillMaxSize().unfolds(PREVIEW, top = !picture, page).clipToBounds()) { PageList(decoder, preview, picture, constraints.maxWidth, { whole[0] = it }, onFirst, onFail) }
}

@Composable
private fun PageList(decoder: Decoder?, preview: Preview?, picture: Boolean, width: Int, onPlace: (LayoutCoordinates) -> Unit, onPlaceFirst: (LayoutCoordinates?) -> Unit, onFail: () -> Unit) {
    val list = rememberLazyListState()
    val zoom = remember(list) { Zoom(list) }
    val scope = rememberCoroutineScope()
    val decay = rememberSplineBasedDecay<Float>()
    val growth = LocalGrowth.current
    // Sharper when it is large, but not with every small step.
    val sharp by remember { derivedStateOf { if (zoom.scale > 1.4f) 2 else 1 } }
    LazyColumn(
        Modifier.fillMaxSize().onSizeChanged { zoom.size = it }
            .pointerInput(zoom) { detectTapGestures(onDoubleTap = { at -> scope.launch { zoom.toggle(at) } }) }
            .pointerInput(zoom) {
                var fling: Job? = null
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    fling?.cancel()
                    val speed = VelocityTracker()
                    var moved = Offset.Zero
                    // At normal size, the list scrolls by itself.
                    var mine = false
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val several = event.changes.count { it.pressed } > 1
                        val pan = event.calculatePan()
                        moved += pan
                        if (several || zoom.scale > 1f && moved.getDistance() > viewConfiguration.touchSlop) mine = true
                        if (mine) {
                            if (several) {
                                speed.resetTracking()
                                zoom.by(event.calculateZoom(), event.calculateCentroid())
                            } else event.changes.firstOrNull()?.let { speed.addPosition(it.uptimeMillis, it.position) }
                            zoom.move(pan)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                    if (mine && zoom.scale > 1f) {
                        val velocity = speed.calculateVelocity()
                        fling = scope.launch {
                            var last = 0f
                            AnimationState(0f, velocity.y).animateDecay(decay) {
                                zoom.move(Offset(0f, value - last))
                                last = value
                            }
                        }
                    }
                }
            }
            .graphicsLayer {
                transformOrigin = TransformOrigin(0f, 0f)
                // The way back starts from here and ends at the normal size.
                val shown = growth?.shown() ?: 1f
                scaleX = 1f + (zoom.scale - 1f) * shown
                scaleY = scaleX
                translationX = zoom.shift.x * shown
                translationY = zoom.shift.y * shown
            }.onPlaced(onPlace),
        state = list, verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val pages = decoder?.pages ?: preview?.pages ?: 0
        items(pages) { index ->
            // Scrolled away.
            if (index == 0) DisposableEffect(Unit) { onDispose { onPlaceFirst(null) } }
            // Keeps the old one while a sharper one is made.
            val image by produceState(if (index == 0) preview?.image?.takeIf(::isWhole) else null, decoder, width, sharp) {
                if (decoder == null) return@produceState
                val new = decoder.page(index, width * sharp, 12_000_000)?.asImageBitmap()
                if (new != null) value = new else if (index == 0 && value == null) onFail()
            }
            val now = image
            val description = stringResource(R.string.page, index + 1, pages)
            // Most pages are A4.
            if (now == null) Box(Modifier.fillMaxWidth().aspectRatio(if (picture) 1f else 0.707f).background(if (picture) Color.Transparent else Color.White).then(if (index == 0) Modifier.onPlaced(onPlaceFirst) else Modifier))
            else Image(
                now, contentDescription = description, contentScale = ContentScale.FillWidth,
                // Small pictures would only get blurry.
                modifier = (if (picture && now.width < minOf(width / 2, 600)) Modifier.width(with(LocalDensity.current) { (now.width * density).toDp() }) else Modifier.fillMaxWidth()).aspectRatio(now.width / now.height.toFloat()).then(if (index == 0) Modifier.onPlaced(onPlaceFirst) else Modifier),
            )
        }
    }
}

/** False for the preview of a very long picture. That is narrower than usual, so it would look like a small picture. */
private fun isWhole(preview: ImageBitmap) = preview.width >= 600 || preview.width * preview.height < 900_000

/** How large the pages are shown, and where. When enlarged, the [list] scrolls first and the rest moves what is on the screen. */
private class Zoom(private val list: LazyListState) {
    var size = IntSize.Zero
    var scale by mutableFloatStateOf(1f)
        private set
    var shift by mutableStateOf(Offset.Zero)
        private set

    fun move(by: Offset) {
        val scrolled = if (by.y == 0f) 0f else -list.dispatchRawDelta(-by.y / scale) * scale
        shift = kept(shift + Offset(by.x, by.y - scrolled))
    }

    /** What is at [center] stays there. */
    fun by(factor: Float, center: Offset) {
        val new = (scale * factor).coerceIn(1f, 5f)
        shift = center - (center - shift) * (new / scale)
        scale = new
        shift = kept(shift)
    }

    suspend fun toggle(at: Offset) = animate(scale, if (scale > 1f) 1f else 2.5f) { value, _ -> by(value / scale, at) }

    private fun kept(shift: Offset) = Offset(shift.x.coerceIn(-(scale - 1) * size.width, 0f), shift.y.coerceIn(-(scale - 1) * size.height, 0f))
}
