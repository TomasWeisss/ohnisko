package dev.centrumum

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.hypot

/** [fills] when it can be cropped to a circle. Otherwise it has to be shown whole inside it. */
class Logo(val image: ImageBitmap, val fills: Boolean)

/**
 * Website icons of senders, from DuckDuckGo. It is told the domain and nothing else, and the sender learns nothing.
 * They are kept in [dir] for a month, so each domain is rarely asked for. Only for the main thread.
 */
class Logos(private val dir: File) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val loaded = mutableMapOf<String, Deferred<Logo?>>()

    suspend fun get(domain: String): Logo? = try {
        loaded.getOrPut(domain) { scope.async { load(domain) } }.await()
    } catch (_: IOException) {
        // Tried again the next time it's shown.
        loaded.remove(domain)
        null
    }

    fun clear() {
        loaded.clear()
        dir.deleteRecursively()
    }

    private fun load(domain: String): Logo? {
        // Empty when there is no icon.
        val file = File(dir, domain)
        if (System.currentTimeMillis() - file.lastModified() > 30 * 24 * 3_600_000L) {
            val icon = download(domain)
            dir.mkdirs()
            file.writeBytes(icon)
        }
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, size)
        if (size.outWidth !in 1..1024 || size.outHeight !in 1..1024) return null
        val icon = BitmapFactory.decodeFile(file.path) ?: return null
        val pixels = IntArray(icon.width * icon.height)
        icon.getPixels(pixels, 0, icon.width, 0, 0, icon.width, icon.height)
        return Logo(icon.asImageBitmap(), fillsCircle(pixels, icon.width))
    }

    private fun download(domain: String): ByteArray {
        val http = URL("https://icons.duckduckgo.com/ip3/$domain.ico").openConnection() as HttpURLConnection
        try {
            http.connectTimeout = 15_000
            http.readTimeout = 15_000
            // The usual one names the phone's model.
            http.setRequestProperty("User-Agent", "Mozilla/5.0")
            return when (val code = http.responseCode) {
                200 -> http.inputStream.use { it.readBytes() }
                404 -> ByteArray(0)
                else -> throw IOException("No icon, error $code")
            }
        } finally {
            http.disconnect()
        }
    }
}

/**
 * Whether an icon can be cropped to a circle: it either stays inside the circle by itself, or has its own background that
 * covers the circle. Anything else is a loose shape that would lose its corners. The [pixels] are ARGB.
 */
internal fun fillsCircle(pixels: IntArray, width: Int): Boolean {
    val height = pixels.size / width
    val radius = minOf(width, height) / 2f
    val (outside, inside) = pixels.indices.partition { hypot(it % width + 0.5f - width / 2f, it / width + 0.5f - height / 2f) > radius }
    fun List<Int>.visible() = count { pixels[it] ushr 24 > 127 }
    return outside.visible() <= outside.size * 0.05f || inside.visible() >= inside.size * 0.95f
}

private val DOMAIN = Regex("[a-z0-9-]+(\\.[a-z0-9-]+)+")

/** Whose icon to show for [email], or null for addresses that anyone can have. The sender chose it, so it isn't safe to use unchecked. */
internal fun logoDomain(email: String) = baseDomain(email).takeIf { it !in SpamFilter.SHARED_DOMAINS && DOMAIN.matches(it) }
