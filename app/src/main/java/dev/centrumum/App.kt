package dev.centrumum

import android.app.Application

class App : Application() {
    val settings by lazy { Settings(this) }
    val api by lazy { Api(settings) }
    val checker by lazy { Checker(this, api, settings) }
}
