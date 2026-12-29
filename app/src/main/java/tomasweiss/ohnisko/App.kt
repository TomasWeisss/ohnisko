package tomasweiss.ohnisko

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

class App : Application() {
    /** For work that must finish even when the screen is gone. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val settings by lazy { Settings(this) }
    val api by lazy { Api(settings) }
    val logos by lazy { Logos(File(cacheDir, "logos")) }
    val files by lazy { Files(this, api) }
    val previews by lazy { Previews(this, api) }
    val checker by lazy { Checker(this, api, settings, previews) }
}
