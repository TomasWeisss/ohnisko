package tomasweiss.ohnisko

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Looper
import android.view.PixelCopy
import android.view.View.MeasureSpec
import android.view.ViewGroup
import android.view.Window
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.createBitmap
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewOutcomeReceiver
import androidx.webkit.WebViewStartUpConfig
import androidx.webkit.WebViewStartUpResult
import androidx.webkit.WebViewStartupException
import java.io.ByteArrayInputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.withContext

val LocalSheets = staticCompositionLocalOf<Sheets?> { null }

/**
 * Gets each [Sheet] ready before it is needed: a spare one while nothing else happens, and the mail in it while the reader still comes in.
 * Making one takes a few frames, and the very first one a tenth of a second. Only for the main thread.
 */
class Sheets(private val context: Context, private val enclosed: (String, String) -> ByteArray?) {
    private var spare: Sheet? = null
    /** Has the page of [made], but isn't shown yet. */
    private var ready: Sheet? = null
    private var made: Made? = null
    /** Shows the page of [made]. */
    private var shown: Sheet? = null
    /** Mails that were closed, the last one at the end. They are still laid out, so they show at once when they are opened again. */
    private val kept = mutableListOf<Sheet>()
    private var starting = false
    private var closed = false

    private class Made(val body: MailBody, val pictures: Boolean, val page: String)

    /** Makes the spare one if there is none. */
    fun warm() {
        if (closed || starting || spare != null || ready != null) return
        starting = true
        // Mostly in the background. It answers right away once that is done.
        val start = WebViewStartUpConfig.Builder(Dispatchers.Default.asExecutor()).build()
        WebViewCompat.startUpWebView(context.applicationContext, start, WebViewOutcomeReceiver<WebViewStartUpResult, WebViewStartupException> {
            context.mainExecutor.execute {
                starting = false
                if (!closed && spare == null) spare = Sheet(context, enclosed).apply {
                    onLost = {
                        spare = null
                        destroy()
                    }
                }
            }
        })
    }

    /** Makes the page for [body], and loads it if there is a spare sheet. Returns its photo if it is still there from before. */
    suspend fun prepare(body: MailBody, pictures: Boolean, whole: Boolean): ImageBitmap? {
        val page = withContext(Dispatchers.Default) { mailPage(body, pictures) }
        made = Made(body, pictures, page)
        kept.lastOrNull { it.page == page }?.let { return it.photo }
        val sheet = spare ?: return null
        spare = null
        ready?.destroy()
        ready = sheet
        sheet.onLost = {
            ready = null
            sheet.destroy()
        }
        sheet.fit(whole)
        // As large as it will probably be, so the text is already laid out.
        val screen = context.resources.displayMetrics
        sheet.measure(MeasureSpec.makeMeasureSpec(screen.widthPixels, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(screen.heightPixels, MeasureSpec.EXACTLY))
        sheet.layout(0, 0, screen.widthPixels, screen.heightPixels)
        sheet.show(page, pictures)
        return null
    }

    fun page(body: MailBody, pictures: Boolean) = made?.takeIf { it.pictures == pictures && it.body == body }?.page ?: mailPage(body, pictures)

    /** The one that already has this [page], or an empty one. */
    fun take(page: String, whole: Boolean): Sheet {
        val sheet = ready?.takeIf { it.page == page }?.also { ready = null } ?: kept.lastOrNull { it.page == page }?.also { kept -= it } ?: spare?.also { spare = null } ?: Sheet(context, enclosed)
        sheet.fit(whole)
        if (page == made?.page) shown = sheet
        return sheet
    }

    /** Takes a photo of the reader from [top] on, to show the next time until the mail itself is there. Not if it is no longer [calm] afterwards. */
    suspend fun photograph(window: Window, top: Int, calm: () -> Boolean) {
        val sheet = shown ?: return
        val view = window.decorView
        if (top !in 0..<view.height) return
        val pixels = createBitmap(view.width, view.height - top)
        val result = CompletableDeferred<Int>()
        PixelCopy.request(window, Rect(0, top, view.width, view.height), pixels, { result.complete(it) }, view.handler ?: return)
        if (result.await() != PixelCopy.SUCCESS) return
        // Already where it is drawn from, or its first frame would take longer.
        val photo = withContext(Dispatchers.Default) { pixels.copy(Bitmap.Config.HARDWARE, false) } ?: return
        if (calm() && sheet === shown) sheet.photo = photo.asImageBitmap()
    }

    /** Takes back what [take] gave, in case the same mail is opened again. */
    fun keep(sheet: Sheet) {
        if (sheet === shown) shown = null
        if (closed || sheet.page == null || !sheet.reset()) return sheet.destroy()
        kept += sheet
        sheet.onLost = {
            kept -= sheet
            sheet.destroy()
        }
        if (kept.size > KEPT) kept.removeAt(0).destroy()
    }

    /** Frees the memory of the mails that were closed. */
    fun forget() {
        kept.forEach { it.destroy() }
        kept.clear()
    }

    /** The mail was closed. */
    fun drop() {
        made = null
        ready?.let(::keep)
        ready = null
        Looper.myQueue().addIdleHandler {
            warm()
            false
        }
    }

    fun close() {
        closed = true
        drop()
        forget()
        spare?.destroy()
        spare = null
    }

    private companion object {
        /** Each needs several megabytes, and as much again for its photo. */
        const val KEPT = 4
    }
}

/**
 * Shows untrusted mail. Scripts never run, and until the user allows pictures nothing is loaded from the internet,
 * because that would tell the sender that the mail was opened. Pictures that came with the mail are always there, from [enclosed].
 */
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
class Sheet(context: Context, enclosed: (String, String) -> ByteArray?) : WebView(context) {
    var page: String? = null
        private set
    /** How the reader looked below the header. */
    var photo: ImageBitmap? = null
    /** Gets the links that the user taps. */
    var onLink: (Uri) -> Unit = {}
    /** Android ended the process that draws it, for example to free memory. It can't be used any more. */
    var onLost: () -> Unit = {}
    private var lost = false
    private var zoomed = false
    /** A picture is missing because its server could not be reached. */
    private var incomplete = false
    private var retried = false
    /** Where the page was, and how high, while it loads again. */
    private var place: Int? = null
    private var held = 0

    init {
        setBackgroundColor(android.graphics.Color.TRANSPARENT)
        settings.apply {
            javaScriptEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            // The usual one names the phone's model, and picture servers would see it.
            userAgentString = "Mozilla/5.0"
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            if (Build.VERSION.SDK_INT >= 33) isAlgorithmicDarkeningAllowed = true
        }
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val (mail, id) = enclosedPicture(request.url.toString()) ?: return null
                val data = enclosed(mail, id) ?: return WebResourceResponse(null, null, 404, "Not found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                return WebResourceResponse(null, null, ByteArrayInputStream(data))
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (request.hasGesture() && request.url.scheme in setOf("http", "https", "mailto", "tel")) onLink(request.url)
                return true
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                // Without permission for pictures, they are meant to fail.
                if (request.isForMainFrame || settings.blockNetworkLoads || error.errorCode !in UNREACHABLE) return
                incomplete = true
                if (retried) return
                retried = true
                val failed = page
                postDelayed({
                    // Loading it again would also undo the zoom.
                    if (isAttachedToWindow && !lost && !zoomed && page == failed) {
                        incomplete = false
                        place = scrollY
                        held = height
                        reload()
                    }
                }, RETRY_DELAY)
            }

            // Loading again starts at the top.
            override fun onPageCommitVisible(view: WebView, url: String?) { place?.let { scrollTo(0, it) } }

            override fun onPageFinished(view: WebView, url: String?) {
                // Only now it surely has its full height. Not if the user has scrolled meanwhile.
                place?.let { if (scrollY == 0) scrollTo(0, it) }
                place = null
                if (held > 0) {
                    held = 0
                    requestLayout()
                }
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                // A mail that crashes it would only do that again.
                if (detail.didCrash()) return false
                lost = true
                onLost()
                return true
            }

            // Also called when the page is first fitted to the screen, which starts from the whole page.
            override fun onScaleChanged(view: WebView, oldScale: Float, newScale: Float) { zoomed = view.canZoomOut() }
        }
    }

    /** Doesn't shrink while it loads again, or what is around it would scroll. */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        if (measuredHeight < held) setMeasuredDimension(measuredWidth, held)
    }

    /** Whether it is as high as its text, or scrolls by itself. */
    fun fit(whole: Boolean) {
        // Also tells it to ignore heights in percent of the screen, or the mail could grow forever.
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, if (whole) ViewGroup.LayoutParams.WRAP_CONTENT else ViewGroup.LayoutParams.MATCH_PARENT)
        isVerticalScrollBarEnabled = !whole
    }

    /** Takes it out of the reader, and back to the start. False if it can't be used again. */
    fun reset(): Boolean {
        onLink = {}
        (parent as? ViewGroup)?.removeView(this)
        // Opened again, an incomplete one should load its pictures again.
        if (lost || zoomed || incomplete) return false
        scrollTo(0, 0)
        return true
    }

    fun show(page: String, pictures: Boolean) {
        if (this.page == page) return
        this.page = page
        photo = null
        incomplete = false
        retried = false
        place = null
        held = 0
        settings.blockNetworkLoads = !pictures
        loadDataWithBaseURL(null, page, "text/html", "utf-8", null)
    }

    private companion object {
        /** Milliseconds. */
        const val RETRY_DELAY = 2000L
        /** Errors that may be gone a moment later. */
        val UNREACHABLE = setOf(WebViewClient.ERROR_HOST_LOOKUP, WebViewClient.ERROR_CONNECT, WebViewClient.ERROR_TIMEOUT, WebViewClient.ERROR_IO)
    }
}
