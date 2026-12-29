package tomasweiss.ohnisko

import android.content.Context
import android.net.ConnectivityManager
import android.util.Log
import android.util.LruCache
import androidx.annotation.StringRes
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.FileProvider
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** What a tap on a file does. */
enum class Opening {
    /** Shown in this app, see [Decoder]. */
    HERE,
    /** Opened in another app. */
    APP,
    /** The same, but the user has to agree first. */
    ASK,
    /** Never opened, only saved. */
    SAVE,
}

private val PICTURES = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif")
private val WEB_PAGES = setOf("html", "htm", "xhtml", "xht", "shtml", "mht", "mhtml", "svg", "svgz", "xml", "js", "url")
private val ARCHIVES = setOf("zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "iso", "img", "cab", "jar")
private val APPS = setOf("apk", "apks", "apkm", "xapk", "aab")
private val HARMLESS = setOf(
    "doc", "docx", "odt", "rtf", "xls", "xlsx", "ods", "ppt", "pptx", "odp", "txt", "csv", "ics", "vcf",
    "mp3", "m4a", "aac", "ogg", "opus", "wav", "flac", "amr", "mp4", "m4v", "mov", "mkv", "webm", "3gp", "avi",
)

internal fun ending(name: String) = name.substringAfterLast('.', "").lowercase()

internal fun isPicture(name: String) = ending(name) in PICTURES

internal fun opening(name: String) = when (ending(name)) {
    in PICTURES, "pdf" -> Opening.HERE
    in HARMLESS -> Opening.APP
    in APPS -> Opening.SAVE
    else -> Opening.ASK
}

/** Why the user should think twice about a file with this [name]. */
@StringRes
internal fun fileWarning(name: String) = when (ending(name)) {
    in APPS -> R.string.file_app
    in WEB_PAGES -> R.string.file_web
    in ARCHIVES -> R.string.file_archive
    else -> R.string.file_unknown
}

/** Whether a file that begins with [start] can be what its [name] says. True for kinds that have no fixed start. */
internal fun fits(name: String, start: ByteArray): Boolean {
    val text = String(start, Charsets.ISO_8859_1)
    val zip = text.startsWith("PK")
    val office = text.startsWith("\u00d0\u00cf\u0011\u00e0")
    return when (ending(name)) {
        // Often one kind of picture has the name of another, which is harmless.
        in PICTURES -> text.startsWith("\u00ff\u00d8\u00ff") || text.startsWith("\u0089PNG") || text.startsWith("GIF8") || text.startsWith("BM") ||
            text.startsWith("RIFF") && text.startsWith("WEBP", 8) || text.startsWith("ftyp", 4)
        // Something may come before it.
        "pdf" -> "%PDF-" in text
        // With a password, the new ones are stored like the old ones.
        "docx", "xlsx", "pptx", "odt", "ods", "odp" -> zip || office
        "doc", "xls", "ppt" -> zip || office || text.startsWith("{\\rtf")
        else -> true
    }
}

/** Which [files] load by themselves for a preview: the first ones, up to [each] bytes and [all] of them together. */
internal fun previewed(files: List<Attachment>, each: Long, all: Long): Set<String> {
    var sum = 0L
    return files.filter { opening(it.name) == Opening.HERE && it.size in 1..each }.takeWhile { sum += it.size; sum <= all }.map { it.id }.toSet()
}

/** The files that came with a mail, and the pictures that its text already shows. */
internal fun MailBody.split(): Pair<List<Attachment>, List<Attachment>> {
    val shown = if (html) enclosedPictures(text) else emptySet()
    return attachments.partition { it.id !in shown || !isPicture(it.name) }
}

/** The [image] of the first of the [pages]. A picture has one. */
class Preview(val image: ImageBitmap, val pages: Int)

/** A file in the cache, and how other apps may get it. [key] is its [fileKey]. */
data class Opened(val key: String, val file: File, val shared: Saved, val preview: Preview?)

/**
 * Files that were opened or have a preview. They stay in the app's own cache, so other apps only get those the user opens there. Their
 * names there are made up here, because the sender chose the real ones.
 */
class Files(private val context: Context, private val api: Api) {
    private val dir = File(context.cacheDir, "attachments")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val loading = ConcurrentHashMap<String, Deferred<File>>()
    private val previews = LruCache<String, Preview>(40)
    /** Each preview has a process of its own, so not too many at once. */
    private val turns = Semaphore(2)
    /** How often [clear] was used. */
    private var clears = 0

    private fun place(mail: Mail, attachment: Attachment): File {
        val hash = MessageDigest.getInstance("SHA-256").digest("${mail.id}|${attachment.id}".toByteArray()).joinToString("") { "%02x".format(it) }
        // Other apps may go by the ending.
        return File(dir, hash + ending(attachment.name).filter { it in 'a'..'z' || it in '0'..'9' }.take(10).let { if (it.isEmpty()) "" else ".$it" })
    }

    suspend fun get(mail: Mail, attachment: Attachment): File {
        val file = place(mail, attachment)
        if (withContext(Dispatchers.IO) { file.setLastModified(System.currentTimeMillis()) }) return file
        return loading.computeIfAbsent(file.name) {
            val now = synchronized(this) { clears }
            scope.async { try { load(mail, attachment, file, now) } finally { loading.remove(file.name) } }
        }.await()
    }

    private suspend fun load(mail: Mail, attachment: Attachment, file: File, clears: Int): File {
        dir.mkdirs()
        val new = File.createTempFile("new", null, dir)
        try {
            api.attachment(mail.id, attachment.id) { data -> new.outputStream().use { data.copyTo(it) } }
            synchronized(this) {
                // Belongs to an account that was signed out since.
                if (clears != this.clears) throw CancellationException("Cleared")
                if (!new.renameTo(file)) throw Problem(R.string.cannot_write_file)
            }
        } finally {
            new.delete()
        }
        trim(file)
        return file
    }

    /** Deletes what wasn't used for the longest time, but never the [newest]. */
    private fun trim(newest: File) {
        var sum = 0L
        dir.listFiles().orEmpty().sortedByDescending { it.lastModified() }.forEach {
            sum += it.length()
            if (sum > MAX_CACHE && it != newest) it.delete()
        }
    }

    fun opened(mail: Mail, attachment: Attachment, file: File): Opened {
        val name = attachment.name
        return Opened(fileKey(mail, attachment), file, Saved(name, FileProvider.getUriForFile(context, "${context.packageName}.files", file, name), fileType(name)), known(mail, attachment))
    }

    /** Which of the [files] load by themselves. Fewer when the user pays for the data. */
    fun automatic(files: List<Attachment>) =
        if (context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered) previewed(files, 2_000_000, 6_000_000) else previewed(files, 10_000_000, 40_000_000)

    /** What [preview] already has, to show it without a flicker. */
    fun known(mail: Mail, attachment: Attachment): Preview? = previews[place(mail, attachment).name]

    /** Null if there is none. Without [load], only for a file that is already here. */
    suspend fun preview(mail: Mail, attachment: Attachment, load: Boolean): Preview? {
        if (opening(attachment.name) != Opening.HERE) return null
        val place = place(mail, attachment)
        previews[place.name]?.let { return it }
        return try {
            if (!load && !withContext(Dispatchers.IO) { place.exists() }) return null
            val file = get(mail, attachment)
            if (!fits(attachment.name, file)) return null
            val preview = turns.withPermit { Decoder.open(context, file)?.use { decoder -> decoder.page(0, 640, 640 * 1600)?.let { Preview(it.asImageBitmap(), decoder.pages) } } }
            preview?.also { previews.put(place.name, it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("Ohnisko", "Couldn't make a preview", e)
            null
        }
    }

    suspend fun fits(name: String, file: File) = withContext(Dispatchers.IO) { fits(name, file.inputStream().use { it.readNBytes(1024) }) }

    @Synchronized
    fun clear() {
        clears++
        loading.clear()
        previews.evictAll()
        dir.deleteRecursively()
    }

    private companion object {
        const val MAX_CACHE = 200_000_000L
    }
}
