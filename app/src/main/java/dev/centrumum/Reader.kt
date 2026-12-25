package dev.centrumum

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Build
import android.text.format.DateUtils
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.text.htmlEncode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Reader(mail: Mail, state: MailState, vm: MailViewModel) {
    var once by rememberSaveable(mail.id) { mutableStateOf(false) }
    val pictures = once || state.showsPictures(mail)
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    PredictiveBack(vm::close) { modifier ->
        Scaffold(
            modifier,
            topBar = {
                TopAppBar(
                    title = {},
                    navigationIcon = { SmallIcon(R.drawable.ic_back, "Back", vm::close) },
                    actions = {
                        SmallIcon(R.drawable.ic_mail_outline, "Mark as unread") { vm.mark(listOf(mail), read = false) }
                        LabelButton(listOf(mail), state, vm)
                        if (state.isSpam(mail)) TextButton(onClick = { vm.notSpam(listOf(mail), moved = true) }) { Text("Not spam") }
                        else SmallIcon(R.drawable.ic_spam_outline, "Mark as spam") { vm.spam(listOf(mail)) }
                        if (state.folderOf(mail)?.system != TRASH) SmallIcon(R.drawable.ic_delete_outline, "Move to trash") { vm.delete(listOf(mail)) }
                    },
                )
            },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                SelectionContainer(Modifier.padding(horizontal = 16.dp)) {
                    Column {
                        Text(mail.subject.ifBlank { "(no subject)" }, style = MaterialTheme.typography.titleLarge)
                        // The address is always shown, because spam can choose any name.
                        Text(mail.from.label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                        if (mail.from.name.isNotBlank()) Text(mail.from.email, color = quiet, style = MaterialTheme.typography.bodySmall)
                        val to = (mail.to + state.body?.cc.orEmpty()).joinToString { it.label }
                        val time = DateUtils.formatDateTime(LocalContext.current, mail.time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME)
                        Text(if (to.isEmpty()) time else "To $to, $time", color = quiet, style = MaterialTheme.typography.bodySmall)
                        state.labelsOf(mail).takeIf { it.isNotEmpty() }?.let { labels ->
                            Text("Labels: " + labels.joinToString { it.name }, color = quiet, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                        }
                        state.body?.attachments?.takeIf { it.isNotEmpty() }?.let {
                            Text("Attachments: " + it.joinToString(), color = quiet, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                }
                val body = state.body
                when {
                    body != null -> {
                        if (body.html && Regex("<img|background", RegexOption.IGNORE_CASE).containsMatchIn(body.text)) {
                            PicturesButton(mail, state, pictures) { on ->
                                if (state.canRemember(mail)) {
                                    once = false
                                    vm.setPictures(mail, on)
                                } else once = on
                            }
                        }
                        MailPage(body, pictures, Modifier.fillMaxWidth().weight(1f).padding(top = 8.dp))
                    }
                    else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        if (state.bodyError == null) CircularProgressIndicator() else TextButton(onClick = { vm.open(mail) }) { Text("${state.bodyError}. Try again") }
                    }
                }
            }
        }
    }
}

/** Remembers the sender, except for spam: there it warns, and shows pictures only this once. */
@Composable
private fun PicturesButton(mail: Mail, state: MailState, shown: Boolean, onChange: (Boolean) -> Unit) {
    val suspect = state.isSuspect(mail)
    // Nothing to choose when the setting already shows them.
    if (state.allPictures && !suspect) return
    val color = if (suspect && !shown) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    TextButton(onClick = { onChange(!shown) }, colors = ButtonDefaults.textButtonColors(contentColor = color), modifier = Modifier.padding(horizontal = 4.dp)) {
        if (suspect && !shown) Icon(painterResource(R.drawable.ic_warning), contentDescription = "Warning, suspected spam", modifier = Modifier.padding(end = 8.dp).size(18.dp))
        Text(if (shown) "Hide pictures" else if (suspect) "Show pictures once" else "Show pictures")
    }
}

/**
 * Shows untrusted mail. Scripts never run, and until the user allows pictures nothing is loaded from the internet,
 * because that would tell the sender that the mail was opened. Links open in the browser.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun MailPage(body: MailBody, pictures: Boolean, modifier: Modifier) {
    val page = mailPage(body, pictures)
    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                settings.apply {
                    javaScriptEnabled = false
                    allowFileAccess = false
                    allowContentAccess = false
                    useWideViewPort = true
                    loadWithOverviewMode = true
                    builtInZoomControls = true
                    displayZoomControls = false
                    if (Build.VERSION.SDK_INT >= 33) isAlgorithmicDarkeningAllowed = true
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        if (request.hasGesture() && request.url.scheme in setOf("http", "https", "mailto", "tel")) {
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, request.url)) }
                        }
                        return true
                    }
                }
            }
        },
        update = { view ->
            if (view.tag != page) {
                view.tag = page
                view.settings.blockNetworkLoads = !pictures
                view.loadDataWithBaseURL(null, page, "text/html", "utf-8", null)
            }
        },
        onRelease = { it.destroy() },
    )
}

internal fun mailPage(body: MailBody, pictures: Boolean): String {
    val from = if (pictures) "data: https: http:" else "data:"
    val rules = "default-src 'none'; img-src $from; style-src 'unsafe-inline'; form-action 'none'; base-uri 'none'"
    val head = "<!DOCTYPE html><meta http-equiv=\"Content-Security-Policy\" content=\"$rules\"><meta name=\"viewport\" content=\"width=device-width\">" +
        "<style>body{font-family:sans-serif;overflow-wrap:break-word;margin:16px}img{max-width:100%;height:auto}</style>"
    return head + if (body.html) body.text else "<div style=\"white-space:pre-wrap\">${body.text.htmlEncode()}</div>"
}
