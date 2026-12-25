package dev.centrumum

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.text.format.DateUtils
import androidx.activity.BackEventCompat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun MailUi(vm: MailViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var settings by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            vm.messageShown()
        }
    }
    val context = LocalContext.current
    LaunchedEffect(state.saved) {
        state.saved?.let {
            val tapped = snackbar.showSnackbar("Saved to Downloads", actionLabel = "Open", duration = SnackbarDuration.Long)
            if (tapped == SnackbarResult.ActionPerformed) try {
                context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(it.uri, it.type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            } catch (_: ActivityNotFoundException) {
                snackbar.showSnackbar("No app on this phone opens ${it.name}")
            }
            vm.savedShown()
        }
    }
    LaunchedEffect(vm.outgoing) {
        if (vm.outgoing == null) return@LaunchedEffect
        // Another message would use up the time to undo.
        snackbar.currentSnackbarData?.dismiss()
        // Goes away by itself once the mail is on its way.
        if (snackbar.showSnackbar("Sending…", actionLabel = "Undo", duration = SnackbarDuration.Indefinite) == SnackbarResult.ActionPerformed) vm.undoSend()
    }
    LaunchedEffect(vm.discarded) {
        if (vm.discarded == null) return@LaunchedEffect
        val tapped = snackbar.showSnackbar("Draft discarded", actionLabel = "Undo", duration = SnackbarDuration.Long)
        if (tapped == SnackbarResult.ActionPerformed) vm.undoDiscard() else vm.discardShown()
    }
    Surface(Modifier.fillMaxSize()) {
        when {
            !state.signedIn -> SignIn(state, vm::signIn)
            else -> {
                MailList(vm, state, onSettings = { settings = true })
                if (settings) FilterScreen(state, vm, onClose = { settings = false })
                state.open?.let { Reader(it, state, vm) }
                vm.writing?.let { Composer(it, state, vm) }
            }
        }
        Box(Modifier.fillMaxSize().imePadding().padding(bottom = 104.dp), contentAlignment = Alignment.BottomCenter) { SnackbarHost(snackbar) }
    }
}

@Composable
private fun SignIn(state: MailState, onSignIn: (String, String) -> Unit) {
    var email by rememberSaveable { mutableStateOf(state.email) }
    // Not rememberTextFieldState, which would hand the password to the system unencrypted.
    val password = remember { TextFieldState() }
    val ready = '@' in email && password.text.isNotEmpty() && !state.loading
    val submit = { if (ready) onSignIn(email, password.text.toString()) }
    Column(
        Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 96.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(painterResource(R.drawable.ic_mail), contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(56.dp))
        Text("Centrumum", style = MaterialTheme.typography.headlineLarge)
        Text(
            "Sign in with your Centrum account. The password is stored encrypted on this phone and only sent to Centrum.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 420.dp),
        )
        OutlinedTextField(
            email, onValueChange = { email = it }, label = { Text("Email") }, singleLine = true,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
        )
        OutlinedSecureTextField(
            password, label = { Text("Password") },
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            onKeyboardAction = { submit() },
            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
        )
        Button(onClick = submit, enabled = ready) { Text(if (state.loading) "Signing in…" else "Sign in") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MailList(vm: MailViewModel, state: MailState, onSettings: () -> Unit) {
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) { if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS) }
    // Catches up on what arrived since the last look.
    LifecycleStartEffect(Unit) {
        if (System.currentTimeMillis() - state.lastCheck > 60_000 && state.lastCheck > 0) {
            vm.refresh()
            vm.check()
        }
        onStopOrDispose {}
    }
    var typed by rememberSaveable(state.search) { mutableStateOf(state.search) }
    var searching by remember { mutableStateOf(false) }
    val endSearch = {
        typed = ""
        focus.clearFocus()
        if (state.search.isNotEmpty()) vm.search("")
    }
    BackHandler(searching || state.search.isNotEmpty(), endSearch)
    var selected by rememberSaveable(state.folder?.id, state.label?.id, state.search) { mutableStateOf(emptyList<String>()) }
    // Mail that is gone after a refresh is no longer selected.
    val chosen = state.mails.filter { it.id in selected }
    val toggle = { mail: Mail -> selected = if (mail.id in selected) selected - mail.id else selected + mail.id }
    BackHandler(chosen.isNotEmpty()) { selected = emptyList() }
    BackHandler(drawer.isOpen) { scope.launch { drawer.close() } }

    ModalNavigationDrawer(
        drawerState = drawer,
        gesturesEnabled = chosen.isEmpty(),
        drawerContent = {
            ModalDrawerSheet(drawer, Modifier.width(300.dp)) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp)) {
                    DrawerHeader(state)
                    state.folders.forEachIndexed { i, folder ->
                        // Sets the trash and spam apart from the rest.
                        if (folder.isJunk && i > 0 && !state.folders[i - 1].isJunk) Spacer(Modifier.height(12.dp))
                        val selected = folder.id == state.folder?.id
                        DrawerItem(
                            folder.name, folder.icon(selected), selected, Modifier.padding(start = 16.dp * folder.level.coerceIn(0, 4)),
                            unread = folder.unread, quiet = folder.isJunk,
                        ) {
                            typed = ""
                            vm.openFolder(folder)
                            scope.launch { drawer.close() }
                        }
                    }
                    if (state.labels.isNotEmpty()) Text(
                        "Labels", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 8.dp).semantics { heading() },
                    )
                    state.labels.forEach { label ->
                        DrawerItem(label.name, R.drawable.ic_label, label.id == state.label?.id, tint = label.tint) {
                            typed = ""
                            vm.openLabel(label)
                            scope.launch { drawer.close() }
                        }
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
                    DrawerItem("Settings", R.drawable.ic_settings, selected = false) {
                        onSettings()
                        scope.launch { drawer.close() }
                    }
                }
            }
        },
    ) {
        Scaffold(floatingActionButton = {
            if (chosen.isEmpty()) FloatingActionButton(onClick = {
                focus.clearFocus()
                vm.write()
            }) { Icon(painterResource(R.drawable.ic_edit), contentDescription = "Write") }
        }, topBar = {
            if (chosen.isNotEmpty()) SelectionBar(chosen, state, vm) { selected = emptyList() } else SearchBar(
                typed, onType = { typed = it }, hint = if (state.label == null) "Search this folder" else "Search this label",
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
        }) { padding ->
            PullToRefreshBox(isRefreshing = state.loading, onRefresh = { vm.refresh(); vm.check() }, modifier = Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = padding.calculateBottomPadding() + 88.dp)) {
                    (state.label?.name ?: state.folder?.name)?.let { name ->
                        item(key = "name") {
                            Text(
                                name, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() },
                            )
                        }
                    }
                    val drafts = if (state.folder?.system == DRAFTS && state.search.isEmpty()) vm.drafts else emptyList()
                    items(drafts, key = { "draft ${it.id}" }) { kept ->
                        MailRow(kept.mail, toMe = false, Modifier.animateItem(), note = "Only on this phone") {
                            focus.clearFocus()
                            vm.continueDraft(kept)
                        }
                    }
                    if (state.mails.isEmpty() && drafts.isEmpty() && !state.loading) item {
                        Text(
                            if (state.search.isEmpty()) "Nothing here" else "Nothing found",
                            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(64.dp),
                        )
                    }
                    items(state.mails, key = { it.id }) { mail ->
                        MailRow(
                            mail, toMe = state.folderOf(mail)?.system !in setOf(SENT, DRAFTS), Modifier.animateItem(), labels = state.labelsOf(mail),
                            logos = if (state.showsLogo(mail)) vm.logos else null,
                            selected = if (chosen.isEmpty()) null else mail.id in selected, onLongClick = { toggle(mail) },
                        ) {
                            // Or the keyboard would stay open over the mail.
                            focus.clearFocus()
                            if (chosen.isEmpty()) vm.open(mail) else toggle(mail)
                        }
                    }
                    if (state.more) item(key = "more") {
                        LaunchedEffect(state.mails.size) { vm.loadMore() }
                        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp)) }
                    }
                }
            }
        }
    }
}

/** Always there, so a tap is enough to type. [active] shows the button that ends the search. */
@Composable
private fun SearchBar(
    text: String, onType: (String) -> Unit, hint: String, active: Boolean,
    onFocus: (Boolean) -> Unit, onMenu: () -> Unit, onSearch: () -> Unit, onClose: () -> Unit,
) = TextField(
    text, onValueChange = onType, placeholder = { Text(hint) }, singleLine = true, shape = CircleShape,
    leadingIcon = { SmallIcon(R.drawable.ic_menu, "Folders", onMenu) },
    trailingIcon = if (active) ({ SmallIcon(R.drawable.ic_close, "Close search", onClose) }) else null,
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
        navigationIcon = { SmallIcon(R.drawable.ic_close, "Clear selection", onClose) },
        actions = {
            if (chosen.any { !it.seen }) SmallIcon(R.drawable.ic_mail_open, "Mark as read") { act { vm.mark(it, read = true) } }
            else SmallIcon(R.drawable.ic_mail_outline, "Mark as unread") { act { vm.mark(it, read = false) } }
            LabelButton(chosen, state, vm)
            // The user's own mail must not teach the filter.
            if (systems.all { it == SPAM }) TextButton(onClick = { act { vm.notSpam(it, moved = true) } }) { Text("Not spam") }
            else if (SENT !in systems && SPAM !in systems) SmallIcon(R.drawable.ic_spam_outline, "Mark as spam") { act { vm.spam(it) } }
            if (TRASH !in systems) SmallIcon(R.drawable.ic_delete_outline, "Move to trash") { act { vm.delete(it) } }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
    )
}

/** Puts labels on [mails] and takes them off. A label is ticked when all of them have it. */
@Composable
fun LabelButton(mails: List<Mail>, state: MailState, vm: MailViewModel) {
    if (state.labels.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    Box {
        SmallIcon(R.drawable.ic_label_outline, "Labels") { open = true }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            state.labels.forEach { label ->
                val on = mails.all { label.id in it.labels }
                DropdownMenuItem(
                    text = { Text(label.name) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_label), contentDescription = null, tint = label.tint) },
                    trailingIcon = if (on) ({ Icon(painterResource(R.drawable.ic_check), contentDescription = null) }) else null,
                    onClick = {
                        open = false
                        vm.setLabel(mails, label, !on)
                    },
                    modifier = Modifier.semantics { selected = on },
                )
            }
        }
    }
}

/** The colours of Centrum's app. */
val Label.tint
    get() = when (color) {
        1 -> Color(0xFFD90B0B)
        2 -> Color(0xFF74C026)
        3 -> Color(0xFFF3B31D)
        4 -> Color(0xFF8F14CC)
        5 -> Color(0xFF595959)
        else -> Color(0xFF335EA6)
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
private fun DrawerHeader(state: MailState) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(ORANGE), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_mail), contentDescription = null, tint = Color.White)
        }
        Column {
            Text("Centrumum", style = MaterialTheme.typography.titleMedium)
            Text(state.email, style = MaterialTheme.typography.bodySmall, color = quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    state.storage?.takeIf { it.max > 0 }?.let {
        LinearProgressIndicator(
            progress = { (it.used.toFloat() / it.max).coerceIn(0f, 1f) }, drawStopIndicator = {},
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp).fillMaxWidth().clearAndSetSemantics {},
        )
        Text(
            "${fileSize(it.used)} of ${fileSize(it.max)} used", style = MaterialTheme.typography.labelSmall, color = quiet,
            modifier = Modifier.padding(start = 16.dp, top = 6.dp),
        )
    }
    Spacer(Modifier.height(16.dp))
}

/** [quiet] is for unread mail that needs no attention. */
@Composable
private fun DrawerItem(
    name: String, icon: Int, selected: Boolean, modifier: Modifier = Modifier,
    unread: Int = 0, quiet: Boolean = false, tint: Color? = null, onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    NavigationDrawerItem(
        label = { Text(name, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        selected = selected,
        icon = { Icon(painterResource(icon), contentDescription = null, tint = tint ?: if (selected) colors.primary else colors.onSurfaceVariant, modifier = Modifier.size(22.dp)) },
        badge = if (unread > 0) ({
            Text(
                "$unread", style = MaterialTheme.typography.labelMedium, fontWeight = if (quiet) FontWeight.Normal else FontWeight.Bold,
                color = if (selected) colors.onSecondaryContainer else if (quiet) colors.onSurfaceVariant else colors.primary,
            )
        }) else null,
        onClick = onClick,
        modifier = modifier.height(48.dp),
    )
}

/** The logo of [person], or their first letter. No [logos] means none may be shown. */
@Composable
fun Avatar(person: Person, logos: Logos?, strong: Boolean = false, checked: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val domain = if (logos == null) null else logoDomain(person.email)
    val logo by produceState<Logo?>(null, logos, domain) { value = if (logos == null || domain == null) null else logos.get(domain) }
    Box(
        Modifier.size(40.dp).clip(CircleShape).background(if (checked) colors.primary else logo?.background ?: if (strong) colors.primaryContainer else colors.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = colors.onPrimary)
        else logo?.let {
            Image(it.image, contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.requiredSize(40.dp * it.width, 40.dp * it.height))
        } ?: Text(
            person.label.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?",
            color = if (strong) colors.onPrimaryContainer else colors.onSurfaceVariant, style = MaterialTheme.typography.titleMedium,
        )
    }
}

/** [selected] is null while nothing is being selected. With a [note] it is part of a card, so unread mail gets no background. */
@Composable
fun MailRow(
    mail: Mail, toMe: Boolean = true, modifier: Modifier = Modifier, note: String? = null, labels: List<Label> = emptyList(), logos: Logos? = null,
    selected: Boolean? = null, onLongClick: (() -> Unit)? = null, onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val person = if (toMe) mail.from else mail.to.firstOrNull() ?: mail.from
    val weight = if (mail.seen) FontWeight.Normal else FontWeight.Bold
    Row(
        modifier.fillMaxWidth().background(if (selected == true) colors.secondaryContainer else if (mail.seen || note != null) Color.Transparent else ORANGE.copy(alpha = 0.08f))
            .combinedClickable(onLongClickLabel = "Select", onLongClick = onLongClick, onClick = onClick)
            .semantics {
                stateDescription = if (mail.seen) "Read" else "Unread"
                if (selected != null) this.selected = selected
            }.padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Avatar(person, logos, strong = !mail.seen, checked = selected == true)
        Column(Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(person.label, fontWeight = weight, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                labels.forEach { Icon(painterResource(R.drawable.ic_label), contentDescription = it.name, tint = it.tint, modifier = Modifier.size(16.dp)) }
                if (mail.attachments) Icon(painterResource(R.drawable.ic_attachment), contentDescription = "Has attachment", tint = colors.onSurfaceVariant, modifier = Modifier.size(16.dp))
                Text(shortTime(mail.time), fontWeight = weight, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            }
            Text(mail.subject.ifBlank { "(no subject)" }, fontWeight = weight, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (mail.preview.isNotBlank()) {
                Text(mail.preview, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (note != null) Text(note, color = colors.tertiary, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun shortTime(time: Long): String {
    val flags = if (DateUtils.isToday(time)) DateUtils.FORMAT_SHOW_TIME else DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH
    return DateUtils.formatDateTime(LocalContext.current, time, flags)
}

/** Shrinks the page while the user swipes back. */
@Composable
fun PredictiveBack(onBack: () -> Unit, content: @Composable (Modifier) -> Unit) {
    val progress = remember { Animatable(0f) }
    var edge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }
    val scope = rememberCoroutineScope()
    PredictiveBackHandler { events ->
        try {
            events.collect {
                edge = it.swipeEdge
                progress.snapTo(it.progress)
            }
            onBack()
            // The page can stay open, for example when a draft couldn't be saved.
            scope.launch { progress.animateTo(0f) }
        } catch (e: CancellationException) {
            scope.launch { progress.animateTo(0f) }
            throw e
        }
    }
    content(
        Modifier.graphicsLayer {
            val scale = 1f - 0.1f * progress.value
            scaleX = scale
            scaleY = scale
            transformOrigin = TransformOrigin(if (edge == BackEventCompat.EDGE_LEFT) 0.8f else 0.2f, 0.5f)
            shape = RoundedCornerShape(32.dp * progress.value.coerceIn(0f, 1f))
            clip = progress.value > 0f
        },
    )
}
