package tomasweiss.ohnisko

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val REPOSITORY = "https://github.com/TomasWeisss/ohnisko"
internal const val NEWEST_RELEASE = "$REPOSITORY/releases/latest"

private val RELEASE = Regex("(\\d{4})\\.(\\d{1,2})\\.(\\d{1,3})")

/** The version of the newest release, such as 2026.53.1. GitHub sends its page on to that release, so nothing has to be loaded. */
internal suspend fun newestVersion(): String = withContext(Dispatchers.IO) {
    val http = URL(NEWEST_RELEASE).openConnection() as HttpURLConnection
    try {
        http.requestMethod = "HEAD"
        http.instanceFollowRedirects = false
        http.connectTimeout = 15_000
        http.readTimeout = 15_000
        // The usual one names the phone's model.
        http.setRequestProperty("User-Agent", "Mozilla/5.0")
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
