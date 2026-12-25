package dev.centrumum

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect

/** A page to write on, laid out like the mail will look: people, subject, text. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Composer(now: Writing, state: MailState, vm: MailViewModel) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.attach(it) }
    LifecycleStartEffect(now) { onStopOrDispose { vm.keepDraft() } }
    PredictiveBack(vm::closeWriting) { modifier ->
        Scaffold(
            modifier,
            topBar = {
                TopAppBar(
                    title = {},
                    navigationIcon = { SmallIcon(R.drawable.ic_back, "Save and close", vm::closeWriting) },
                    actions = {
                        if (now.ready && !now.busy) {
                            SmallIcon(R.drawable.ic_delete_outline, "Discard", vm::discardDraft)
                            SmallIcon(R.drawable.ic_attachment, "Attach files") { picker.launch(arrayOf("*/*")) }
                        }
                        Button(onClick = vm::send, enabled = now.ready && !now.busy, modifier = Modifier.padding(start = 8.dp, end = 12.dp)) {
                            if (now.busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text("Send")
                        }
                    },
                )
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding).imePadding()) {
                if (now.ready) Page(now, state, vm) else CircularProgressIndicator(Modifier.align(Alignment.Center))
            }
        }
    }
}

@Composable
private fun Page(now: Writing, state: MailState, vm: MailViewModel) {
    val draft = now.draft
    val people = remember { FocusRequester() }
    val text = remember { FocusRequester() }
    LaunchedEffect(Unit) { (if (draft.recipients.isEmpty()) people else text).requestFocus() }
    val matches = if (now.typed.isBlank()) emptyList() else vm.people.filter { person ->
        draft.recipients.none { it.person.email == person.email } &&
            (person.email.startsWith(now.typed.trim(), ignoreCase = true) || " ${person.name}".contains(" ${now.typed.trim()}", ignoreCase = true))
    }.take(6)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            // A tap on the empty part of the page continues the text.
            .pointerInput(now) { detectTapGestures { if (!now.busy) text.requestFocus() } }
            .padding(bottom = 24.dp),
    ) {
        Recipients(now, vm, people)
        if (matches.isNotEmpty()) matches.forEach { person ->
            Row(
                Modifier.fillMaxWidth().clickable(onClickLabel = "Add") {
                    now.typed = ""
                    vm.addRecipients(listOf(person))
                }.padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(person, if (state.logos) vm.logos else null)
                Column {
                    Text(person.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (person.name.isNotBlank()) Text(
                        person.email, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                    )
                }
            }
        }
        Field(
            draft.subject, { now.draft = now.draft.copy(subject = it.replace('\n', ' ')) }, "Subject", MaterialTheme.typography.titleLarge, !now.busy,
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
            KeyboardActions(onNext = { text.requestFocus() }),
        )
        draft.files.forEach { file ->
            Extra(R.drawable.ic_attachment, file.name, fileSize(file.data.size.toLong()), "Remove ${file.name}", !now.busy) {
                now.draft = now.draft.copy(files = now.draft.files - file)
            }
        }
        Field(
            draft.text, { now.draft = now.draft.copy(text = it) }, "Write something", MaterialTheme.typography.bodyLarge, !now.busy,
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).heightIn(min = 160.dp).focusRequester(text),
            KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        )
        if (draft.quote.isNotEmpty()) Extra(R.drawable.ic_mail_outline, "Earlier mail included", "", "Leave out the earlier mail", !now.busy) {
            now.draft = now.draft.copy(quote = "")
        }
    }
}

/** Everyone in one place. A tap on a person makes them Cc or Bcc, so those need no fields of their own. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Recipients(now: Writing, vm: MailViewModel, focus: FocusRequester) {
    val recipients = now.draft.recipients
    val change = { new: List<Recipient> -> now.draft = now.draft.copy(recipients = new) }
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        recipients.forEach { recipient ->
            var open by remember(recipient.person.email) { mutableStateOf(false) }
            Box {
                InputChip(
                    selected = false, onClick = { open = true }, enabled = !now.busy,
                    label = { Text(recipient.person.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp)) },
                    leadingIcon = if (recipient.kind == Kind.TO) null else ({ Text(recipient.kind.label, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium) }),
                )
                DropdownMenu(open, onDismissRequest = { open = false }) {
                    if (recipient.person.name.isNotBlank()) Text(
                        recipient.person.email, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                    Kind.entries.forEach { kind ->
                        DropdownMenuItem(
                            text = { Text(kind.label) },
                            trailingIcon = if (kind == recipient.kind) ({ Icon(painterResource(R.drawable.ic_check), contentDescription = null) }) else null,
                            onClick = {
                                open = false
                                change(recipients.map { if (it == recipient) it.copy(kind = kind) else it })
                            },
                            modifier = Modifier.semantics { selected = kind == recipient.kind },
                        )
                    }
                    DropdownMenuItem(text = { Text("Remove") }, onClick = {
                        open = false
                        change(recipients - recipient)
                    })
                }
            }
        }
        var focused by remember { mutableStateOf(false) }
        Field(
            now.typed,
            {
                val (found, rest) = takeAddresses(it)
                now.typed = it.replace("\n", "")
                if (found.isNotEmpty()) {
                    vm.finishTyping()
                    now.typed = rest
                }
            },
            if (recipients.isEmpty()) "Name or email" else "", MaterialTheme.typography.bodyLarge, !now.busy,
            // Small while not in use, or it would leave an empty line under the people.
            Modifier.widthIn(min = if (focused || recipients.isEmpty()) 120.dp else 40.dp).weight(1f).padding(vertical = 12.dp).focusRequester(focus)
                .semantics { contentDescription = "Recipients" }
                .onFocusChanged {
                    if (focused && !it.isFocused) vm.finishTyping()
                    focused = it.isFocused
                }
                .onPreviewKeyEvent {
                    val takeBack = it.key == Key.Backspace && it.type == KeyEventType.KeyDown && now.typed.isEmpty() && recipients.isNotEmpty()
                    if (takeBack) change(recipients.dropLast(1))
                    takeBack
                },
            KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
        )
    }
}

/** A field without a box, so the page stays calm. */
@Composable
private fun Field(
    text: String, onType: (String) -> Unit, hint: String, style: TextStyle, enabled: Boolean, modifier: Modifier,
    options: KeyboardOptions, actions: KeyboardActions = KeyboardActions.Default,
) = BasicTextField(
    text, onType, modifier, enabled = enabled, textStyle = style.copy(color = MaterialTheme.colorScheme.onSurface),
    keyboardOptions = options, keyboardActions = actions, cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
    decorationBox = { field ->
        Box {
            if (text.isEmpty()) Text(hint, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant)
            field()
        }
    },
)

/** Something that goes along with the text. */
@Composable
private fun Extra(icon: Int, name: String, detail: String, remove: String, enabled: Boolean, onRemove: () -> Unit) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), contentDescription = null, tint = quiet, modifier = Modifier.size(16.dp))
        Text(name, color = quiet, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f))
        if (detail.isNotEmpty()) Text(detail, color = quiet, style = MaterialTheme.typography.bodySmall)
        SmallIcon(R.drawable.ic_close, remove) { if (enabled) onRemove() }
    }
}
