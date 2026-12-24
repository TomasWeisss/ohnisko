package dev.centrumum

import android.app.Application
import java.io.File

class App : Application() {
    val settings by lazy { Settings(this) }
    val api by lazy { Api(settings) }
    val logos by lazy { Logos(File(cacheDir, "logos")) }
    val checker by lazy { Checker(this, api, settings) }
}
