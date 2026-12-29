package tomasweiss.ohnisko

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.InputStream

/** A file that other apps can get, such as one in the phone's Downloads folder. [opens] unless that needs a warning first. */
data class Saved(val name: String, val uri: Uri, val type: String, val opens: Boolean = true)

/** Writes [data] to a new file in the phone's Downloads folder. Nothing stays there if it fails halfway. */
fun saveDownload(context: Context, name: String, data: InputStream): Saved {
    // From the name and not from the mail, so the phone never treats a file as something else than its name says.
    val type = fileType(name)
    val files = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Downloads.DISPLAY_NAME, name)
        put(MediaStore.Downloads.MIME_TYPE, type)
        put(MediaStore.Downloads.IS_PENDING, 1)
    }
    val uri = files.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw Problem(R.string.cannot_create_file)
    try {
        (files.openOutputStream(uri) ?: throw Problem(R.string.cannot_write_file)).use { data.copyTo(it) }
        files.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
    } catch (e: Exception) {
        files.delete(uri, null, null)
        throw e
    }
    return Saved(name, uri, type)
}

fun fileType(name: String) = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"

/** A file the user picked, to send it. */
fun readFile(context: Context, uri: Uri): Enclosed {
    val (name, size) = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) to it.getLong(1) else null
    } ?: (null to 0L)
    // ponytail: files are kept in memory, stream them from disk if Centrum ever takes more than 25 MB
    if (size > 19_000_000) throw Problem(R.string.file_too_large, name ?: context.getString(R.string.this_file))
    val data = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw Problem(R.string.cannot_read_file)
    return Enclosed(safeName(name ?: "attachment"), context.contentResolver.getType(uri) ?: fileType(name.orEmpty()), data)
}

/** The sender chose the [name], so it must not contain a path or characters that disguise its ending. */
internal fun safeName(name: String) = name.replace(Regex("[/\\\\:*?\"<>|\\p{Cc}\\p{Cf}]"), "_").trim(' ', '.').takeLast(120).ifEmpty { "attachment" }
