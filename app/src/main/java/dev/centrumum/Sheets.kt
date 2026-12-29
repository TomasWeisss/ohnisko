package dev.centrumum

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Looper
import android.view.View.MeasureSpec
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewOutcomeReceiver
import androidx.webkit.WebViewStartUpConfig
import androidx.webkit.WebViewStartUpResult
import androidx.webkit.WebViewStartupException
import java.io.ByteArrayInputStream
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

    /** Makes the page for [body], and loads it if there is a spare sheet. */
    suspend fun prepare(body: MailBody, pictures: Boolean, whole: Boolean) {
        val page = withContext(Dispatchers.Default) { mailPage(body, pictures) }
        made = Made(body, pictures, page)
        val sheet = spare ?: return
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
    }

    fun page(body: MailBody, pictures: Boolean) = made?.takeIf { it.pictures == pictures && it.body == body }?.page ?: mailPage(body, pictures)

    /** The one that already has this [page], or an empty one. */
    fun take(page: String, whole: Boolean): Sheet {
        val sheet = ready?.takeIf { it.page == page }?.also { ready = null } ?: spare?.also { spare = null } ?: Sheet(context, enclosed)
        sheet.fit(whole)
        return sheet
    }

    /** The mail was closed. */
    fun drop() {
        made = null
        ready?.destroy()
        ready = null
        Looper.myQueue().addIdleHandler {
            warm()
            false
        }
    }

    fun close() {
        closed = true
        drop()
        spare?.destroy()
        spare = null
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
    /** Gets the links that the user taps. */
    var onLink: (Uri) -> Unit = {}
    /** Android ended the process that draws it, for example to free memory. It can't be used any more. */
    var onLost: () -> Unit = {}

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

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                // A mail that crashes it would only do that again.
                if (detail.didCrash()) return false
                onLost()
                return true
            }
        }
    }

    /** Whether it is as high as its text, or scrolls by itself. */
    fun fit(whole: Boolean) {
        // Also tells it to ignore heights in percent of the screen, or the mail could grow forever.
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, if (whole) ViewGroup.LayoutParams.WRAP_CONTENT else ViewGroup.LayoutParams.MATCH_PARENT)
        isVerticalScrollBarEnabled = !whole
    }

    fun show(page: String, pictures: Boolean) {
        if (this.page == page) return
        this.page = page
        settings.blockNetworkLoads = !pictures
        loadDataWithBaseURL(null, page, "text/html", "utf-8", null)
    }
}
