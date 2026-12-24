package dev.centrumum

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** The suspects in the inbox, and all settings. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilterScreen(state: MailState, vm: MailViewModel, onClose: () -> Unit) {
    var signingOut by remember { mutableStateOf(false) }
    var marking by remember { mutableStateOf(false) }
    val suspects = state.caught
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    PredictiveBack(onClose) { modifier ->
        Scaffold(modifier, topBar = {
            TopAppBar(title = { Text("Spam filter and settings") }, navigationIcon = { SmallIcon(R.drawable.ic_back, "Back", onClose) })
        }) { padding ->
            LazyColumn(contentPadding = padding) {
                item {
                    ListItem(
                        headlineContent = { Text("Move spam automatically") },
                        supportingContent = {
                            Text(
                                if (state.moveSpam) "New spam goes to the spam folder without a notification. Look there for mistakes now and then."
                                else "Trial: suspected spam stays in the inbox, with only a silent notification. Turn this on once the suspects below look right.",
                            )
                        },
                        trailingContent = { Switch(state.moveSpam, onCheckedChange = null) },
                        modifier = Modifier.toggleable(state.moveSpam, role = Role.Switch, onValueChange = vm::setMoveSpam),
                    )
                    Text(
                        if (state.lastCheck == 0L) "Not checked yet" else "Last checked " + DateUtils.getRelativeTimeSpanString(state.lastCheck),
                        color = quiet, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
                item {
                    TextButton(onClick = vm::checkOlder, enabled = state.older == null, modifier = Modifier.padding(horizontal = 4.dp)) {
                        Text(if (state.older == null) "Check older mail" else "Checking older mail… ${state.older}")
                    }
                    Text(
                        "Looks through the whole inbox once and lists suspects below. It moves nothing.",
                        color = quiet, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
                item(key = "suspects") {
                    Heading("Suspected spam, still in the inbox (${suspects.size})")
                    if (suspects.isEmpty()) Text("None", color = quiet, modifier = Modifier.padding(horizontal = 16.dp))
                    if (suspects.size > 1) FilledTonalButton(onClick = { marking = true }, modifier = Modifier.padding(horizontal = 16.dp)) {
                        Text("Mark all ${suspects.size} as spam")
                    }
                }
                items(suspects, key = { it.mail.id }) { CaughtRow(it, vm, Modifier.animateItem()) }
                item {
                    Heading("Pictures")
                    ListItem(
                        headlineContent = { Text("Always show pictures") },
                        supportingContent = {
                            Text(
                                if (state.allPictures) "In all mail except spam. Senders can see when you open their mail, and your IP address."
                                else "Only from senders you allow, with \"Show pictures\" in their mail.",
                            )
                        },
                        trailingContent = { Switch(state.allPictures, onCheckedChange = null) },
                        modifier = Modifier.toggleable(state.allPictures, role = Role.Switch, onValueChange = vm::setAllPictures),
                    )
                    ListItem(
                        headlineContent = { Text("Show sender logos") },
                        supportingContent = { Text("Website icons from DuckDuckGo, which then sees the domains that write to you, but no addresses or mail. Never for suspected spam.") },
                        trailingContent = { Switch(state.logos, onCheckedChange = null) },
                        modifier = Modifier.toggleable(state.logos, role = Role.Switch, onValueChange = vm::setLogos),
                    )
                }
                item {
                    TextButton(onClick = { signingOut = true }, modifier = Modifier.padding(horizontal = 4.dp, vertical = 24.dp)) { Text("Sign out of ${state.email}") }
                    Text("Centrumum ${BuildConfig.VERSION_NAME}", color = quiet, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
                }
            }
        }
    }
    if (marking) Confirm("Mark ${suspects.size} mails as spam?", "They move to the spam folder. You can undo it there one by one.", "Mark as spam", { marking = false }) { vm.spam(suspects.map { it.mail }) }
    if (signingOut) Confirm("Sign out?", "This also deletes what the filter learned on this phone. Your mail stays on Centrum.", "Sign out", { signingOut = false }) {
        onClose()
        vm.signOut()
    }
}

@Composable
private fun Heading(text: String) = Text(
    text, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall,
    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp).semantics { heading() },
)

@Composable
private fun CaughtRow(caught: Caught, vm: MailViewModel, modifier: Modifier) = Column(modifier) {
    MailRow(caught.mail, note = caught.reason) { vm.open(caught.mail) }
    Row(Modifier.padding(start = 60.dp)) {
        TextButton(onClick = { vm.notSpam(listOf(caught.mail), moved = false) }) { Text("Not spam") }
        TextButton(onClick = { vm.spam(listOf(caught.mail)) }) { Text("Mark as spam") }
    }
}

@Composable
private fun Confirm(title: String, text: String, action: String, onClose: () -> Unit, onConfirm: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text(title) },
    text = { Text(text) },
    confirmButton = {
        TextButton(onClick = {
            onClose()
            onConfirm()
        }) { Text(action) }
    },
    dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
)
