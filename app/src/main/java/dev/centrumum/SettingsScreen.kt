package dev.centrumum

import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** All settings. The [Suspects] have a page of their own, because there can be many. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SettingsScreen(state: MailState, vm: MailViewModel, onSuspects: () -> Unit, onClose: () -> Unit) {
    var signingOut by remember { mutableStateOf(false) }
    Page("Settings", onClose) {
        item {
            Heading("Spam filter")
            val shapes = ListItemDefaults.segmentedShapes(0, 4)
            SettingRow(
                shapes, R.drawable.ic_warning, "Suspected spam",
                when (val count = state.caught.size) {
                    0 -> "None in your inbox"
                    1 -> "1 mail in your inbox"
                    else -> "$count mails in your inbox"
                },
                Modifier.clip(shapes.shape).clickable(onClick = onSuspects),
            ) { Icon(painterResource(R.drawable.ic_next), contentDescription = null) }
            Gap {
                SwitchRow(
                    ListItemDefaults.segmentedShapes(1, 4), R.drawable.ic_spam_outline, "Move spam automatically",
                    if (state.moveSpam) "New spam goes to the spam folder without a notification. Look there for mistakes now and then."
                    else "Off: suspected spam stays in the inbox. Turn this on once the suspects look right.",
                    state.moveSpam, vm::setMoveSpam,
                )
            }
            Gap {
                SettingRow(
                    ListItemDefaults.segmentedShapes(2, 4), R.drawable.ic_search, "Check older mail",
                    state.older?.let { "Checking… $it mails so far" } ?: "Looks through the whole inbox once and lists suspects. Moves nothing.",
                ) { TextButton(onClick = vm::checkOlder, enabled = state.older == null) { Text("Check") } }
            }
            Gap {
                SettingRow(
                    ListItemDefaults.segmentedShapes(3, 4), R.drawable.ic_send_outline, "Share what it learned",
                    "Saves the spam domains and words of spam subjects to Downloads, to send to others. Leaves out whole mails and your name.",
                ) { TextButton(onClick = vm::exportFilter, enabled = !state.exporting) { Text("Share") } }
            }
            Note(if (state.lastCheck == 0L) "New mail not checked yet" else "New mail last checked " + DateUtils.getRelativeTimeSpanString(state.lastCheck).toString().replaceFirstChar { it.lowercase() })
        }
        item {
            Heading("Reading")
            SwitchRow(
                ListItemDefaults.segmentedShapes(0, 1), R.drawable.ic_mail_outline, "Conversations (experimental)",
                "Shows a mail together with its answers, and hides copies of earlier mails behind •••. It goes by the subject and the people, so it can be wrong.",
                state.conversations, vm::setConversations,
            )
        }
        item {
            Heading("Pictures")
            SwitchRow(
                ListItemDefaults.segmentedShapes(0, 2), R.drawable.ic_image, "Always show pictures",
                if (state.allPictures) "In all mail except spam. Senders can see your IP address and when you open their mail."
                else "Off: only from senders you allow with \"Show pictures\" in their mail.",
                state.allPictures, vm::setAllPictures,
            )
            Gap {
                SwitchRow(
                    ListItemDefaults.segmentedShapes(1, 2), R.drawable.ic_web, "Show sender logos",
                    "Website icons from DuckDuckGo. It sees the domains that write to you, but no addresses or mail. Never for suspected spam.",
                    state.logos, vm::setLogos,
                )
            }
        }
        item {
            Heading("Account")
            SettingRow(ListItemDefaults.segmentedShapes(0, 1), R.drawable.ic_person, state.email, "The password is stored encrypted on this phone.") {
                TextButton(onClick = { signingOut = true }) { Text("Sign out") }
            }
            Note("Centrumum ${BuildConfig.VERSION_NAME}")
        }
    }
    if (signingOut) Confirm("Sign out?", "This also deletes your drafts and what the filter learned on this phone. Your other mail stays on Centrum.", "Sign out", { signingOut = false }) {
        onClose()
        vm.signOut()
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun Suspects(suspects: List<Caught>, vm: MailViewModel, onOpen: (Mail, Origin) -> Unit, onClose: () -> Unit) {
    var marking by remember { mutableStateOf(false) }
    Page("Suspected spam", onClose) {
        item(key = "about") {
            Note(if (suspects.isEmpty()) "Nothing in your inbox looks like spam." else "These are still in your inbox. The filter learns from what you decide.")
            if (suspects.size > 1) FilledTonalButton(onClick = { marking = true }, modifier = Modifier.padding(start = 16.dp, top = 12.dp)) { Text("Move all ${suspects.size} to spam") }
            Spacer(Modifier.height(16.dp))
        }
        itemsIndexed(suspects, key = { _, it -> it.mail.id }) { i, caught ->
            Gap(Modifier.animateItem()) { CaughtRow(caught, vm, onOpen, ListItemDefaults.segmentedShapes(i, suspects.size)) }
        }
    }
    if (marking) Confirm("Move ${suspects.size} mails to spam?", "The filter learns from them. You can undo it in the spam folder one by one.", "Move to spam", { marking = false }) { vm.spam(suspects.map { it.mail }) }
}

/** A page with a large title that shrinks when scrolling. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Page(title: String, onClose: () -> Unit, content: LazyListScope.() -> Unit) {
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(Modifier.nestedScroll(scroll.nestedScrollConnection), topBar = {
        LargeFlexibleTopAppBar(title = { Text(title) }, navigationIcon = { SmallIcon(R.drawable.ic_back, "Back", onClose) }, scrollBehavior = scroll)
    }) { padding ->
        val direction = LocalLayoutDirection.current
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = padding.calculateStartPadding(direction) + 16.dp, end = padding.calculateEndPadding(direction) + 16.dp,
                top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 24.dp,
            ),
            content = content,
        )
    }
}

@Composable
private fun Heading(text: String) = Text(
    text, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall,
    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp).semantics { heading() },
)

@Composable
private fun Note(text: String) = Text(
    text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
)

/** Sets a row apart from the one above it in the same group. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Gap(modifier: Modifier = Modifier, row: @Composable () -> Unit) = Column(modifier.padding(top = ListItemDefaults.SegmentedGap)) { row() }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SettingRow(shapes: ListItemShapes, icon: Int, title: String, about: String, modifier: Modifier = Modifier, end: @Composable () -> Unit) = SegmentedListItem(
    shapes = shapes,
    modifier = modifier,
    colors = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    verticalAlignment = Alignment.CenterVertically,
    leadingContent = { Icon(painterResource(icon), contentDescription = null) },
    trailingContent = end,
    supportingContent = { Text(about) },
) { Text(title) }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SwitchRow(shapes: ListItemShapes, icon: Int, title: String, about: String, on: Boolean, onChange: (Boolean) -> Unit) =
    SettingRow(shapes, icon, title, about, Modifier.clip(shapes.shape).toggleable(on, role = Role.Switch, onValueChange = onChange)) {
        Switch(on, onCheckedChange = null, thumbContent = if (!on) null else {
            { Icon(painterResource(R.drawable.ic_check), contentDescription = null, modifier = Modifier.size(SwitchDefaults.IconSize)) }
        })
    }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CaughtRow(caught: Caught, vm: MailViewModel, onOpen: (Mail, Origin) -> Unit, shapes: ListItemShapes) = Surface(shape = shapes.shape, color = MaterialTheme.colorScheme.surfaceContainer) {
    Column {
        MailRow(caught.mail, note = caught.reason) { onOpen(caught.mail, it) }
        Row(Modifier.padding(start = 60.dp)) {
            TextButton(onClick = { vm.notSpam(listOf(caught.mail), moved = false) }) { Text("Not spam") }
            TextButton(onClick = { vm.spam(listOf(caught.mail)) }) { Text("Mark as spam") }
        }
    }
}

@Composable
fun Confirm(title: String, text: String, action: String, onClose: () -> Unit, onConfirm: () -> Unit) = AlertDialog(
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
