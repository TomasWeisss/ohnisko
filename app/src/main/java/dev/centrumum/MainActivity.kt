package dev.centrumum

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    private val viewModel: MailViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) openFrom(intent)
        setContent { CentrumumTheme { MailUi(viewModel) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFrom(intent)
    }

    private fun openFrom(intent: Intent) {
        val json = intent.getStringExtra(Checker.OPEN_MAIL) ?: return
        val mail = runCatching { mail(JSONObject(json)) }.getOrNull() ?: return
        if (viewModel.state.value.signedIn) viewModel.open(mail)
    }
}
