package dev.centrumum

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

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
        if (state.signedIn) Pages(state, vm) else SignIn(state, vm::signIn)
        Box(Modifier.fillMaxSize().imePadding().padding(bottom = 104.dp), contentAlignment = Alignment.BottomCenter) { SnackbarHost(snackbar) }
    }
}

/** All pages, each above the ones before it. */
@Composable
private fun Pages(state: MailState, vm: MailViewModel) {
    // Forgotten when signed out, so signing in again starts with the list.
    var settings by rememberSaveable { mutableStateOf(false) }
    var suspects by rememberSaveable { mutableStateOf(false) }
    MailList(vm, state, onSettings = { settings = true })
    if (settings) SettingsScreen(state, vm, onSuspects = { suspects = true }, onClose = { settings = false })
    if (suspects) Suspects(state.caught, vm, onClose = { suspects = false })
    state.open?.let { Reader(it, state, vm) }
    vm.writing?.let { Composer(it, state, vm) }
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
