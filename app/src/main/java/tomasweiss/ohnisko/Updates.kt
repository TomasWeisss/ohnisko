package tomasweiss.ohnisko

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.util.Log
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext

internal const val REPOSITORY = "https://github.com/TomasWeisss/ohnisko"
internal const val NEWEST_RELEASE = "$REPOSITORY/releases/latest"

private val RELEASE = Regex("(\\d{4})\\.(\\d{1,2})\\.(\\d{1,3})")

private fun open(address: String) = (URL(address).openConnection() as HttpURLConnection).apply {
    connectTimeout = 15_000
    readTimeout = 15_000
    // The usual one names the phone's model.
    setRequestProperty("User-Agent", "Mozilla/5.0")
}

/** The version of the newest release, such as 2026.53.1. GitHub sends its page on to that release, so nothing has to be loaded. */
internal suspend fun newestVersion(): String = withContext(Dispatchers.IO) {
    val http = open(NEWEST_RELEASE)
    try {
        http.requestMethod = "HEAD"
        http.instanceFollowRedirects = false
        val code = http.responseCode
        releaseOf(http.getHeaderField("Location")) ?: throw IOException("No release, answer $code")
    } finally {
        http.disconnect()
    }
}

internal fun releaseOf(address: String?) = address?.substringAfter("$REPOSITORY/releases/tag/v", "")?.takeIf { RELEASE.matches(it) }

/** Whether [version] is newer than the installed one with this [code], which app/build.gradle.kts makes the same way. A build without a version has 1. */
internal fun isNewer(version: String, code: Int): Boolean {
    val (year, week, build) = RELEASE.matchEntire(version)?.destructured ?: return false
    return code > 1 && year.toInt() * 100_000 + week.toInt() * 1000 + build.toInt() > code
}

/** The file that .github/workflows/release.yml publishes. */
internal fun apkOf(version: String) = "$REPOSITORY/releases/download/v$version/ohnisko-$version.apk"

/**
 * Downloads [version] and installs it over this app. [ask] gets the window of Android that asks the user, also for the permission.
 * If they agree, Android ends the app. Android refuses anything that isn't this app, signed with the same key, and not older.
 */
internal suspend fun installUpdate(context: Context, version: String, ask: (Intent) -> Unit) {
    val installer = context.packageManager.packageInstaller
    val answers = Channel<Intent>(Channel.UNLIMITED)
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { answers.trySend(intent) }
    }
    val action = "${context.packageName}.UPDATE"
    context.registerReceiver(receiver, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED)
    try {
        withContext(Dispatchers.IO) {
            // Left over from when the user didn't answer.
            installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(context.packageName) }
            val id = installer.createSession(params)
            try {
                installer.openSession(id).use { session ->
                    download(version, session)
                    // Android adds its answer to it, so it has to be mutable. Only this app gets it.
                    val answer = PendingIntent.getBroadcast(context, id, Intent(action).setPackage(context.packageName), PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                    session.commit(answer.intentSender)
                }
            } catch (e: Exception) {
                runCatching { installer.abandonSession(id) }
                // Those have texts of their own.
                if (e is CancellationException || e is Problem || e is UnknownHostException || e is ConnectException || e is SocketTimeoutException) throw e
                Log.w("Ohnisko", "Couldn't get the update", e)
                throw Problem(R.string.update_failed)
            }
        }
        while (true) {
            val answer = answers.receive()
            when (val status = answer.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> answer.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)?.let(ask)
                // The user said no.
                PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> return
                else -> {
                    Log.w("Ohnisko", "Couldn't install the update, status $status: ${answer.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                    throw Problem(R.string.update_failed)
                }
            }
        }
    } finally {
        context.unregisterReceiver(receiver)
    }
}

private fun download(version: String, session: PackageInstaller.Session) {
    val http = open(apkOf(version))
    try {
        if (http.responseCode != 200) throw Problem(R.string.update_failed)
        val size = http.contentLengthLong
        session.openWrite("app", 0, size).use { out ->
            val copied = http.inputStream.use { it.copyTo(out) }
            if (size >= 0 && copied != size) throw Problem(R.string.update_failed)
            session.fsync(out)
        }
    } finally {
        http.disconnect()
    }
}
