package dev.centrumum

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import java.io.IOException
import java.io.InputStream

/** A file in the phone's Downloads folder. */
data class Saved(val name: String, val uri: Uri, val type: String)

/** Writes [data] to a new file in the phone's Downloads folder. Nothing stays there if it fails halfway. */
fun saveDownload(context: Context, name: String, data: InputStream): Saved {
    // From the name and not from the mail, so the phone never treats a file as something else than its name says.
    val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
    val files = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Downloads.DISPLAY_NAME, name)
        put(MediaStore.Downloads.MIME_TYPE, type)
        put(MediaStore.Downloads.IS_PENDING, 1)
    }
    val uri = files.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IOException("The phone couldn't create the file")
    try {
        (files.openOutputStream(uri) ?: throw IOException("The phone couldn't write the file")).use { data.copyTo(it) }
        files.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
    } catch (e: Exception) {
        files.delete(uri, null, null)
        throw e
    }
    return Saved(name, uri, type)
}

/** The sender chose the [name], so it must not contain a path or characters that disguise its ending. */
internal fun safeName(name: String) = name.replace(Regex("[/\\\\:*?\"<>|\\p{Cc}\\p{Cf}]"), "_").trim(' ', '.').takeLast(120).ifEmpty { "attachment" }
