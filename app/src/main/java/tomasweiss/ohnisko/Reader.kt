package tomasweiss.ohnisko

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract
import android.text.format.DateUtils
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import java.util.Formatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun Reader(mail: Mail, state: MailState, vm: MailViewModel) {
    val sheets = LocalSheets.current
    DisposableEffect(sheets) { onDispose { sheets?.drop() } }
    var prepared by remember { mutableStateOf<MailBody?>(null) }
    // It loads while the page still comes in, but shows only after that, or the page would stutter.
    val body = prepared?.takeIf { it === state.body && LocalSettled.current }
    val several = state.conversations && (state.thread.size > 1 || state.body?.quote != null)
    // A comment and the mail below it only scroll together there, and so do the mail and its files.
    val scrolls = state.body != null && (several || !state.body.forwarded?.comment.isNullOrEmpty() || state.body.attachments.isNotEmpty())
    // Of a mail that was just open there is a photo, which comes in with the page and stays until the mail itself is there below it.
    var photo by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(state.body) {
        photo = state.body?.let { sheets?.prepare(it.first, state.showsPictures(mail), whole = scrolls) }
        prepared = state.body
    }
    // Before that, there is nothing to touch yet.
    val there by rememberUpdatedState(body != null)
    var touched by remember { mutableStateOf(false) }
    // Everything below the header, or null while other mails of the conversation are above it.
    var below by remember { mutableStateOf<Float?>(null) }
    val whole = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val onHeader = { place: LayoutCoordinates -> below = whole[0]?.takeIf { it.isAttached }?.localPositionOf(place)?.y }
    val alone = state.thread.indexOfFirst { it.id == mail.id } <= 0
    val growth = LocalGrowth.current
    val window = LocalActivity.current?.window
    // What was touched may have moved or changed, and messages would be in the photo.
    val calm by rememberUpdatedState { !touched && alone && growth?.shown() == 1f && state.message == null && state.saved == null && vm.outgoing == null && vm.discarded == null }
    LaunchedEffect(body) {
        if (body == null) return@LaunchedEffect
        // Until everything has faded in.
        delay(500)
        photo = null
        // More than once, because pictures can take a while.
        for (pause in listOf(100L, 1500L, 3000L)) {
            delay(pause)
            val top = below
            if (!calm() || top == null || window == null) return@LaunchedEffect
            sheets?.photograph(window, top.roundToInt()) { calm() }
        }
    }
    Box(Modifier.onPlaced { whole[0] = it }.pointerInput(Unit) { awaitPointerEventScope { while (true) if (awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed } && there) touched = true } }) {
        // The header is not in the photo.
        Page(mail, body, body ?: state.body.takeIf { photo != null }, scrolls, state, vm, onHeader)
        val top = below
        // It doesn't move along when the user scrolls.
        if (alone && !touched && top != null) photo?.let { Box(Modifier.fillMaxSize().appears().drawBehind { drawImage(it, Offset(0f, top)) }) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Page(mail: Mail, body: MailBody?, known: MailBody?, scrolls: Boolean, state: MailState, vm: MailViewModel, onHeader: (LayoutCoordinates) -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {}, modifier = Modifier.appears(),
                // Or it would hide what comes from the row.
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                navigationIcon = { SmallIcon(R.drawable.ic_back, stringResource(R.string.back), vm::close) },
                actions = {
                    SmallIcon(R.drawable.ic_mail_outline, stringResource(R.string.mark_unread)) { vm.mark(listOf(mail), read = false) }
                    LabelButton(listOf(mail), state, vm)
                    if (state.isSuspect(mail)) TextButton(onClick = { vm.notSpam(listOf(mail), moved = state.isSpam(mail)) }) { Text(stringResource(R.string.not_spam)) }
                    if (!state.isSpam(mail)) SmallIcon(R.drawable.ic_spam_outline, stringResource(R.string.move_to_spam)) { vm.spam(listOf(mail)) }
                    if (state.folderOf(mail)?.system != TRASH) SmallIcon(R.drawable.ic_delete_outline, stringResource(R.string.move_to_trash)) { vm.delete(listOf(mail)) }
                },
            )
        },
        // Answering spam tells the sender that the address works.
        bottomBar = {
            // The newest mail of a conversation, whichever was opened.
            val last = state.thread.lastOrNull() ?: mail
            if (body != null && !state.isSpam(mail)) Answers(last, if (last.id == mail.id) body else state.newest, state, vm)
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (body != null && scrolls) return@Column Conversation(mail, body, state, vm, onHeader)
            val (pictures, setPictures) = pictures(mail, body, state, vm)
            if (state.conversations) Subject(title(mail.subject, several = false))
            Header(mail, known, state, vm, onHidePictures = if (pictures == true) ({ setPictures(false) }) else null)
            Spacer(Modifier.onPlaced(onHeader))
            Box(Modifier.fillMaxSize()) {
                if (body != null) Column {
                    // Spam would love to be in the calendar.
                    state.event?.takeIf { !state.isSuspect(mail) }?.let { Invitation(it, mail.subject) }
                    if (pictures == false) ShowPictures(state.isSuspect(mail)) { setPictures(true) }
                    body.forwarded?.let { ForwardedFrom(it) }
                    MailPage(body.first, pictures ?: state.showsPictures(mail), state.isSuspect(mail), Modifier.fillMaxWidth().weight(1f).padding(top = 8.dp).uncovers(MaterialTheme.colorScheme.background))
                }
                NoText(body == null, state.bodyError) { vm.open(mail) }
            }
        }
    }
}

/** What the first [MailPage] shows of a mail. */
private val MailBody.first get() = when {
    forwarded != null -> copy(text = forwarded.comment.ifEmpty { forwarded.text })
    quote != null -> copy(text = text.take(quote))
    else -> this
}

/** Whether [mail] shows its pictures, or null if there is nothing to choose, and what changes it. */
@Composable
private fun pictures(mail: Mail, body: MailBody?, state: MailState, vm: MailViewModel): Pair<Boolean?, (Boolean) -> Unit> {
    var once by rememberSaveable(mail.id) { mutableStateOf(false) }
    val web = remember(body) { body != null && body.html && hasWebPictures(body.text) }
    // Nothing to choose when the setting already shows them.
    val canChoose = web && !(state.allPictures && !state.isSuspect(mail))
    return (if (canChoose) once || state.showsPictures(mail) else null) to { on ->
        if (state.canRemember(mail)) {
            once = false
            vm.setPictures(mail, on)
        } else once = on
    }
}

/** The mails of a conversation below each other. The buttons at the top are for [mail], which was opened, those at the bottom for the newest. */
@Composable
private fun Conversation(mail: Mail, body: MailBody, state: MailState, vm: MailViewModel, onHeader: (LayoutCoordinates) -> Unit) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
    var all by rememberSaveable(mail.id) { mutableStateOf(false) }
    val thread = state.thread.ifEmpty { listOf(mail) }
    val before = thread.indexOfFirst { it.id == mail.id }
    // Or the opened mail would start below the screen.
    val skipped = if (all || before <= 3) 0 else before - 2
    // The text has no height at first, so what is below it would show at the top and then jump.
    var shown by remember(mail.id) { mutableStateOf(false) }
    if (state.conversations) Subject(title(mail.subject, thread.size > 1))
    if (skipped > 0) {
        TextButton(onClick = { all = true }, modifier = Modifier.padding(horizontal = 4.dp)) { Text(pluralStringResource(R.plurals.show_earlier, skipped, skipped)) }
        HorizontalDivider()
    }
    thread.drop(skipped).forEach { one ->
        key(one.id) {
            val text = if (one.id == mail.id) body else state.bodies[one.id]
            Column(if (thread.indexOf(one) > before) Modifier.waits(shown) else Modifier) {
                if (text == null) Folded(one, state, vm) else Unfolded(one, text, opened = one.id == mail.id, state, vm, onHeader) { if (one.id == mail.id) shown = true }
            }
        }
    }
}

@Composable
private fun Folded(mail: Mail, state: MailState, vm: MailViewModel) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val weight = if (mail.seen) FontWeight.Normal else FontWeight.Bold
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = stringResource(R.string.show_mail)) { vm.unfold(mail) }.padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(mail.from, if (state.showsLogo(mail)) vm.logos else null)
        Column(Modifier.weight(1f)) {
            Text(mail.from.label.ifEmpty { stringResource(R.string.unknown_sender) }, fontWeight = weight, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (mail.preview.isNotBlank()) Text(preview(mail), color = quiet, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (mail.id in state.unfolding) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        else Text(shortTime(mail.time), color = quiet, fontWeight = weight, style = MaterialTheme.typography.labelMedium)
    }
    HorizontalDivider()
}

@Composable
private fun Unfolded(mail: Mail, body: MailBody, opened: Boolean, state: MailState, vm: MailViewModel, onHeader: (LayoutCoordinates) -> Unit, onShown: () -> Unit) {
    val showQuote = stringResource(R.string.show_quote)
    var quote by rememberSaveable { mutableStateOf(false) }
    val (pictures, setPictures) = pictures(mail, body, state, vm)
    val files = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    Header(mail, body, state, vm, onHidePictures = if (pictures == true) ({ setPictures(false) }) else null, onFold = if (opened) null else ({ vm.unfold(mail) }), onFiles = { scope.launch { files.bringIntoView() } })
    if (opened) Spacer(Modifier.onPlaced(onHeader))
    if (opened) state.event?.takeIf { !state.isSuspect(mail) }?.let { Invitation(it, mail.subject) }
    if (pictures == false) ShowPictures(state.isSuspect(mail)) { setPictures(true) }
    val forwarded = body.forwarded
    // See Conversation.
    var commented by remember { mutableStateOf(forwarded?.comment.isNullOrEmpty()) }
    var written by remember { mutableStateOf(false) }
    val shown = remember(body, quote) { if (forwarded != null) body.copy(text = forwarded.text) else if (quote) body else body.first }
    if (forwarded != null) {
        if (forwarded.comment.isNotEmpty()) {
            MailPage(body.first, pictures ?: state.showsPictures(mail), state.isSuspect(mail), Modifier.fillMaxWidth().padding(top = 8.dp), whole = true) { commented = true }
        }
        Column(Modifier.waits(commented)) {
            if (forwarded.comment.isNotEmpty()) HorizontalDivider()
            ForwardedFrom(forwarded)
        }
    }
    MailPage(shown, pictures ?: state.showsPictures(mail), state.isSuspect(mail), Modifier.fillMaxWidth().padding(top = 8.dp), whole = true) {
        written = true
        onShown()
    }
    Column(Modifier.waits(written && commented)) {
        if (body.quote != null) TextButton(onClick = { quote = !quote }, modifier = Modifier.padding(horizontal = 4.dp)) {
            Text(if (quote) stringResource(R.string.hide_quote) else "•••", modifier = if (quote) Modifier else Modifier.semantics { contentDescription = showQuote })
        }
        if (body.attachments.isNotEmpty()) Attachments(mail, body, state, vm, Modifier.bringIntoViewRequester(files))
        HorizontalDivider()
    }
}

/** Invisible until what is above it is [there], and then fades in. */
@Composable
private fun Modifier.waits(there: Boolean): Modifier {
    val seen by animateFloatAsState(if (there) 1f else 0f)
    return graphicsLayer { alpha = seen }.then(if (there) Modifier else Modifier.ignoreTouches())
}

@Composable
private fun Subject(subject: String) = SelectionContainer(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 4.dp)) {
    val typography = MaterialTheme.typography
    Text(subject.ifBlank { stringResource(R.string.no_subject) }, style = typography.titleLarge, modifier = Modifier.arrives("subject", typography.bodyMedium.fontSize.value / typography.titleLarge.fontSize.value).semantics { heading() })
}

@Composable
private fun Invitation(event: Event, subject: String) = Surface(
    Modifier.appears().fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer,
) {
    val context = LocalContext.current
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val title = event.title.ifBlank { subject }
    var problem by remember(event) { mutableStateOf(false) }
    Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Icon(painterResource(R.drawable.ic_event), contentDescription = stringResource(R.string.invitation), tint = quiet, modifier = Modifier.size(24.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(eventTime(context, event), style = MaterialTheme.typography.bodyMedium)
            if (event.repeats.isNotEmpty()) Text(stringResource(R.string.repeats), color = quiet, style = MaterialTheme.typography.bodySmall)
            if (event.place.isNotEmpty()) Text(event.place, color = quiet, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (event.cancelled) Text(stringResource(R.string.cancelled), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelLarge)
            // In an unknown time zone it would end up at the wrong time.
            else if (event.strangeZone == null) FilledTonalButton(
                onClick = { try { context.startActivity(addEvent(event, title)) } catch (_: ActivityNotFoundException) { problem = true } },
                modifier = Modifier.padding(top = 4.dp),
            ) { Text(stringResource(R.string.add_to_calendar)) }
            if (problem) Text(stringResource(R.string.no_calendar), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun eventTime(context: Context, event: Event): String {
    val day = DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_ALL
    val utc = event.allDay || event.strangeZone != null
    // A whole day ends at the next midnight, which would show as one day more.
    val end = if (event.allDay) event.end - 1 else event.end
    val range = Formatter(Locale.getDefault())
    DateUtils.formatDateRange(context, range, event.start, end, if (event.allDay) day else day or DateUtils.FORMAT_SHOW_TIME, if (utc) "UTC" else null)
    return if (event.strangeZone == null) "$range" else "$range (${event.strangeZone})"
}

/** Opens the calendar app with everything filled in. Only the user saves it there, so this needs no permission. */
private fun addEvent(event: Event, title: String) = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
    .putExtra(CalendarContract.Events.TITLE, title)
    .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, event.start)
    .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, event.end)
    .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, event.allDay)
    .putExtra(CalendarContract.Events.EVENT_LOCATION, event.place)
    .putExtra(CalendarContract.Events.DESCRIPTION, event.notes)
    .apply { if (event.repeats.isNotEmpty()) putExtra(CalendarContract.Events.RRULE, event.repeats) }

/** Fades out over the mail, because fading in a WebView is slow. */
@Composable
private fun NoText(visible: Boolean, error: String?, onRetry: () -> Unit) = AnimatedVisibility(visible, enter = EnterTransition.None, exit = fadeOut()) {
    if (error == null) Waiting() else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { TextButton(onClick = onRetry) { Text(stringResource(R.string.try_again, error)) } }
}

@Composable
private fun Answers(mail: Mail, body: MailBody?, state: MailState, vm: MailViewModel) = Row(
    Modifier.appears().fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    val several = remember(mail, body) {
        body != null && replyTo(mail, body, state.email, all = true).recipients.size > replyTo(mail, body, state.email, all = false).recipients.size
    }
    Answer(stringResource(R.string.reply)) { vm.reply(mail, body, all = false) }
    if (several) Answer(stringResource(R.string.reply_all)) { vm.reply(mail, body, all = true) }
    Answer(stringResource(R.string.forward)) { vm.forward(mail, body) }
}

/** Longer texts get more room and shrink if they have to, or "Odpovědět všem" would look the same as "Odpovědět". */
@Composable
private fun RowScope.Answer(text: String, onClick: () -> Unit) =
    FilledTonalButton(onClick, Modifier.weight(text.length + 4f), contentPadding = PaddingValues(horizontal = 8.dp)) {
        Text(text, maxLines = 1, autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = MaterialTheme.typography.labelLarge.fontSize))
    }

/** Who wrote what and when. A tap on the sender shows the rest, [onFold] hides the mail again, and [onFiles] goes to its files. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Header(mail: Mail, body: MailBody?, state: MailState, vm: MailViewModel, onHidePictures: (() -> Unit)?, onFold: (() -> Unit)? = null, onFiles: () -> Unit = {}) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val small = MaterialTheme.typography.bodySmall
    // In sent mail the sender is always the user, so there the recipients matter.
    var details by rememberSaveable(mail.id) { mutableStateOf(onFold == null && state.folderOf(mail)?.system == SENT) }
    // The list already knows that there are some, so their line is there before the mail and nothing moves later.
    val attachments = remember(body) { body?.split()?.let { (files, inline) -> if (files.isEmpty() && mail.attachments) inline else files }.orEmpty() }
    val hasLine = attachments.isNotEmpty() || body == null && mail.attachments
    val turn by animateFloatAsState(if (details) 180f else 0f)
    val growth = LocalGrowth.current
    val still by remember(growth) { derivedStateOf { growth == null || growth.shown() == 1f } }
    val typography = MaterialTheme.typography
    // Only while nothing moves, because it cuts off what is outside.
    Column(if (still) Modifier.animateContentSize() else Modifier) {
        Row(
            Modifier.fillMaxWidth()
                .clickable(onClickLabel = stringResource(if (details) R.string.hide_details else R.string.show_details)) { details = !details }
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.arrives("avatar")) { Avatar(mail.from, if (state.showsLogo(mail)) vm.logos else null) }
            // The address moves along, out of the way of the title.
            Column(Modifier.weight(1f).arrives("person")) {
                Text(mail.from.label.ifEmpty { stringResource(R.string.unknown_sender) }, style = typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                // The address is always shown, because spam can choose any name.
                if (mail.from.name.isNotBlank()) SelectionContainer(Modifier.appears()) { Text(mail.from.email, color = quiet, style = small, maxLines = 1, overflow = TextOverflow.MiddleEllipsis) }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(shortTime(mail.time), color = quiet, fontWeight = FontWeight.Normal, style = typography.labelMedium, modifier = Modifier.arrives("time"))
                Icon(painterResource(R.drawable.ic_expand), contentDescription = null, tint = quiet, modifier = Modifier.appears().size(20.dp).rotate(turn))
            }
        }
        if (state.isDoubted(mail)) Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val color = MaterialTheme.colorScheme.error
            Icon(painterResource(R.drawable.ic_warning), contentDescription = stringResource(R.string.warning), tint = color, modifier = Modifier.size(18.dp))
            Text(stringResource(R.string.doubted_about, mail.from.label), color = color, style = typography.bodyMedium)
        }
        // In a conversation it is above all mails.
        if (!state.conversations) Subject(mail.subject)
        // The button's own padding makes up the rest of the edge.
        if (details) Row(Modifier.appears().padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            SelectionContainer(Modifier.weight(1f)) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Detail(stringResource(R.string.to), mail.to.joinToString("\n") { it.full })
                    Detail(stringResource(R.string.cc), body?.cc.orEmpty().joinToString("\n") { it.full })
                    Detail(stringResource(R.string.date), DateUtils.formatDateTime(LocalContext.current, mail.time, DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_SHOW_TIME))
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                if (onHidePictures != null) TextButton(onClick = onHidePictures) { Text(stringResource(R.string.hide_pictures)) }
                if (onFold != null) TextButton(onClick = onFold) { Text(stringResource(R.string.close_mail)) }
            }
        }
        FlowRow(Modifier.appears().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            state.labelsOf(mail).forEach { label ->
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_label), contentDescription = stringResource(R.string.label), tint = label.tint, modifier = Modifier.size(16.dp))
                    Text(label.name, color = quiet, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        if (hasLine) Row(Modifier.appears().fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).clickable(enabled = attachments.isNotEmpty(), onClickLabel = stringResource(R.string.show_files), onClick = onFiles).heightIn(min = 40.dp).padding(start = 28.dp),
                horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.ic_attachment), contentDescription = if (attachments.isEmpty()) stringResource(R.string.has_attachment) else null, tint = quiet, modifier = Modifier.size(16.dp))
                val size = attachments.sumOf { it.size }
                if (attachments.isNotEmpty()) Row {
                    // What it is called says more than that it is one.
                    Text(attachments.singleOrNull()?.name ?: pluralStringResource(R.plurals.files, attachments.size, attachments.size), style = small, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f, fill = false))
                    if (size > 0) Text(" · " + fileSize(size), color = quiet, style = small, maxLines = 1)
                }
            }
            if (attachments.any { fileKey(mail, it) in state.downloading }) Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) }
            else if (attachments.isNotEmpty()) SmallIcon(R.drawable.ic_download, stringResource(if (attachments.size == 1) R.string.download else R.string.download_all)) { vm.downloadAll(mail, attachments) }
        }
        HorizontalDivider(Modifier.appears().padding(top = if (hasLine) 4.dp else 12.dp))
    }
}

/** Who wrote the mail that was forwarded. Never with a logo, because whoever forwards it can claim anything. */
@Composable
private fun ForwardedFrom(mail: Forwarded) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val typography = MaterialTheme.typography
    var details by rememberSaveable(mail) { mutableStateOf(false) }
    val turn by animateFloatAsState(if (details) 180f else 0f)
    Column(Modifier.appears()) {
        Row(
            Modifier.fillMaxWidth()
                .clickable(onClickLabel = stringResource(if (details) R.string.hide_details else R.string.show_details)) { details = !details }
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(mail.from, null)
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.forwarded, mail.date), color = quiet, style = typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(mail.from.label.ifEmpty { stringResource(R.string.unknown_sender) }, style = typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (mail.from.name.isNotBlank() && mail.from.email.isNotEmpty()) SelectionContainer { Text(mail.from.email, color = quiet, style = typography.bodySmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis) }
            }
            Icon(painterResource(R.drawable.ic_expand), contentDescription = null, tint = quiet, modifier = Modifier.size(20.dp).rotate(turn))
        }
        if (details) SelectionContainer(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Detail(stringResource(R.string.to), mail.to)
                Detail(stringResource(R.string.cc), mail.cc)
                Detail(stringResource(R.string.date), mail.date)
                Detail(stringResource(R.string.subject), mail.subject)
            }
        }
        HorizontalDivider()
    }
}

private val Person.full get() = if (name.isBlank() || name.equals(email, ignoreCase = true)) email else "$name, $email"

@Composable
private fun Detail(name: String, value: String) {
    if (value.isEmpty()) return
    Row {
        Text(name, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(56.dp))
        Text(value, style = MaterialTheme.typography.bodySmall)
    }
}

/** For a [suspect] it warns, and shows them only this once. Otherwise the sender is remembered. */
@Composable
private fun ShowPictures(suspect: Boolean, onShow: () -> Unit) {
    val color = if (suspect) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    TextButton(onClick = onShow, colors = ButtonDefaults.textButtonColors(contentColor = color), modifier = Modifier.padding(horizontal = 4.dp)) {
        if (suspect) Icon(painterResource(R.drawable.ic_warning), contentDescription = stringResource(R.string.suspect_warning), modifier = Modifier.padding(end = 8.dp).size(18.dp))
        Text(stringResource(if (suspect) R.string.show_pictures_once else R.string.show_pictures))
    }
}

/**
 * Shows untrusted mail in a [Sheet]. Links open in the browser, those of a [suspect] only after showing where they lead.
 * The [whole] mail is as high as its text, for a page that scrolls by itself. [onShown] is told when it has that height.
 */
@Composable
private fun MailPage(body: MailBody, pictures: Boolean, suspect: Boolean, modifier: Modifier, whole: Boolean = false, onShown: () -> Unit = {}) {
    val sheets = LocalSheets.current ?: return
    val page = remember(body, pictures) { sheets.page(body, pictures) }
    val context = LocalContext.current
    fun open(link: Uri) { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, link)) } }
    var asking by remember { mutableStateOf<Uri?>(null) }
    // The sheet stays while the filter can change its mind.
    val ask by rememberUpdatedState(suspect)
    asking?.let { link -> Confirm(stringResource(R.string.open_link), stringResource(linkWarning(link.scheme, link.host), link.host.orEmpty()) + "\n\n" + shortLink(link.toString()), stringResource(R.string.open_anyway), { asking = null }) { open(link) } }
    // Something may still be wrong with a mail, and then the rest must not stay away.
    LaunchedEffect(Unit) {
        delay(2000)
        onShown()
    }
    var lost by remember { mutableIntStateOf(0) }
    key(lost) {
        AndroidView(
            modifier = modifier.onSizeChanged { if (it.height > 0) onShown() },
            factory = {
                sheets.take(page, whole).apply {
                    onLink = { link -> if (ask) asking = link else open(link) }
                    onLost = { lost++ }
                }
            },
            update = { it.show(page, pictures) },
            onRelease = sheets::keep,
        )
    }
}

/** What to know before opening a link in suspected spam or forged mail. Its text can name any address, so this shows the real host. */
internal fun linkWarning(scheme: String?, host: String?) = when {
    scheme == "mailto" -> R.string.link_mailto
    scheme == "tel" -> R.string.link_tel
    host.isNullOrEmpty() -> R.string.link_unknown
    else -> R.string.link_website
}

/** Or a long one would fill the screen. */
internal fun shortLink(link: String) = if (link.length > 300) link.take(300) + "…" else link

internal fun mailPage(body: MailBody, pictures: Boolean): String {
    val from = if (pictures) "data: https: http:" else "data: $ENCLOSED"
    // Android blocks http, but most pictures are also there over https.
    val rules = "default-src 'none'; img-src $from; style-src 'unsafe-inline'; form-action 'none'; base-uri 'none'; upgrade-insecure-requests"
    val head = "<!DOCTYPE html><meta http-equiv=\"Content-Security-Policy\" content=\"$rules\"><meta name=\"viewport\" content=\"width=device-width\"><style>$STYLE${if (pictures) "" else BLOCKED}</style>"
    // Comes last, because taking something out of the mail could put a new tag together.
    return head + if (body.html) fullWidth(body.text.replace(VIEWPORT, "")).replace(CONNECTS, "<x-$1").replace(META, "<meta http-equiv=x") else "<div style=\"white-space:pre-wrap\">${linked(body.text)}</div>"
}

/**
 * A link can make the phone look up or connect to a server of the sender, which neither the rules nor blockNetworkLoads prevent. A frame can
 * hide one in its srcdoc. Both show nothing here anyway, so they become tags that mean nothing.
 */
private val CONNECTS = Regex("<(link|iframe)", RegexOption.IGNORE_CASE)

/**
 * A mail can send the reader on to a website after some time, and if they touched the mail shortly before, that looks like a tap on a link.
 * Of two attributes with the same name only the first counts, so this turns it off, but keeps what the tag says about colours.
 */
private val META = Regex("<meta(?=[\\s/>])", RegexOption.IGNORE_CASE)

/** With a scale of its own, a wide mail would not be zoomed out to fit. */
private val VIEWPORT = Regex("<meta\\b(?>[^<>]*?\\bviewport\\b)[^<>]*>", RegexOption.IGNORE_CASE)

private val PHONE_STYLE = Regex("@media(?>[^{}@]*?max-(device-)?width)[^{}@]*\\{", RegexOption.IGNORE_CASE)
private val PHONE_WIDTH = Regex("\\b(?<!min-)width\\s*:\\s*(3[01]\\d|320)px", RegexOption.IGNORE_CASE)

/** Phones used to be 320 pixels wide, so in styles for phones that means the whole screen, and a bit less leaves space at the sides. */
internal fun fullWidth(html: String): String {
    val out = StringBuilder()
    var done = 0
    for (style in PHONE_STYLE.each(html)) {
        if (style.start() < done) continue
        val start = style.end() - 1
        var depth = 0
        val end = (start until html.length).firstOrNull {
            if (html[it] == '{') depth++ else if (html[it] == '}') depth--
            depth == 0
        } ?: break
        out.append(html, done, start).append(PHONE_WIDTH.replaceEach(html.substring(start, end)) { "width:calc(100vw - ${320 - it.group(1)!!.toInt()}px)" })
        done = end
    }
    return out.append(html, done, html.length).toString()
}

/** The same as ic_image. */
private const val ICON = "M19,5v14H5V5h14m0,-2H5c-1.1,0 -2,0.9 -2,2v14c0,1.1 0.9,2 2,2h14c1.1,0 2,-0.9 2,-2V5c0,-1.1 -0.9,-2 -2,-2zM14.14,11.86l-3,3.87L9,13.14 6,17h12l-3.86,-5.14z"

private const val STYLE =
    // Grows with wide mail, or that would have no right margin. Long links must not make it grow, but in tables they would break after every letter.
    "html{width:fit-content;min-width:100%}body{font-family:sans-serif;overflow-wrap:anywhere;margin:16px}table{overflow-wrap:break-word}" +
        "img{max-width:100%}" +
        // Without the ratio or the maximum, wide lines made of a single dot would become squares. A maximum would squash pictures that the
        // mail widens, so it is only for those without a ratio. Cropped pictures keep their height.
        "img:not([style*=object-fit]){height:auto}" +
        "img:not([style*=object-fit],[style*='height:auto'],[style*='height: auto']){aspect-ratio:attr(width type(<number>))/attr(height type(<number>))}" +
        "img:is(:not([width]),[width$='%'],[width$=px]):not([style*=object-fit],[style*='height:auto'],[style*='height: auto']){max-height:attr(height px,none)}" +
        // In a table the percentage lets small icons and spacers shrink to nothing.
        "img:not([style*=width]){min-width:min(attr(width px,0px),100px)}" +
        // Chrome shows ::before only for pictures that didn't load. The box covers its broken icon.
        "img:not([hidden]){display:inline-block;position:relative;overflow:hidden}" +
        "img::before{content:attr(alt);position:absolute;inset:0;box-sizing:border-box;display:flex;align-items:center;justify-content:center;overflow:hidden;" +
        "font:12px sans-serif;text-align:center;color:#666;background:#e4e4e4 center/min(24px,70%) no-repeat;border:1px dashed #999}" +
        "img:is([alt=''],:not([alt]))::before{background-image:url(\"data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24'%3E%3Cpath fill='%23888' d='$ICON'/%3E%3C/svg%3E\")}" +
        // Spacers and counters were never meant to be seen.
        "img[width='1']::before,img[height='1']::before{content:none}"

/** A picture that didn't load makes the page as wide as itself, even with a maximum in percent. */
private const val BLOCKED = "img:not([src^='$ENCLOSED']){max-width:calc(100vw - 32px)}" +
    "img:not([src^='$ENCLOSED']):is([style*='max-width:100%'],[style*='max-width: 100%']){max-width:calc(100vw - 32px)!important}"
