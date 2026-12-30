package tomasweiss.ohnisko

import android.Manifest
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.nonInteractiveScrollbar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import java.time.LocalDate
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MailList(vm: MailViewModel, state: MailState, onSettings: () -> Unit, onLabels: () -> Unit, onSuspects: () -> Unit, onOpen: (Mail, Origin) -> Unit, onWrite: (Origin) -> Unit) {
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) { permission.launch(Manifest.permission.POST_NOTIFICATIONS) }
    LifecycleStartEffect(Unit) {
        vm.catchUp()
        vm.checkVersion()
        onStopOrDispose {}
    }
    // First, so that everything else that can be closed goes before it.
    val inbox = state.folders.firstOrNull { it.system == INBOX }
    BackHandler(inbox != null && (state.label ?: state.folder ?: inbox) != inbox) { inbox?.let(vm::openFolder) }
    var typed by rememberSaveable(state.search) { mutableStateOf(state.search) }
    var searching by remember { mutableStateOf(false) }
    val endSearch = {
        typed = ""
        focus.clearFocus()
        if (state.search.isNotEmpty()) vm.search("")
    }
    BackHandler(searching || state.search.isNotEmpty(), endSearch)
    var selected by rememberSaveable(state.view) { mutableStateOf(emptyList<String>()) }
    // Mail that is gone after a refresh is no longer selected.
    val chosen = state.mails.filter { it.id in selected }
    val toggle = { mail: Mail -> selected = if (mail.id in selected) selected - mail.id else selected + mail.id }
    BackHandler(chosen.isNotEmpty()) { selected = emptyList() }
    var emptying by rememberSaveable { mutableStateOf(false) }
    // A new one for each view, so it starts at the top and its rows don't mix with those of the last one.
    val list = rememberSaveable(state.view, saver = LazyListState.Saver) { LazyListState() }
    val shownList by rememberUpdatedState(list)
    val bar = remember { SlidingBar { shownList } }
    val pinned = searching || chosen.isNotEmpty()
    LaunchedEffect(pinned) {
        if (pinned) bar.settle(show = true) else snapshotFlow { shownList.isScrollInProgress }.collectLatest { if (!it) bar.settle() }
    }

    // While nothing moves, because it takes a moment.
    val sheets = LocalSheets.current
    LaunchedEffect(sheets) {
        snapshotFlow { shownList.isScrollInProgress }.collectLatest {
            if (it) return@collectLatest
            delay(500)
            sheets?.warm()
        }
    }
    // These stay the same for the rows, or each change would make all of them again.
    val hold by rememberUpdatedState(toggle)
    val tap by rememberUpdatedState { mail: Mail, row: Origin ->
        // Or the keyboard would stay open over the mail.
        focus.clearFocus()
        if (chosen.isEmpty()) onOpen(mail, row) else toggle(mail)
    }

    if (emptying) Confirm(stringResource(R.string.empty_trash_title), stringResource(R.string.empty_trash_about), stringResource(R.string.delete_for_good), { emptying = false }) { vm.emptyTrash() }

    ModalNavigationDrawer(
        drawerState = drawer,
        gesturesEnabled = chosen.isEmpty(),
        drawerContent = {
            ModalDrawerSheet(drawer, Modifier.width(300.dp)) {
                // Stays while the rest scrolls, so the settings are always in reach.
                DrawerHeader(state) {
                    onSettings()
                    scope.launch { drawer.close() }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
                    state.folders.forEachIndexed { i, folder ->
                        // Sets the trash and spam apart from the rest.
                        if (folder.isJunk && i > 0 && !state.folders[i - 1].isJunk) Spacer(Modifier.height(20.dp))
                        val selected = folder.id == state.folder?.id
                        DrawerItem(
                            folder.name, folder.icon(selected), selected, Modifier.padding(start = 16.dp * folder.level.coerceIn(0, 4)),
                            count = when {
                                folder.isJunk -> folder.count
                                // Centrum already counts those that replace one of its own.
                                folder.system == DRAFTS -> folder.count + vm.drafts.count { it.original == null }
                                else -> folder.unread
                            },
                            quiet = folder.isJunk || folder.system == DRAFTS,
                        ) {
                            typed = ""
                            vm.openFolder(folder)
                            if (selected) scope.launch { list.scrollToItem(0) }
                            scope.launch { drawer.close() }
                        }
                    }
                    Row(Modifier.padding(start = 16.dp, end = 12.dp, top = 28.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.labels), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f).semantics { heading() },
                        )
                        SmallIcon(R.drawable.ic_edit_outline, stringResource(R.string.manage_labels)) {
                            onLabels()
                            scope.launch { drawer.close() }
                        }
                    }
                    state.labels.forEach { label ->
                        val selected = label.id == state.label?.id
                        DrawerItem(label.name, R.drawable.ic_label, selected, tint = label.tint) {
                            typed = ""
                            vm.openLabel(label)
                            if (selected) scope.launch { list.scrollToItem(0) }
                            scope.launch { drawer.close() }
                        }
                    }
                }
            }
        },
    ) {
        Scaffold(floatingActionButton = {
            AnimatedVisibility(chosen.isEmpty(), enter = scaleIn(), exit = scaleOut()) {
                val button = remember { Origin(button = true) }
                FloatingActionButton(onClick = {
                    focus.clearFocus()
                    onWrite(button)
                }, modifier = button.mark()) { Icon(painterResource(R.drawable.ic_edit), contentDescription = stringResource(R.string.write)) }
            }
        }, topBar = {
            Box {
                val status = WindowInsets.statusBars
                val density = LocalDensity.current
                // A surface, so that taps next to the search don't reach the mail below.
                Surface(Modifier.onSizeChanged { bar.reach = (it.height - status.getTop(density)).toFloat() }.graphicsLayer { translationY = -bar.away }) {
                    Crossfade(chosen.isNotEmpty()) { selecting ->
                        if (selecting) {
                            // While it fades out, a second tap must not do the same again.
                            Box(if (chosen.isEmpty()) Modifier.ignoreTouches() else Modifier) {
                                lastOf(chosen.ifEmpty { null })?.let { mails -> SelectionBar(mails, state, vm) { selected = emptyList() } }
                            }
                        } else SearchBar(
                            typed, onType = { typed = it }, hint = stringResource(if (state.label == null) R.string.search_folder else R.string.search_label),
                            active = searching || typed.isNotEmpty(), onFocus = { searching = it },
                            onMenu = {
                                focus.clearFocus()
                                scope.launch { drawer.open() }
                            },
                            onSearch = {
                                focus.clearFocus()
                                vm.search(typed.trim())
                            },
                            onClose = endSearch,
                        )
                    }
                }
                // Keeps the bar and the mail out of the status bar.
                val color = if (chosen.isEmpty()) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceContainerHighest
                Spacer(Modifier.fillMaxWidth().windowInsetsTopHeight(status).drawBehind { if (bar.away > 0f) drawRect(color) })
            }
        }) { padding ->
            val top = padding.calculateTopPadding()
            val pull = rememberPullToRefreshState()
            val spinning = state.loading && !state.updating
            PullToRefreshBox(
                isRefreshing = spinning, onRefresh = { vm.refresh(fresh = true); vm.check() }, state = pull, modifier = Modifier.fillMaxSize(),
                indicator = { PullToRefreshDefaults.Indicator(pull, isRefreshing = spinning, modifier = Modifier.align(Alignment.TopCenter).padding(top = top)) },
            ) {
                LazyColumn(
                    Modifier.fillMaxSize().then(if (pinned) Modifier else Modifier.nestedScroll(bar)), list,
                    contentPadding = PaddingValues(top = top, bottom = padding.calculateBottomPadding() + 88.dp),
                ) {
                    (state.label?.name ?: state.folder?.name)?.let { name ->
                        item(key = "name") {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    name, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f).padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() },
                                )
                                // Not in a search, where it would look like it only deletes what was found.
                                if (state.folder?.system == TRASH && state.search.isEmpty() && state.mails.isNotEmpty()) TextButton(
                                    onClick = { emptying = true }, enabled = chosen.isEmpty() && !state.loading, modifier = Modifier.padding(end = 4.dp),
                                ) { Text(stringResource(R.string.empty_trash)) }
                            }
                        }
                    }
                    state.offered?.let { version ->
                        item(key = "update") { UpdatePill(version, state.fetchingUpdate, enabled = chosen.isEmpty(), Modifier.animateItem(), vm::installUpdate, vm::declineUpdate) }
                    }
                    if (state.toReview > 0) item(key = "suspects") {
                        SuspectsPill(state.toReview, enabled = chosen.isEmpty(), Modifier.animateItem()) {
                            focus.clearFocus()
                            onSuspects()
                        }
                    }
                    // There before its newest mail is known, so the list doesn't jump.
                    val bulk = if (state.folder?.system == INBOX && state.search.isEmpty()) state.folders.firstOrNull { it.system == BULK } else null
                    if (bulk != null) item(key = "bulk") {
                        BulkRow(bulk, state.bulk, enabled = chosen.isEmpty()) {
                            focus.clearFocus()
                            vm.openFolder(bulk)
                        }
                    }
                    val drafts = if (state.folder?.system == DRAFTS && state.search.isEmpty()) vm.drafts else emptyList()
                    items(drafts, key = { "draft ${it.id}" }) { kept ->
                        MailRow(kept.mail, toMe = false, Modifier.animateItem(), note = stringResource(R.string.only_on_phone)) {
                            focus.clearFocus()
                            vm.continueDraft(kept)
                        }
                    }
                    // Only the newer version on this phone.
                    val replaced = drafts.mapNotNull { it.original }
                    val mails = if (replaced.isEmpty()) state.mails else state.mails.filter { it.id !in replaced }
                    if (mails.isEmpty() && drafts.isEmpty() && !state.loading) item {
                        Text(
                            stringResource(if (state.search.isEmpty()) R.string.nothing_here else R.string.nothing_found),
                            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(64.dp),
                        )
                    }
                    items(mails, key = { it.id }) { mail ->
                        MailRow(
                            mail, toMe = state.folderOf(mail)?.system !in setOf(SENT, DRAFTS), Modifier.animateItem(), labels = state.labelsOf(mail),
                            logos = if (state.showsLogo(mail)) vm.logos else null,
                            // In the spam folder it would be on every mail.
                            suspect = !state.isSpam(mail) && state.isSuspect(mail),
                            selected = if (chosen.isEmpty()) null else mail.id in selected, onLongClick = { hold(mail) },
                        ) { row -> tap(mail, row) }
                    }
                    if (state.more) item(key = "more") {
                        // A refresh stops what was loading, so it has to start again.
                        LaunchedEffect(state.mails.size, state.refreshes) { vm.loadMore() }
                        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp)) }
                    }
                }
                list.scrollIndicatorState?.let {
                    Box(Modifier.matchParentSize().padding(top = top, bottom = padding.calculateBottomPadding()).nonInteractiveScrollbar(it, Orientation.Vertical))
                }
            }
        }
    }
}

/** Moves the top bar out when the list scrolls down, and back in when it scrolls up. */
private class SlidingBar(private val list: () -> LazyListState) : NestedScrollConnection {
    /** How far the bar can go, in pixels. */
    var reach by mutableFloatStateOf(0f)
    private var moved by mutableFloatStateOf(0f)

    /** Never further than the list at its start, or there would be a gap, for example in another folder. */
    val away get() = list().let { if (it.firstVisibleItemIndex == 0) minOf(moved, it.firstVisibleItemScrollOffset.toFloat()) else moved }.coerceIn(0f, reach)

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        moved = (away - consumed.y).coerceIn(0f, reach)
        return Offset.Zero
    }

    /** Doesn't leave the bar cut in half. */
    suspend fun settle(show: Boolean = away < reach / 2) = animate(away, if (show) 0f else reach) { value, _ -> moved = value }
}

/** Always there while the list is at its start, so a tap is enough to type. [active] shows the button that ends the search. */
@Composable
private fun SearchBar(
    text: String, onType: (String) -> Unit, hint: String, active: Boolean,
    onFocus: (Boolean) -> Unit, onMenu: () -> Unit, onSearch: () -> Unit, onClose: () -> Unit,
) = TextField(
    text, onValueChange = onType, placeholder = { Text(hint) }, singleLine = true, shape = CircleShape,
    leadingIcon = { SmallIcon(R.drawable.ic_menu, stringResource(R.string.folders), onMenu) },
    trailingIcon = if (active) ({ SmallIcon(R.drawable.ic_close, stringResource(R.string.close_search), onClose) }) else null,
    colors = TextFieldDefaults.colors(
        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh, unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
    ),
    textStyle = MaterialTheme.typography.bodyLarge,
    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
    keyboardActions = KeyboardActions(onSearch = { onSearch() }),
    // As high as the bar for selected mails, so the list doesn't jump.
    modifier = Modifier.statusBarsPadding().padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().onFocusChanged { onFocus(it.isFocused) },
)

/** What can be done with the [chosen] mails, instead of the usual top bar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectionBar(chosen: List<Mail>, state: MailState, vm: MailViewModel, onClose: () -> Unit) {
    val systems = chosen.map { state.folderOf(it)?.system }
    val act = { action: (List<Mail>) -> Unit ->
        action(chosen)
        onClose()
    }
    TopAppBar(
        title = { Text("${chosen.size}") },
        navigationIcon = { SmallIcon(R.drawable.ic_close, stringResource(R.string.clear_selection), onClose) },
        actions = {
            if (chosen.any { !it.seen }) SmallIcon(R.drawable.ic_mail_open, stringResource(R.string.mark_read)) { act { vm.mark(it, read = true) } }
            else SmallIcon(R.drawable.ic_mail_outline, stringResource(R.string.mark_unread)) { act { vm.mark(it, read = false) } }
            LabelButton(chosen, state, vm)
            // The user's own mail must not teach the filter.
            if (systems.all { it == SPAM }) TextButton(onClick = { act { vm.notSpam(it, moved = true) } }) { Text(stringResource(R.string.not_spam)) }
            else if (SENT !in systems && SPAM !in systems) SmallIcon(R.drawable.ic_spam_outline, stringResource(R.string.move_to_spam)) { act { vm.spam(it) } }
            if (TRASH !in systems) SmallIcon(R.drawable.ic_delete_outline, stringResource(R.string.move_to_trash)) { act { vm.delete(it) } }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
    )
}

private val Folder.isJunk get() = system == TRASH || system == SPAM

private fun Folder.icon(filled: Boolean) = when (system) {
    INBOX -> if (filled) R.drawable.ic_mail else R.drawable.ic_mail_outline
    TRASH -> if (filled) R.drawable.ic_delete else R.drawable.ic_delete_outline
    SPAM -> if (filled) R.drawable.ic_spam else R.drawable.ic_spam_outline
    BULK -> if (filled) R.drawable.ic_inbox else R.drawable.ic_inbox_outline
    SENT -> if (filled) R.drawable.ic_send else R.drawable.ic_send_outline
    DRAFTS -> if (filled) R.drawable.ic_edit else R.drawable.ic_edit_outline
    else -> if (filled) R.drawable.ic_folder else R.drawable.ic_folder_outline
}

/** Whose mail this is, and how full the mailbox is. */
@Composable
private fun ColumnScope.DrawerHeader(state: MailState, onSettings: () -> Unit) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.padding(start = 28.dp, end = 16.dp, top = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(colorResource(R.color.launcher_background)), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_logo), contentDescription = null, tint = ORANGE)
        }
        Column(Modifier.weight(1f)) {
            Text("Ohnisko", style = MaterialTheme.typography.titleMedium)
            Text(state.email, style = MaterialTheme.typography.bodySmall, color = quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onSettings, modifier = Modifier.size(48.dp)) {
            Icon(painterResource(R.drawable.ic_settings), contentDescription = stringResource(R.string.settings), tint = quiet, modifier = Modifier.size(26.dp))
        }
    }
    state.storage?.takeIf { it.max > 0 }?.let {
        LinearProgressIndicator(
            progress = { (it.used.toFloat() / it.max).coerceIn(0f, 1f) }, drawStopIndicator = {},
            modifier = Modifier.padding(start = 28.dp, end = 28.dp, top = 12.dp).fillMaxWidth().clearAndSetSemantics {},
        )
        Text(
            stringResource(R.string.storage_used, fileSize(it.used), fileSize(it.max)), style = MaterialTheme.typography.labelSmall, color = quiet,
            modifier = Modifier.padding(start = 28.dp, top = 6.dp),
        )
    }
    Spacer(Modifier.height(16.dp))
}

/** [quiet] is for a [count] that needs no attention. */
@Composable
private fun DrawerItem(
    name: String, icon: Int, selected: Boolean, modifier: Modifier = Modifier,
    count: Int = 0, quiet: Boolean = false, tint: Color? = null, onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    NavigationDrawerItem(
        label = { Text(name, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        selected = selected,
        icon = { Icon(painterResource(icon), contentDescription = null, tint = tint ?: if (selected) colors.primary else colors.onSurfaceVariant, modifier = Modifier.size(22.dp)) },
        badge = if (count > 0) ({
            Text(
                "$count", style = MaterialTheme.typography.labelMedium, fontWeight = if (quiet) FontWeight.Normal else FontWeight.Bold,
                color = if (selected) colors.onSecondaryContainer else if (quiet) colors.onSurfaceVariant else colors.primary,
            )
        }) else null,
        onClick = onClick,
        modifier = modifier.height(48.dp),
    )
}

/** The logo of [person], or their first letter. No [logos] means none may be shown. A [suspect] gets a warning instead. */
@Composable
fun Avatar(person: Person, logos: Logos?, strong: Boolean = false, checked: Boolean = false, suspect: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val domain = if (logos == null) null else logoDomain(person.email)
    val logo by produceState(if (domain == null) null else logos?.known(domain), logos, domain) { value = if (logos == null || domain == null) null else logos.get(domain) }
    val check by animateFloatAsState(if (checked) 1f else 0f)
    Box(
        Modifier.size(40.dp).clip(CircleShape).background(if (suspect) colors.errorContainer else logo?.background ?: if (strong) colors.primaryContainer else colors.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        if (suspect) Icon(painterResource(R.drawable.ic_warning), contentDescription = stringResource(R.string.suspected_spam), tint = colors.onErrorContainer, modifier = Modifier.size(20.dp))
        else logo?.let {
            Image(it.image, contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.requiredSize(40.dp * it.width, 40.dp * it.height))
        } ?: Text(
            person.label.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?",
            color = if (strong) colors.onPrimaryContainer else colors.onSurfaceVariant, style = MaterialTheme.typography.titleMedium,
        )
        // Grows over the rest.
        if (check > 0f) Box(Modifier.matchParentSize().scale(check).background(colors.primary, CircleShape), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = colors.onPrimary)
        }
    }
}

/** Leads to the [count] mails that the filter would have moved. */
@Composable
private fun SuspectsPill(count: Int, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick, modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth(), enabled,
        shape = CircleShape, color = colors.errorContainer, contentColor = colors.onErrorContainer,
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_warning), contentDescription = null, modifier = Modifier.size(18.dp))
            Text(stringResource(R.string.suspects_count, count), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(stringResource(R.string.review), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        }
    }
}

/** Offers the new [version] of the app. */
@Composable
private fun UpdatePill(version: String, fetching: Boolean, enabled: Boolean, modifier: Modifier, onInstall: () -> Unit, onDecline: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onInstall, modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth(), enabled && !fetching,
        shape = CircleShape, color = colors.secondaryContainer, contentColor = colors.onSecondaryContainer,
    ) {
        Row(Modifier.heightIn(min = 40.dp).padding(start = 16.dp, end = if (fetching) 16.dp else 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_download), contentDescription = null, modifier = Modifier.size(18.dp))
            Text(stringResource(if (fetching) R.string.update_loading else R.string.update_ready, version), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            if (fetching) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else {
                Text(stringResource(R.string.update_install), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                SmallIcon(R.drawable.ic_close, stringResource(R.string.not_now), onDecline)
            }
        }
    }
}

/** Leads to the [folder] with newsletters, and shows its [newest] mail. */
@Composable
private fun BulkRow(folder: Folder, newest: Mail?, enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val weight = if (folder.unread > 0) FontWeight.Bold else FontWeight.Normal
    Row(
        Modifier.fillMaxWidth().clickable(enabled, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { Icon(painterResource(folder.icon(false)), contentDescription = null, tint = colors.onSurfaceVariant) }
        Column(Modifier.weight(1f)) {
            Text(folder.name, fontWeight = weight, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                newest?.let { "${it.from.label.ifEmpty { stringResource(R.string.unknown_sender) }}: ${it.subject.ifBlank { stringResource(R.string.no_subject) }}" }.orEmpty(),
                color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (folder.unread > 0) Text(
            pluralStringResource(R.plurals.unread_count, folder.unread, folder.unread), color = colors.onPrimaryContainer, style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.background(colors.primaryContainer, CircleShape).padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

/** [selected] is null while nothing is being selected. With a [note] it is part of a card, so unread mail gets no background. */
@Composable
fun MailRow(
    mail: Mail, toMe: Boolean = true, modifier: Modifier = Modifier, note: String? = null, labels: List<Label> = emptyList(), logos: Logos? = null,
    suspect: Boolean = false, selected: Boolean? = null, onLongClick: (() -> Unit)? = null, onClick: (Origin) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val row = remember { Origin() }
    val tint = if (mail.seen || note != null) Color.Transparent else ORANGE.copy(alpha = 0.08f)
    SideEffect {
        row.look = {
            Box(Modifier.background(if (note == null) colors.surface else colors.surfaceContainer).background(tint)) {
                RowContent(mail, toMe, note, labels, logos, suspect, checked = false) { Modifier.leaves(it) }
            }
        }
    }
    val status = stringResource(if (mail.seen) R.string.read else R.string.unread)
    Box(
        modifier.then(row.mark()).background(if (selected == true) colors.secondaryContainer else tint)
            .combinedClickable(onLongClickLabel = stringResource(R.string.select), onLongClick = onLongClick, onClick = { onClick(row) })
            .semantics {
                stateDescription = status
                if (selected != null) this.selected = selected
            },
    ) { RowContent(mail, toMe, note, labels, logos, suspect, checked = selected == true) { row.mark(it) } }
}

/** [part] is for what has its own place in the open mail. */
@Composable
private fun RowContent(mail: Mail, toMe: Boolean, note: String?, labels: List<Label>, logos: Logos?, suspect: Boolean, checked: Boolean, part: @Composable (String) -> Modifier) {
    val colors = MaterialTheme.colorScheme
    val person = if (toMe) mail.from else mail.to.firstOrNull() ?: mail.from
    val weight = if (mail.seen) FontWeight.Normal else FontWeight.Bold
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(part("avatar")) { Avatar(person, logos, strong = !mail.seen, checked = checked, suspect = suspect) }
        Column(Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(person.label.ifEmpty { stringResource(if (toMe) R.string.unknown_sender else R.string.nobody_yet) }, fontWeight = weight, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).then(part("person")))
                labels.forEach { Icon(painterResource(R.drawable.ic_label), contentDescription = it.name, tint = it.tint, modifier = Modifier.size(16.dp)) }
                if (mail.attachments) Icon(painterResource(R.drawable.ic_attachment), contentDescription = stringResource(R.string.has_attachment), tint = colors.onSurfaceVariant, modifier = Modifier.size(16.dp))
                Text(shortTime(mail.time), fontWeight = weight, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant, modifier = part("time"))
            }
            // Together, so the title doesn't run into the rest when it moves.
            Column(part("subject")) {
                Text(mail.subject.ifBlank { stringResource(R.string.no_subject) }, fontWeight = weight, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (mail.preview.isNotBlank()) {
                    Text(preview(mail), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (note != null) Text(note, color = colors.tertiary, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** The times change when a new day starts. */
val LocalToday = compositionLocalOf<LocalDate?> { null }

@Composable
fun shortTime(time: Long): String {
    val context = LocalContext.current
    return remember(time, LocalToday.current, context) {
        DateUtils.formatDateTime(context, time, if (DateUtils.isToday(time)) DateUtils.FORMAT_SHOW_TIME else DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH)
    }
}
