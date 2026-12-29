package tomasweiss.ohnisko

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.res.AssetFileDescriptor
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.RemoteException
import android.os.SharedMemory
import android.util.Log
import androidx.core.graphics.createBitmap
import java.io.Closeable
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.sqrt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val OPEN = IBinder.FIRST_CALL_TRANSACTION
private const val PAGE = IBinder.FIRST_CALL_TRANSACTION + 1

/**
 * Turns pictures and PDFs from strangers into pixels, see [DecoderService]. Each has a process of its own, which ends with [close].
 * From there come only numbers, which are checked, and pixels, which can't do any harm.
 */
class Decoder private constructor(private val context: Context, private val connection: ServiceConnection, private val service: IBinder) : Closeable {
    /** A picture has one. */
    var pages = 0
        private set

    override fun close() = context.unbindService(connection)

    /** At most [width] wide and with at most [most] pixels. Pictures never become larger than they are. Null if it can't be shown. */
    suspend fun page(index: Int, width: Int, most: Int): Bitmap? = withContext(Dispatchers.IO) {
        SharedMemory.create("page", most * 4).use { memory ->
            val (w, h) = call(PAGE) {
                it.writeInt(index)
                it.writeInt(width)
                it.writeInt(most)
                memory.writeToParcel(it, 0)
            } ?: return@withContext null
            if (w !in 1..width || h < 1 || w.toLong() * h > most) return@withContext null
            val pixels = memory.mapReadOnly()
            try { createBitmap(w, h).apply { copyPixelsFromBuffer(pixels) } } finally { SharedMemory.unmap(pixels) }
        }
    }

    private fun call(code: Int, write: (Parcel) -> Unit): Pair<Int, Int>? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            write(data)
            if (service.transact(code, data, reply, 0)) reply.readInt() to reply.readInt() else null
        } catch (e: RemoteException) {
            // It crashed or took too long.
            Log.w("Ohnisko", "The decoder ended", e)
            null
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    companion object {
        private val count = AtomicInteger()

        /** Null if [file] is broken or needs a password. */
        suspend fun open(context: Context, file: File): Decoder? {
            val bound = CompletableDeferred<IBinder>()
            val connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, service: IBinder) { bound.complete(service) }
                override fun onServiceDisconnected(name: ComponentName) = Unit
            }
            var decoder: Decoder? = null
            try {
                // A name of its own gives it a process of its own.
                context.bindIsolatedService(Intent(context, DecoderService::class.java), Context.BIND_AUTO_CREATE, "file${count.incrementAndGet()}", context.mainExecutor, connection)
                val service = withTimeoutOrNull(10_000) { bound.await() } ?: return null
                val new = Decoder(context, connection, service)
                new.pages = withContext(Dispatchers.IO) {
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> new.call(OPEN) { fd.writeToParcel(it, 0) } }
                }?.first?.coerceIn(0, 10_000) ?: 0
                if (new.pages > 0) decoder = new
                return decoder
            } finally {
                if (decoder == null) context.unbindService(connection)
            }
        }
    }
}

/**
 * Runs in an isolated process: without the internet, the password, mail or any file but the one it is given. So whoever finds a hole in Android's
 * decoders ends up with nothing.
 */
class DecoderService : Service() {
    private var file: ParcelFileDescriptor? = null
    private var pdf: PdfRenderer? = null
    private val clock = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent): IBinder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != OPEN && code != PAGE) return super.onTransact(code, data, reply, flags)
            // One at a time, because a PDF can't do more.
            val (a, b) = synchronized(this@DecoderService) {
                // Some files are made to take forever.
                clock.postDelayed(::end, 15_000)
                try {
                    if (code == OPEN) open(data) to 0 else page(data)
                } catch (e: Throwable) {
                    // Also when there isn't enough memory.
                    Log.w("Ohnisko", "Couldn't decode a file", e)
                    0 to 0
                } finally {
                    clock.removeCallbacksAndMessages(null)
                }
            }
            reply?.writeInt(a)
            reply?.writeInt(b)
            return true
        }
    }

    override fun onDestroy() = end()

    private fun end() = Process.killProcess(Process.myPid())

    private fun open(data: Parcel): Int {
        val given = ParcelFileDescriptor.CREATOR.createFromParcel(data)
        file = given
        val start = ByteArray(1024)
        val length = android.system.Os.pread(given.fileDescriptor, start, 0, start.size, 0)
        if ("%PDF-" !in String(start, 0, length.coerceAtLeast(0), Charsets.ISO_8859_1)) return 1
        return PdfRenderer(given.dup()).also { pdf = it }.pageCount
    }

    private fun page(data: Parcel): Pair<Int, Int> {
        val index = data.readInt()
        val width = data.readInt()
        val most = data.readInt()
        return SharedMemory.CREATOR.createFromParcel(data).use { memory ->
            val image = pdf?.let { page(it, index, width, most) } ?: picture(width, most)
            val pixels = memory.mapReadWrite()
            image.copyPixelsToBuffer(pixels)
            SharedMemory.unmap(pixels)
            image.width to image.height
        }
    }

    private fun page(pdf: PdfRenderer, index: Int, width: Int, most: Int) = pdf.openPage(index).use { page ->
        val (w, h) = fit(page.width, page.height, width, most, grow = true)
        createBitmap(w, h).also {
            it.eraseColor(Color.WHITE)
            page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        }
    }

    private fun picture(width: Int, most: Int): Bitmap {
        val source = ImageDecoder.createSource { AssetFileDescriptor(file!!.dup(), 0, AssetFileDescriptor.UNKNOWN_LENGTH) }
        val image = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val (w, h) = fit(info.size.width, info.size.height, width, most, grow = false)
            decoder.setTargetSize(w, h)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
        }
        return if (image.config == Bitmap.Config.ARGB_8888) image else image.copy(Bitmap.Config.ARGB_8888, false)
    }
}

/** The size for something [w] by [h] that is at most [width] wide and has at most [most] pixels. */
internal fun fit(w: Int, h: Int, width: Int, most: Int, grow: Boolean): Pair<Int, Int> {
    val wide = width / w.toDouble()
    val scale = minOf(wide, sqrt(most / (w.toDouble() * h)), if (grow) wide else 1.0)
    val newWidth = (w * scale).toInt().coerceIn(1, width)
    return newWidth to (h * scale).toInt().coerceIn(1, most / newWidth)
}
