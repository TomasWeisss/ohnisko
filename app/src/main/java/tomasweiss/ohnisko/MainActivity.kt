package tomasweiss.ohnisko

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    private val viewModel: MailViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) openFrom(intent)
        setContent { OhniskoTheme { CompositionLocalProvider(LocalPreviews provides viewModel.previews) { MailUi(viewModel) } } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFrom(intent)
    }

    override fun onStop() {
        super.onStop()
        // Android may end the app any time from here, so a sent mail stops waiting for an undo.
        if (isChangingConfigurations) return
        viewModel.sendNow()
        viewModel.keepInbox()
    }

    private fun openFrom(intent: Intent) {
        // Any app can start this activity, but only a notification can do it through the alias.
        if (intent.component?.className != Checker.OPEN_ALIAS) return
        val json = intent.getStringExtra(Checker.OPEN_MAIL) ?: return
        val mail = runCatching { mail(JSONObject(json)) }.getOrNull() ?: return
        if (viewModel.state.value.signedIn) viewModel.open(mail)
    }
}
