package tomasweiss.ohnisko

import android.content.ActivityNotFoundException
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDate

@Composable
fun MailUi(vm: MailViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            vm.messageShown()
        }
    }
    val context = LocalContext.current
    val sheets = remember(context) { Sheets(context, vm::picture) }
    DisposableEffect(sheets) { onDispose { sheets.close() } }
    LifecycleStartEffect(sheets) { onStopOrDispose { sheets.forget() } }
    // Whether the setup ended with going on to the suspects.
    var review by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.signedIn) {
        if (state.signedIn) return@LaunchedEffect
        sheets.forget()
        review = false
    }
    val resources = LocalResources.current
    LaunchedEffect(state.saved) {
        state.saved?.let {
            val tapped = snackbar.showSnackbar(resources.getString(R.string.saved_to_downloads), actionLabel = if (it.opens) resources.getString(R.string.open) else null, duration = if (it.opens) SnackbarDuration.Long else SnackbarDuration.Short)
            if (tapped == SnackbarResult.ActionPerformed) try {
                context.startActivity(viewFile(it))
            } catch (_: ActivityNotFoundException) {
                snackbar.showSnackbar(resources.getString(R.string.no_app, it.name))
            }
            vm.savedShown()
        }
    }
    LaunchedEffect(state.launch) {
        state.launch?.let {
            try {
                context.startActivity(viewFile(it))
            } catch (_: ActivityNotFoundException) {
                snackbar.showSnackbar(resources.getString(R.string.no_app, it.name))
            }
            vm.launched()
        }
    }
    LaunchedEffect(state.installer) {
        state.installer?.let {
            context.startActivity(it)
            vm.installerShown()
        }
    }
    LaunchedEffect(state.export) {
        state.export?.let {
            context.startActivity(shareFile(it))
            vm.exportShown()
        }
    }
    LaunchedEffect(vm.outgoing) {
        if (vm.outgoing == null) return@LaunchedEffect
        // Another message would use up the time to undo.
        snackbar.currentSnackbarData?.dismiss()
        // Goes away by itself once the mail is on its way.
        if (snackbar.showSnackbar(resources.getString(R.string.sending), actionLabel = resources.getString(R.string.undo), duration = SnackbarDuration.Indefinite) == SnackbarResult.ActionPerformed) vm.undoSend()
    }
    LaunchedEffect(vm.discarded) {
        if (vm.discarded == null) return@LaunchedEffect
        val tapped = snackbar.showSnackbar(resources.getString(R.string.draft_discarded), actionLabel = resources.getString(R.string.undo), duration = SnackbarDuration.Long)
        if (tapped == SnackbarResult.ActionPerformed) vm.undoDiscard() else vm.discardShown()
    }
    Surface(Modifier.fillMaxSize()) {
        Crossfade(state.stage) { stage ->
            // The one that fades out stays as it was.
            val shown = lastOf(state.takeIf { it.stage == stage }) ?: return@Crossfade
            when (stage) {
                Stage.SIGNED_OUT -> SignedOut(shown, vm::signIn)
                Stage.SETUP -> Setup(shown, vm) {
                    review = it
                    vm.finishSetup()
                }
                Stage.MAIL -> CompositionLocalProvider(LocalSheets provides sheets, LocalToday provides LocalDate.now()) { Pages(shown, vm, review) }
            }
        }
        state.doubt?.let { DoubtDialog(it, vm) }
        // Above the write button, or both buttons of the setup.
        Box(Modifier.fillMaxSize().imePadding().padding(bottom = if (state.stage == Stage.SETUP) 164.dp else 104.dp), contentAlignment = Alignment.BottomCenter) { SnackbarHost(snackbar) { Message(it) } }
    }
}

private enum class Stage { SIGNED_OUT, SETUP, MAIL }

private val MailState.stage get() = if (!signedIn) Stage.SIGNED_OUT else if (settingUp) Stage.SETUP else Stage.MAIL

/** Material's own snackbar is a wide, almost square bar in the colours of the opposite theme. This one is a pill only as wide as its text. */
@Composable
private fun Message(data: SnackbarData) = Surface(
    // Half the height of one line, so that longer text gets round corners too.
    Modifier.padding(horizontal = 16.dp).widthIn(max = 600.dp), shape = RoundedCornerShape(24.dp),
    color = MaterialTheme.colorScheme.surfaceContainerHighest, contentColor = MaterialTheme.colorScheme.onSurface, shadowElevation = 6.dp,
) {
    val action = data.visuals.actionLabel
    Row(Modifier.heightIn(min = 48.dp).padding(start = 20.dp, end = if (action == null) 20.dp else 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(data.visuals.message, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f, fill = false).padding(vertical = 14.dp))
        if (action != null) TextButton(onClick = data::performAction, modifier = Modifier.padding(start = 4.dp)) { Text(action) }
    }
}

/** All pages, each above the ones before it. To [review] starts with the suspects. */
@Composable
private fun Pages(state: MailState, vm: MailViewModel, review: Boolean) {
    // Forgotten when signed out, so signing in again starts with the list.
    var settings by rememberSaveable { mutableStateOf(false) }
    var labels by rememberSaveable { mutableStateOf(false) }
    var suspects by rememberSaveable { mutableStateOf(review) }
    // What the write button opened. Other mail to write rises from below.
    var written by remember { mutableStateOf<Pair<Writing?, Origin>?>(null) }
    // The mail that was opened, and its row. A notification has none.
    var read by remember { mutableStateOf<Pair<String, Origin>?>(null) }
    val onOpen = { mail: Mail, row: Origin ->
        read = mail.id to row
        vm.open(mail)
    }
    // The card of the file that was opened.
    val card = remember { TappedFile() }
    MailList(vm, state.forList(), onSettings = { settings = true }, onLabels = { labels = true }, onSuspects = { suspects = true }, onOpen = onOpen, onWrite = { button ->
        vm.write()
        written = vm.writing to button
    })
    Layer(state.takeIf { settings }, { settings = false }) { SettingsScreen(it, vm, onSuspects = { suspects = true }, onClose = { settings = false }) }
    Layer(state.takeIf { labels }, { labels = false }) { LabelsScreen(it.labels, vm, onClose = { labels = false }) }
    Layer(state.takeIf { suspects }, { suspects = false }) { Suspects(it.caught, it.older, vm, onOpen, onClose = { suspects = false }) }
    Layer(state.takeIf { it.open != null }, vm::close, from = { now -> read?.takeIf { it.first == now.open?.id }?.second }) { CompositionLocalProvider(LocalTappedFile provides card) { Reader(it.open!!, it, vm) } }
    Layer(state.viewing, vm::closeFile, from = { now -> card.origin.takeIf { card.key == now.key } }) { FileViewer(it, onSave = { vm.download(it) }, onClose = vm::closeFile) }
    Layer(vm.writing, vm::closeWriting, rises = true, from = { now -> written?.takeIf { it.first === now }?.second }) { Composer(it, state, vm) }
}

/** Someone who only has to sign in again already knows the app. */
@Composable
private fun SignedOut(state: MailState, onSignIn: (String, String) -> Unit) {
    var welcomed by rememberSaveable { mutableStateOf(state.email.isNotEmpty()) }
    BackHandler(welcomed && state.email.isEmpty()) { welcomed = false }
    Crossfade(welcomed) { if (it) SignIn(state, onSignIn) else Welcome { welcomed = true } }
}

@Composable
private fun SignIn(state: MailState, onSignIn: (String, String) -> Unit) {
    var email by rememberSaveable { mutableStateOf(state.email) }
    // Not rememberTextFieldState, which would hand the password to the system unencrypted.
    val password = remember { TextFieldState() }
    val ready = '@' in email && password.text.isNotEmpty() && !state.loading
    val focus = LocalFocusManager.current
    var foreign by remember { mutableStateOf<String?>(null) }
    val submit = {
        if (ready) {
            // Or the search field would get it next, and keep the keyboard open.
            focus.clearFocus()
            foreign = foreignDomain(email)
            if (foreign == null) onSignIn(email, password.text.toString())
        }
    }
    foreign?.let { domain ->
        Confirm(stringResource(R.string.foreign_title), stringResource(R.string.foreign_about, domain), stringResource(R.string.foreign_send), { foreign = null }) { onSignIn(email, password.text.toString()) }
    }
    Column(
        Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 96.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(painterResource(R.drawable.ic_logo), contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(56.dp))
        Text("Ohnisko", style = MaterialTheme.typography.headlineLarge)
        Text(
            stringResource(R.string.sign_in_about),
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 420.dp),
        )
        OutlinedTextField(
            email, onValueChange = { email = it }, label = { Text(stringResource(R.string.email)) }, singleLine = true,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
        )
        OutlinedSecureTextField(
            password, label = { Text(stringResource(R.string.password)) },
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            onKeyboardAction = { submit() },
            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
        )
        Button(onClick = submit, enabled = ready) { Text(stringResource(if (state.loading) R.string.signing_in else R.string.sign_in)) }
    }
}

/** Well-known mail that isn't Centrum's, which must not get the password of such an account by mistake. */
private val FOREIGN = setOf(
    "seznam.cz", "email.cz", "post.cz", "azet.sk", "gmail.com", "googlemail.com", "outlook.com", "outlook.cz", "hotmail.com", "live.com", "msn.com",
    "yahoo.com", "icloud.com", "me.com", "mac.com", "proton.me", "protonmail.com", "gmx.com", "gmx.net", "gmx.de", "zoznam.sk",
)

/** The domain of [email] if it surely has no account at Centrum. Companies can have their own domains there, so others are fine. */
internal fun foreignDomain(email: String) = email.trim().lowercase().substringAfterLast('@', "").takeIf { it in FOREIGN }
