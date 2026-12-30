package tomasweiss.ohnisko

import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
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
import androidx.compose.material3.TopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlin.math.roundToInt

/** All settings. The [Suspects] have a page of their own, because there can be many. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SettingsScreen(state: MailState, vm: MailViewModel, onSuspects: () -> Unit, onClose: () -> Unit) {
    var signingOut by remember { mutableStateOf(false) }
    Page(stringResource(R.string.settings), onClose) {
        item {
            Heading(stringResource(R.string.spam_filter))
            val shapes = ListItemDefaults.segmentedShapes(0, 4)
            SettingRow(
                shapes, R.drawable.ic_warning, stringResource(R.string.suspected_spam),
                if (state.caught.isEmpty()) stringResource(R.string.no_suspects) else pluralStringResource(R.plurals.suspects_in_inbox, state.caught.size, state.caught.size),
                Modifier.clip(shapes.shape).clickable(onClick = onSuspects),
            ) { Icon(painterResource(R.drawable.ic_next), contentDescription = null) }
            Gap {
                SwitchRow(
                    ListItemDefaults.segmentedShapes(1, 4), R.drawable.ic_spam_outline, stringResource(R.string.move_spam),
                    stringResource(if (state.moveSpam) R.string.move_spam_on else R.string.move_spam_off),
                    state.moveSpam, vm::setMoveSpam,
                )
            }
            Gap {
                SettingRow(
                    ListItemDefaults.segmentedShapes(2, 4), R.drawable.ic_search, stringResource(R.string.check_older),
                    state.older?.let { pluralStringResource(R.plurals.checking_older, it, it) } ?: stringResource(R.string.check_older_about),
                ) { TextButton(onClick = vm::checkOlder, enabled = state.older == null) { Text(stringResource(R.string.check)) } }
            }
            Gap {
                SettingRow(
                    ListItemDefaults.segmentedShapes(3, 4), R.drawable.ic_send_outline, stringResource(R.string.share_filter),
                    stringResource(R.string.share_filter_about),
                ) { TextButton(onClick = vm::exportFilter, enabled = !state.exporting) { Text(stringResource(R.string.share)) } }
            }
            Note(if (state.lastCheck == 0L) stringResource(R.string.not_checked) else stringResource(R.string.last_checked, DateUtils.getRelativeTimeSpanString(state.lastCheck).toString().replaceFirstChar { it.lowercase() }))
        }
        item {
            Heading(stringResource(R.string.display))
            ConversationsRow(ListItemDefaults.segmentedShapes(0, 3), state, vm)
            Gap { PicturesRow(ListItemDefaults.segmentedShapes(1, 3), state, vm) }
            Gap { LogosRow(ListItemDefaults.segmentedShapes(2, 3), state, vm) }
        }
        item {
            Heading(stringResource(R.string.account))
            SettingRow(ListItemDefaults.segmentedShapes(0, 1), R.drawable.ic_person, state.email, stringResource(R.string.account_about)) {
                TextButton(onClick = { signingOut = true }) { Text(stringResource(R.string.sign_out)) }
            }
        }
        item {
            Heading(stringResource(R.string.about))
            state.update?.let { version ->
                val browser = LocalUriHandler.current
                val shapes = ListItemDefaults.segmentedShapes(0, 1)
                SettingRow(
                    shapes, R.drawable.ic_download, stringResource(R.string.update), stringResource(if (state.fetchingUpdate) R.string.update_loading else R.string.update_ready, version),
                    Modifier.padding(bottom = 16.dp).clip(shapes.shape).clickable(enabled = !state.fetchingUpdate, onClick = vm::installUpdate),
                ) { SmallIcon(R.drawable.ic_open_in, stringResource(R.string.update_page)) { browser.openUri(NEWEST_RELEASE) } }
            }
            Text(
                stringResource(R.string.welcome_about), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            val link = TextLinkStyles(SpanStyle(color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline))
            Text(
                buildAnnotatedString { withLink(LinkAnnotation.Url(REPOSITORY, link)) { append(stringResource(R.string.source_code)) } },
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
            )
            Note("Ohnisko ${BuildConfig.VERSION_NAME}. " + stringResource(R.string.version_about))
        }
    }
    if (signingOut) Confirm(stringResource(R.string.sign_out_title), stringResource(R.string.sign_out_about), stringResource(R.string.sign_out), { signingOut = false }) {
        onClose()
        vm.signOut()
    }
}

// Also in the setup.
@Composable
fun ConversationsRow(shapes: ListItemShapes, state: MailState, vm: MailViewModel) = SwitchRow(
    shapes, R.drawable.ic_mail_outline, stringResource(R.string.conversations), stringResource(R.string.conversations_about),
    state.conversations, vm::setConversations,
)

@Composable
fun PicturesRow(shapes: ListItemShapes, state: MailState, vm: MailViewModel) = SwitchRow(
    shapes, R.drawable.ic_image, stringResource(R.string.all_pictures), stringResource(if (state.allPictures) R.string.all_pictures_on else R.string.all_pictures_off),
    state.allPictures, vm::setAllPictures,
)

@Composable
fun LogosRow(shapes: ListItemShapes, state: MailState, vm: MailViewModel) = SwitchRow(
    shapes, R.drawable.ic_web, stringResource(R.string.logos), stringResource(R.string.logos_about),
    state.logos, vm::setLogos,
)

/** [older] is how far the check of older mail is while it runs, see [MailState.older]. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun Suspects(suspects: List<Caught>, older: Int?, vm: MailViewModel, onOpen: (Mail, Origin) -> Unit, onClose: () -> Unit) {
    var marking by remember { mutableStateOf(false) }
    Page(stringResource(R.string.suspected_spam), onClose) {
        item(key = "about") {
            val color = MaterialTheme.colorScheme.onSurfaceVariant
            val style = MaterialTheme.typography.bodyMedium
            if (older != null) Text(pluralStringResource(R.plurals.checking_older, older, older), color = color, style = style, modifier = Modifier.padding(top = 8.dp))
            if (older == null || suspects.isNotEmpty()) Text(stringResource(if (suspects.isEmpty()) R.string.suspects_none else R.string.suspects_about), color = color, style = style, modifier = Modifier.padding(top = 8.dp))
            if (suspects.size > 1) FilledTonalButton(onClick = { marking = true }, modifier = Modifier.padding(top = 12.dp)) { Text(pluralStringResource(R.plurals.move_all_to_spam, suspects.size, suspects.size)) }
            Spacer(Modifier.height(16.dp))
        }
        itemsIndexed(suspects, key = { _, it -> it.mail.id }) { i, caught ->
            Gap(Modifier.animateItem()) { CaughtRow(caught, vm, onOpen, ListItemDefaults.segmentedShapes(i, suspects.size)) }
        }
    }
    if (marking) Confirm(pluralStringResource(R.plurals.move_to_spam_title, suspects.size, suspects.size), stringResource(R.string.move_to_spam_about), stringResource(R.string.move_to_spam), { marking = false }) { vm.spam(suspects.map { it.mail }) }
}

/** A page with a large title that shrinks when scrolling. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun Page(title: String, onClose: () -> Unit, content: LazyListScope.() -> Unit) {
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(Modifier.nestedScroll(scroll.nestedScrollConnection), topBar = { TitleBar(title, scroll.state, onClose) }) { padding ->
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

/** Its one title shrinks and moves next to the back button. Material's own bar fades between two titles instead. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TitleBar(title: String, state: TopAppBarState, onClose: () -> Unit) {
    val large = MaterialTheme.typography.displaySmall
    val smallScale = MaterialTheme.typography.titleLarge.fontSize.value / large.fontSize.value
    Surface(color = MaterialTheme.colorScheme.surface) {
        Layout(
            content = {
                SmallIcon(R.drawable.ic_back, stringResource(R.string.back), onClose)
                Text(title, style = large, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
            },
            modifier = Modifier.fillMaxWidth().windowInsetsPadding(TopAppBarDefaults.windowInsets).clipToBounds(),
        ) { (backButton, text), constraints ->
            val margin = 16.dp.roundToPx()
            val row = 64.dp.roundToPx()
            val loose = constraints.copy(minWidth = 0, minHeight = 0)
            val back = backButton.measure(loose)
            val name = text.measure(loose.copy(maxWidth = (constraints.maxWidth - 2 * margin).coerceAtLeast(0)))
            state.heightOffsetLimit = -(name.height + 12.dp.roundToPx()).toFloat()
            val shrunk = state.collapsedFraction
            val scale = lerp(1f, smallScale, shrunk)
            layout(constraints.maxWidth, row + (state.heightOffset - state.heightOffsetLimit).roundToInt()) {
                val backX = 4.dp.roundToPx()
                back.place(backX, (row - back.height) / 2)
                name.placeWithLayer(0, 0) {
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = scale
                    scaleY = scale
                    translationX = lerp(margin.toFloat(), (backX + back.width + 4.dp.roundToPx()).toFloat(), shrunk)
                    translationY = lerp(row.toFloat(), (row - name.height * smallScale) / 2, shrunk)
                }
            }
        }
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
fun Gap(modifier: Modifier = Modifier, row: @Composable () -> Unit) = Column(modifier.padding(top = ListItemDefaults.SegmentedGap)) { row() }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SettingRow(shapes: ListItemShapes, icon: Int, title: String, about: String, modifier: Modifier = Modifier, end: @Composable () -> Unit) = SegmentedListItem(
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
        MailRow(caught.mail, note = stringResource(caught.reason.why.text, *caught.reason.details.toTypedArray())) { onOpen(caught.mail, it) }
        Row(Modifier.padding(start = 60.dp)) {
            TextButton(onClick = { vm.notSpam(listOf(caught.mail), moved = false) }) { Text(stringResource(R.string.not_spam)) }
            TextButton(onClick = { vm.spam(listOf(caught.mail)) }) { Text(stringResource(R.string.move_to_spam)) }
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
    dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) } },
)
