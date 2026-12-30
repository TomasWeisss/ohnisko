package tomasweiss.ohnisko

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** What the app is, before the first sign-in. */
@Composable
fun Welcome(onNext: () -> Unit) = Step(R.drawable.ic_logo, stringResource(R.string.welcome), buttons = {
    NextButton(stringResource(R.string.get_started), onNext)
}) {
    About(stringResource(R.string.welcome_about))
    About(stringResource(R.string.welcome_privacy))
}

/** The first choices after signing in to a new account. [onDone] gets whether to go on to the [Suspects]. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun Setup(state: MailState, vm: MailViewModel, onDone: (Boolean) -> Unit) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    BackHandler(step > 0) { step-- }
    Crossfade(step) { shown ->
        // The one that fades out must not count a second tap.
        val next = { step = shown + 1 }
        when (shown) {
            0 -> Step(R.drawable.ic_spam, stringResource(R.string.setup_spam), buttons = {
                if (state.older != null) NextButton(stringResource(R.string.next), next) else {
                    NextButton(stringResource(R.string.setup_check)) {
                        vm.checkOlder()
                        next()
                    }
                    TextButton(onClick = next) { Text(stringResource(R.string.not_now)) }
                }
            }) {
                About(stringResource(R.string.setup_spam_about))
                About(stringResource(R.string.setup_check_about))
            }
            1 -> Step(R.drawable.ic_settings, stringResource(R.string.setup_features), buttons = { NextButton(stringResource(R.string.next), next) }) {
                About(stringResource(R.string.setup_features_about))
                Column(Modifier.padding(top = 8.dp)) {
                    LogosRow(ListItemDefaults.segmentedShapes(0, 3), state, vm)
                    Gap { PicturesRow(ListItemDefaults.segmentedShapes(1, 3), state, vm) }
                    Gap { ConversationsRow(ListItemDefaults.segmentedShapes(2, 3), state, vm) }
                }
            }
            else -> {
                val review = state.older != null || state.caught.isNotEmpty()
                Step(R.drawable.ic_check, stringResource(R.string.setup_done), buttons = {
                    if (review) NextButton(stringResource(R.string.setup_review)) { onDone(true) }
                    if (review) TextButton(onClick = { onDone(false) }) { Text(stringResource(R.string.go_to_inbox)) }
                    else NextButton(stringResource(R.string.go_to_inbox)) { onDone(false) }
                }) {
                    About(stringResource(R.string.setup_done_about))
                    About(stringResource(R.string.setup_move_about, stringResource(R.string.move_spam)))
                    Column(Modifier.padding(top = 8.dp)) {
                        SettingRow(
                            ListItemDefaults.segmentedShapes(0, 1), R.drawable.ic_warning, stringResource(R.string.suspected_spam),
                            state.older?.let { pluralStringResource(R.plurals.checking_older, it, it) }
                                ?: if (state.caught.isNotEmpty()) pluralStringResource(R.plurals.suspects_in_inbox, state.caught.size, state.caught.size)
                                else stringResource(if (state.lastCheck == 0L) R.string.not_checked else R.string.no_suspects),
                        ) {}
                    }
                }
            }
        }
    }
}

/** One page, with its [buttons] always in reach below what scrolls. */
@Composable
private fun Step(icon: Int, title: String, buttons: @Composable ColumnScope.() -> Unit, content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxSize().safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally,
) {
    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(56.dp))
        Text(title, style = MaterialTheme.typography.headlineLarge, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
        Column(Modifier.widthIn(max = 480.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp), content = content)
    }
    Column(Modifier.widthIn(max = 480.dp).padding(horizontal = 24.dp, vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally, content = buttons)
}

@Composable
private fun About(text: String) = Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)

@Composable
private fun NextButton(text: String, onClick: () -> Unit) = Button(onClick = onClick, modifier = Modifier.fillMaxWidth()) { Text(text) }
