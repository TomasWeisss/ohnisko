package dev.centrumum

import android.Manifest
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
    Surface(Modifier.fillMaxSize()) {
        when {
            !state.signedIn -> SignIn(state, vm::signIn)
            else -> {
                MailList(vm, state, onSettings = { settings = true })
                if (settings) FilterScreen(state, vm, onClose = { settings = false })
                state.open?.let { Reader(it, state, vm) }
            }
        }
        Box(Modifier.fillMaxSize().imePadding().padding(bottom = 24.dp), contentAlignment = Alignment.BottomCenter) { SnackbarHost(snackbar) }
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
            ModalDrawerSheet(drawer) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
                    Text("Centrumum", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 16.dp, top = 20.dp))
                    Text(
                        state.email, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 16.dp),
                    )
                    state.storage?.let {
                        Text(
                            "Using ${fileSize(it.used)} of ${fileSize(it.max)}", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 16.dp),
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    state.folders.forEach { folder ->
                        NavigationDrawerItem(
                            label = { Text(folder.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            selected = folder.id == state.folder?.id,
                            icon = { Icon(painterResource(folder.icon), contentDescription = null) },
                            badge = if (folder.unread > 0) ({ Text("${folder.unread}") }) else null,
                            onClick = {
                                typed = ""
                                vm.openFolder(folder)
                                scope.launch { drawer.close() }
                            },
                            modifier = Modifier.padding(start = 16.dp * folder.level.coerceIn(0, 4)),
                        )
                    }
                    if (state.labels.isNotEmpty()) Text(
                        "Labels", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 8.dp),
                    )
                    state.labels.forEach { label ->
                        NavigationDrawerItem(
                            label = { Text(label.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            selected = label.id == state.label?.id,
                            icon = { Icon(painterResource(R.drawable.ic_label), contentDescription = null, tint = label.tint) },
                            onClick = {
                                typed = ""
                                vm.openLabel(label)
                                scope.launch { drawer.close() }
                            },
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    NavigationDrawerItem(
                        label = { Text("Spam filter and settings") }, selected = false,
                        icon = { Icon(painterResource(R.drawable.ic_settings), contentDescription = null) },
                        onClick = {
                            onSettings()
                            scope.launch { drawer.close() }
                        },
                        modifier = Modifier.padding(bottom = 16.dp),
                    )
                }
            }
        },
    ) {
        Scaffold(topBar = {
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
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = padding.calculateBottomPadding() + 16.dp)) {
                    (state.label?.name ?: state.folder?.name)?.let { name ->
                        item(key = "name") {
                            Text(
                                name, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() },
                            )
                        }
                    }
                    if (state.mails.isEmpty() && !state.loading) item {
                        Text(
                            if (state.search.isEmpty()) "Nothing here" else "Nothing found",
                            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(64.dp),
                        )
                    }
                    items(state.mails, key = { it.id }) { mail ->
                        MailRow(
                            mail, toMe = state.folderOf(mail)?.system != SENT, Modifier.animateItem(), labels = state.labelsOf(mail),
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
            else SmallIcon(R.drawable.ic_mail, "Mark as unread") { act { vm.mark(it, read = false) } }
            LabelButton(chosen, state, vm)
            // The user's own mail must not teach the filter.
            if (systems.all { it == SPAM }) TextButton(onClick = { act { vm.notSpam(it, moved = true) } }) { Text("Not spam") }
            else if (SENT !in systems && SPAM !in systems) SmallIcon(R.drawable.ic_bad, "Mark as spam") { act { vm.spam(it) } }
            if (TRASH !in systems) SmallIcon(R.drawable.ic_delete, "Move to trash") { act { vm.delete(it) } }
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
        SmallIcon(R.drawable.ic_label, "Labels") { open = true }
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

private val Folder.icon
    get() = when (system) {
        INBOX -> R.drawable.ic_mail
        TRASH -> R.drawable.ic_delete
        SPAM -> R.drawable.ic_bad
        BULK -> R.drawable.ic_inbox
        SENT -> R.drawable.ic_send
        "drafts" -> R.drawable.ic_edit
        else -> R.drawable.ic_folder
    }

/** [selected] is null while nothing is being selected. */
@Composable
fun MailRow(
    mail: Mail, toMe: Boolean = true, modifier: Modifier = Modifier, note: String? = null, labels: List<Label> = emptyList(), logos: Logos? = null,
    selected: Boolean? = null, onLongClick: (() -> Unit)? = null, onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val person = if (toMe) mail.from else mail.to.firstOrNull() ?: mail.from
    val domain = if (logos == null) null else logoDomain(person.email)
    val logo by produceState<Logo?>(null, logos, domain) { value = if (logos == null || domain == null) null else logos.get(domain) }
    val weight = if (mail.seen) FontWeight.Normal else FontWeight.Bold
    Row(
        modifier.fillMaxWidth().background(if (selected == true) colors.secondaryContainer else Color.Transparent)
            .combinedClickable(onLongClickLabel = "Select", onLongClick = onLongClick, onClick = onClick)
            .semantics {
                stateDescription = if (mail.seen) "Read" else "Unread"
                if (selected != null) this.selected = selected
            }.padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(if (selected == true) colors.primary else logo?.background ?: if (mail.seen) colors.surfaceContainerHighest else colors.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            if (selected == true) Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = colors.onPrimary)
            else logo?.let {
                Image(it.image, contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.requiredSize(40.dp * it.width, 40.dp * it.height))
            } ?: Text(
                person.label.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?",
                color = if (mail.seen) colors.onSurfaceVariant else colors.onPrimaryContainer, style = MaterialTheme.typography.titleMedium,
            )
        }
        Column(Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(person.label, fontWeight = weight, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                labels.forEach { Icon(painterResource(R.drawable.ic_label), contentDescription = it.name, tint = it.tint, modifier = Modifier.size(16.dp)) }
                if (mail.attachments) Icon(painterResource(R.drawable.ic_attachment), contentDescription = "Has attachment", tint = colors.onSurfaceVariant, modifier = Modifier.size(16.dp))
                Text(shortTime(mail.time), style = MaterialTheme.typography.labelMedium, color = if (mail.seen) colors.onSurfaceVariant else colors.primary)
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
