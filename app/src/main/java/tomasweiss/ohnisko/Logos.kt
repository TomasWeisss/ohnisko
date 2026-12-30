package tomasweiss.ohnisko

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.scale
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs
import kotlin.math.hypot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** [width] and [height] are relative to the circle, and can be larger than it. */
class Logo(val image: ImageBitmap, val width: Float, val height: Float, val background: Color)

/**
 * Website icons of senders, from DuckDuckGo. It is told the domain and nothing else, and the sender learns nothing.
 * They are kept in [dir] for a month, so each domain is rarely asked for. Only for the main thread.
 * The sender chose the icon, so only a [Decoder] reads it, and what is kept is a new picture made of its pixels.
 */
class Logos(private val context: Context) {
    private val dir = File(context.cacheDir, "icons")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** Each decoder has a process of its own, so not too many at once. */
    private val turns = Semaphore(2)
    private val loaded = mutableMapOf<String, Deferred<Logo?>>()
    /** How often [clear] was used. */
    private var clears = 0

    init {
        // Earlier versions kept the icons here as they came.
        scope.launch { File(context.cacheDir, "logos").deleteRecursively() }
    }

    suspend fun get(domain: String): Logo? = try {
        loaded.getOrPut(domain) { clears.let { now -> scope.async { load(domain, now) } } }.await()
    } catch (_: IOException) {
        // Tried again the next time it's shown.
        loaded.remove(domain)
        null
    }

    /** What [get] already has, to show it without a flicker. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun known(domain: String): Logo? = loaded[domain]?.takeIf { it.isCompleted && it.getCompletionExceptionOrNull() == null }?.getCompleted()

    @Synchronized
    fun clear() {
        clears++
        loaded.clear()
        dir.deleteRecursively()
    }

    /** The domains say who writes to the user, so nothing may be saved after the next of the [clears]. */
    @Synchronized
    private fun save(file: File, icon: ByteArray, clears: Int) {
        if (clears != this.clears) throw CancellationException("Cleared")
        dir.mkdirs()
        file.writeBytes(icon)
    }

    private suspend fun load(domain: String, clears: Int): Logo? {
        // Empty when there is no icon.
        val file = File(dir, domain)
        if (System.currentTimeMillis() - file.lastModified() > 30 * 24 * 3_600_000L) {
            save(file, redrawn(download(domain)), clears)
        }
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, size)
        if (size.outWidth !in 1..1024 || size.outHeight !in 1..1024) return null
        val icon = BitmapFactory.decodeFile(file.path) ?: return null
        // A small copy is enough to see the shape, and much faster.
        val shrink = minOf(1f, 96f / maxOf(icon.width, icon.height))
        val small = icon.scale((icon.width * shrink).toInt().coerceAtLeast(1), (icon.height * shrink).toInt().coerceAtLeast(1))
        val pixels = IntArray(small.width * small.height)
        small.getPixels(pixels, 0, small.width, 0, 0, small.width, small.height)
        val fit = fit(pixels, small.width)
        val scale = fit.scale / minOf(icon.width, icon.height)
        return Logo(icon.asImageBitmap(), icon.width * scale, icon.height * scale, Color(fit.background))
    }

    /** Empty if [icon] can't be shown. */
    private suspend fun redrawn(icon: ByteArray): ByteArray {
        if (icon.isEmpty()) return icon
        val file = File.createTempFile("icon", null, context.cacheDir)
        try {
            file.writeBytes(icon)
            val image = turns.withPermit { Decoder.open(context, file)?.use { it.page(0, SIZE, SIZE * SIZE) } } ?: return ByteArray(0)
            return ByteArrayOutputStream().also { image.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        } finally {
            file.delete()
        }
    }

    private fun download(domain: String): ByteArray {
        val http = URL("https://icons.duckduckgo.com/ip3/$domain.ico").openConnection() as HttpURLConnection
        try {
            http.connectTimeout = 15_000
            http.readTimeout = 15_000
            // The usual one names the phone's model.
            http.setRequestProperty("User-Agent", "Mozilla/5.0")
            return when (val code = http.responseCode) {
                200 -> http.inputStream.use { it.readNBytes(MAX_BYTES + 1) }.let { if (it.size > MAX_BYTES) ByteArray(0) else it }
                404 -> ByteArray(0)
                else -> throw IOException("No icon, error $code")
            }
        } finally {
            http.disconnect()
        }
    }

    private companion object {
        /** In pixels, more than any screen needs for a circle this small. */
        const val SIZE = 256
        const val MAX_BYTES = 1_000_000
    }
}

/** The short side of the icon is [scale] times as wide as the circle, which is filled with [background]. */
internal data class Fit(val scale: Float, val background: Int)

/**
 * Fits an icon into a circle without cutting off the logo. An icon with its own background continues it, any other is on white.
 * What isn't background is the logo, and it is made small enough to leave a margin. The [pixels] are ARGB.
 */
internal fun fit(pixels: IntArray, width: Int): Fit {
    val height = pixels.size / width
    // From the centre, where 1 is the edge of the circle.
    fun distance(i: Int) = hypot(i % width + 0.5f - width / 2f, i / width + 0.5f - height / 2f) / (minOf(width, height) / 2f)
    val whole = Fit(1f, WHITE)
    val (inside, outside) = pixels.indices.partition { distance(it) <= 1 }
    val visible = pixels.indices.filter { pixels[it] ushr 24 > 127 }
    val visibleInside = visible.count { distance(it) <= 1 }
    var logo = visible
    var background = WHITE
    if (visibleInside >= inside.size * 0.95f) {
        // Already a circle.
        if (visible.size - visibleInside <= outside.size * 0.05f) return whole
        val edge = visible.filter { distance(it) in 0.85f..1f }.map { pixels[it] }
        fun middle(shift: Int) = edge.map { it shr shift and 0xFF }.sorted()[edge.size / 2]
        background = WHITE and 0xFFFFFF.inv() or (middle(16) shl 16) or (middle(8) shl 8) or middle(0)
        // More like a photo, so there is no logo to tell apart.
        if (edge.count { near(it, background) } < edge.size * 0.6f) return whole
        logo = visible.filter { !near(pixels[it], background) }
    }
    if (logo.isEmpty()) return Fit(1f, background)
    // Not the very furthest, which can be a stray pixel.
    val reach = logo.map(::distance).sorted()[(logo.size * 0.99f).toInt().coerceAtMost(logo.size - 1)]
    return Fit(minOf(1f, 0.85f / reach), background)
}

private const val WHITE = -1

private fun near(a: Int, b: Int) = listOf(16, 8, 0).all { abs((a shr it and 0xFF) - (b shr it and 0xFF)) <= 40 }

private val DOMAIN = Regex("[a-z0-9-]+(\\.[a-z0-9-]+)+")

/** Whose icon to show for [email], or null for addresses that anyone can have. The sender chose it, so it isn't safe to use unchecked. */
internal fun logoDomain(email: String) = baseDomain(email).takeIf { it !in SpamFilter.SHARED_DOMAINS && DOMAIN.matches(it) }
