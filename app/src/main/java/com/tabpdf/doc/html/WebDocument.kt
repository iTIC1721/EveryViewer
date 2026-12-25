package com.tabpdf.doc.html

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.view.ContextThemeWrapper
import android.view.View
import android.webkit.CookieManager
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import com.tabpdf.doc.Document
import com.tabpdf.doc.Link
import com.tabpdf.doc.PHONE_PAPER_WIDTH
import com.tabpdf.doc.PageSize
import com.tabpdf.doc.PageText
import com.tabpdf.doc.SearchMatch
import com.tabpdf.doc.TextDecoding
import com.tabpdf.doc.TextSearch
import com.tabpdf.doc.TextSelection
import com.tabpdf.doc.TocEntry
import com.tabpdf.doc.isWebLink
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import com.tabpdf.doc.LayoutProgress
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import androidx.annotation.VisibleForTesting
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * HTML laid out and drawn by the system's WebView, as a browser shows it on a phone 480 CSS px
 * wide (기획서 5.7). Scripts run, but nothing is fetched: no network, no files, no other app's
 * content, and the page can't go anywhere else. The page is kept loaded while the document is open
 * and each page of the viewer is a 1000 CSS px slice of it, drawn when asked at the size asked.
 * The text (words and their boxes), links and headings are read from the page once it has settled,
 * for search, selection, links and the table of contents.
 *
 * Everything touching a WebView runs on the main thread.
 */
class WebDocument private constructor(
    private val context: Context,
    private val source: Source,
    private var light: Loaded?,
    /** Done when the page has loaded (or failed to). */
    private val finished: CompletableDeferred<Unit>,
    /** Height in CSS px seen while still loading; null when the page was laid out in full before opening. */
    early: Float?,
    /** The page's height and dark look, when laid out in full before opening. */
    done: Info?,
) : Document {
    /**
     * Where a page starts, in CSS px down the document; the last entry is the end. While the page
     * loads, only full pages are given (they keep their size); the last one is added at the end.
     */
    @Volatile
    private var tops: FloatArray = if (done != null) cut(done.height) else fullPages(early ?: PAGE_HEIGHT)

    @Volatile
    override var hasDarkLook: Boolean = done?.dark ?: false
        private set

    override val pageSizes: List<PageSize> = object : AbstractList<PageSize>() {
        override val size: Int get() = tops.size - 1
        override fun get(index: Int): PageSize = tops.let { PageSize(WIDTH, it[index + 1] - it[index]) }
    }

    private val laidOut = MutableStateFlow(LayoutProgress(tops.size - 1, complete = done != null))

    override val progress: StateFlow<LayoutProgress> = laidOut.asStateFlow()

    override val provisional: Boolean get() = true

    override val pageGaps: Boolean get() = false

    override fun paperWidth(index: Int): Float = PHONE_PAPER_WIDTH

    @Volatile
    override var dark = false
        set(value) {
            field = value && hasDarkLook
        }

    @Volatile
    private var closed = false
    private var darkLoaded: Loaded? = null
    private val darkLoading = Mutex()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Pages are added as the page loads; once it has, it is settled and laid out in full. */
    private val completion = scope.launch {
        if (laidOut.value.complete) return@launch
        val view = light ?: return@launch
        var info: Info? = null
        try {
            withTimeout(LOAD_TIMEOUT_MS * patience) {
                while (!finished.isCompleted) {
                    val h = min(runCatching { view.evaluate(HEIGHT_JS).toFloat() }.getOrDefault(0f), MAX_HEIGHT)
                    if (h >= (tops.size) * PAGE_HEIGHT) {
                        tops = fullPages(h)
                        laidOut.value = LayoutProgress(tops.size - 1, complete = false)
                    }
                    delay(GROW_POLL_MS)
                }
            }
            settle(view, finished)
            info = Info.of(view.evaluate(INFO_JS))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // Shown as far as it got.
            android.util.Log.w("EveryViewer", "Page not laid out in full: ${e.javaClass.simpleName}")
        }
        // The pages given keep their size: a page that ends up shorter keeps them, blank below.
        val shown = (tops.size - 1) * PAGE_HEIGHT
        tops = cut(min(max(info?.height ?: shown, shown), max(MAX_HEIGHT, shown)))
        hasDarkLook = info?.dark ?: false
        laidOut.value = LayoutProgress(tops.size - 1, complete = true)
    }

    /** Reads the text, links and headings once the page is laid out; search, selection and links wait for it. */
    private val content = scope.async {
        completion.join()
        val view = light ?: throw IOException("Closed")
        withTimeout(CONTENT_TIMEOUT_MS * patience) { readContent(view) }
    }

    private suspend fun content(): Content? = try {
        content.await()
    } catch (e: kotlinx.coroutines.CancellationException) {
        if (closed) null else throw e
    } catch (e: Exception) {
        android.util.Log.w("EveryViewer", "Page text not read: ${e.javaClass.simpleName}")
        null
    }

    override suspend fun renderPage(index: Int, widthPx: Int): Bitmap? = render(index, widthPx, dark)

    private suspend fun render(index: Int, widthPx: Int, dark: Boolean): Bitmap? {
        val view = view(dark) ?: return null
        val tops = tops
        if (index >= tops.size - 1) return null
        val top = tops[index]
        val bottom = tops[index + 1]
        val scale = widthPx / WIDTH
        val heightPx = ((bottom - top) * scale).roundToInt().coerceAtLeast(1)
        val bitmap = try {
            Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        } catch (e: OutOfMemoryError) {
            return null
        }
        return withContext(Dispatchers.Main) {
            if (closed || view.dead) {
                bitmap.recycle()
                return@withContext null
            }
            bitmap.eraseColor(if (view.darkLook) DARK_CANVAS else Color.WHITE)
            val canvas = Canvas(bitmap)
            // The view is WIDTH CSS px wide in its own pixels; drawn whole, moved up to the page.
            canvas.scale(widthPx / view.view.width.toFloat(), widthPx / view.view.width.toFloat())
            canvas.translate(0f, -top * view.density)
            view.view.draw(canvas)
            bitmap
        }
    }

    private val reloading = Mutex()

    /**
     * The light page, loaded again if its process has ended (another page's script was stopped,
     * or the system let it go for memory): the same file lays out the same way.
     */
    private suspend fun lightView(): Loaded? {
        val current = light ?: return null
        if (!current.dead || !laidOut.value.complete) return current
        return reloading.withLock {
            val now = light ?: return@withLock null
            if (!now.dead) return@withLock now
            try {
                val (loaded, done) = start(context, source, darkLook = false)
                try {
                    settle(loaded, done)
                } catch (e: Throwable) {
                    withContext(Dispatchers.Main + NonCancellable) { loaded.destroy() }
                    throw e
                }
                withContext(Dispatchers.Main + NonCancellable) {
                    now.destroy()
                    if (closed) loaded.destroy() else light = loaded
                }
                light
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("EveryViewer", "Page not loaded again: ${e.javaClass.simpleName}")
                null
            }
        }
    }

    /** The loaded page in the look asked for; the dark one is loaded the first time it is. */
    private suspend fun view(dark: Boolean): Loaded? {
        if (!dark) return lightView()
        darkLoaded?.takeIf { it.dead }?.let { gone ->
            darkLoading.withLock {
                if (darkLoaded === gone) {
                    withContext(Dispatchers.Main + NonCancellable) { gone.destroy() }
                    darkLoaded = null
                }
            }
        }
        darkLoaded?.let { return it }
        return darkLoading.withLock {
            darkLoaded ?: try {
                start(context, source, darkLook = true).let { (loaded, done) ->
                    try {
                        settle(loaded, done)
                    } catch (e: Throwable) {
                        withContext(Dispatchers.Main + NonCancellable) { loaded.destroy() }
                        throw e
                    }
                    loaded
                }.also { loaded ->
                    if (closed) withContext(Dispatchers.Main + NonCancellable) { loaded.destroy() } else darkLoaded = loaded
                }.takeIf { !closed }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("EveryViewer", "Dark look not loaded: ${e.javaClass.simpleName}")
                null
            } ?: lightView()
        }
    }

    /**
     * For PDF export: the page as a picture at print resolution with its words over it in
     * (almost) clear ink, so the text can be found and copied in other apps.
     */
    override suspend fun drawPage(index: Int, canvas: Canvas): Boolean {
        completion.join()
        val bitmap = render(index, (WIDTH * EXPORT_SCALE).roundToInt(), dark = false) ?: return false
        val top = tops[index]
        val bottom = tops[index + 1]
        canvas.drawBitmap(bitmap, null, RectF(0f, 0f, WIDTH, bottom - top), Paint(Paint.FILTER_BITMAP_FLAG))
        bitmap.recycle()
        val text = content()?.text ?: return true
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(1, 0, 0, 0) }
        text.forEachToken(top, bottom) { start, end, box ->
            val word = text.text.substring(start, end)
            paint.textSize = box.height() * 0.8f
            paint.textScaleX = 1f
            val measured = paint.measureText(word)
            if (measured > 0f) paint.textScaleX = box.width() / measured
            canvas.drawText(word, box.left, box.top - top + box.height() * 0.8f, paint)
        }
        return true
    }

    override suspend fun tableOfContents(): List<TocEntry> {
        val headings = content()?.headings ?: return emptyList()
        return TocEntry.tree(headings.map { h -> place(h.y).let { (page, y) -> TocEntry.Flat(h.level, h.title, page, y) } })
    }

    override fun linkAt(index: Int, x: Float, y: Float): String? {
        val links = if (content.isCompleted && !content.isCancelled) runCatching { content.getCompleted().links }.getOrNull() else null
        return (find(links ?: return null, index, x, y) as? Link.Web)?.url
    }

    override suspend fun link(index: Int, x: Float, y: Float): Link? = find(content()?.links ?: return null, index, x, y)

    private fun find(links: List<PageLink>, index: Int, x: Float, y: Float): Link? {
        val tops = tops
        val px = x * WIDTH
        val py = tops[index] + y * (tops[index + 1] - tops[index])
        // The link under the finger, else the nearest within a little slack (a finger is wider than
        // a mouse), so a link next to another isn't taken for it.
        var hit: PageLink? = null
        var best = SLACK
        for (l in links) for (r in l.rects) {
            val dx = max(0f, max(r.left - px, px - r.right))
            val dy = max(0f, max(r.top - py, py - r.bottom))
            val d = max(dx, dy)
            if (d < best || d == best && hit == null) {
                best = d
                hit = l
                if (d == 0f) break
            }
        }
        if (hit == null) return null
        return when {
            hit.target != null -> place(hit.target).let { (page, f) -> Link.Page(page, f) }
            isWebLink(hit.href) -> Link.Web(hit.href)
            else -> null
        }
    }

    /** The page holding document position [y] (CSS px), and how far down it. */
    private fun place(y: Float): Pair<Int, Float> {
        val tops = tops
        var page = 0
        while (page < tops.size - 2 && tops[page + 1] <= y) page++
        val h = tops[page + 1] - tops[page]
        return page to if (h > 0f) ((y - tops[page]) / h).coerceIn(0f, 1f) else 0f
    }

    override suspend fun search(query: String): List<SearchMatch> {
        val text = content()?.text ?: return emptyList()
        return withContext(Dispatchers.Default) {
            val tops = tops
            text.search(TextSearch.normalize(query)).mapNotNull { rects ->
                val page = pageAt(rects.first().centerY())
                val top = tops[page]
                val h = tops[page + 1] - top
                SearchMatch(page, rects.map { RectF(it.left / WIDTH, (it.top - top) / h, it.right / WIDTH, (it.bottom - top) / h) })
            }
        }
    }

    private fun pageAt(y: Float): Int = place(y).first

    private val pageTexts = LruCache<Int, PageText>(6)

    private suspend fun pageText(index: Int): PageText? {
        pageTexts[index]?.let { return it }
        val text = content()?.text ?: return null
        return withContext(Dispatchers.Default) {
            val tops = tops
            val top = tops[index]
            val bottom = tops[index + 1]
            val h = bottom - top
            val builder = PageText.Builder { RectF(it.left / WIDTH, (it.top - top) / h, it.right / WIDTH, (it.bottom - top) / h) }
            text.collect(top, bottom, builder)
            builder.build().also { pageTexts.put(index, it) }
        }
    }

    override suspend fun selectText(index: Int, from: PointF, to: PointF): TextSelection? = pageText(index)?.select(from, to)

    override suspend fun selectWord(index: Int, at: PointF): TextSelection? = pageText(index)?.word(at)

    override suspend fun close() = withContext(Dispatchers.Main + NonCancellable) {
        if (closed) return@withContext
        closed = true
        scope.cancel()
        light?.destroy()
        light = null
        darkLoading.withLock {
            darkLoaded?.destroy()
            darkLoaded = null
        }
        // What the page kept (local storage and the like) goes with it.
        WebStorage.getInstance().deleteOrigin(source.origin)
    }

    /** The page's process ended. */
    private class Gone : IOException("Page process ended")

    /** Thrown when this device has no WebView to use (missing, disabled, or failing to start). */
    class Unavailable(cause: Throwable?) : IOException("No WebView", cause)

    // ---- What is read from the page ----

    private class Heading(val level: Int, val title: String, val y: Float)

    /** A link: where it goes ([href] as written) and, for one within the page, the y it leads to. */
    private class PageLink(val href: String, val rects: List<RectF>, val target: Float?)

    private class Content(val text: WebText, val links: List<PageLink>, val headings: List<Heading>)

    /** Reads the page's words a slice at a time, so the page stays responsive, then its links and headings. */
    private suspend fun readContent(view: Loaded): Content {
        view.evaluate(TEXT_JS)
        val builder = WebText.Builder()
        while (true) {
            val chunk = JSONObject(view.evaluate("window.__evText($TEXT_SLICE_MS)"))
            builder.add(chunk.getString("t"), chunk.getJSONArray("k"))
            if (chunk.getBoolean("d")) break
        }
        val rest = JSONObject(view.evaluate(LINKS_JS))
        return withContext(Dispatchers.Default) {
            val links = rest.getJSONArray("links").let { a ->
                (0 until a.length()).map { i ->
                    val o = a.getJSONObject(i)
                    val r = o.getJSONArray("r")
                    PageLink(
                        o.getString("h"),
                        (0 until r.length() / 4).map { k -> RectF(r.getDouble(4 * k).toFloat(), r.getDouble(4 * k + 1).toFloat(), r.getDouble(4 * k + 2).toFloat(), r.getDouble(4 * k + 3).toFloat()) },
                        if (o.isNull("y")) null else o.getDouble("y").toFloat(),
                    )
                }
            }
            val headings = rest.getJSONArray("headings").let { a ->
                (0 until a.length()).map { i -> a.getJSONObject(i).let { Heading(it.getInt("l"), it.getString("t"), it.getDouble("y").toFloat()) } }
            }
            Content(builder.build(), links, headings)
        }
    }

    // ---- Loading ----

    /**
     * The file and how to hand it to the page: under its own origin, decoded as [charset] if the page
     * doesn't say, with the PC fonts it names ([PcFonts.script]).
     */
    private class Source(val uri: Uri, val charset: String?, val fonts: String, val origin: String)

    /** The page's height in CSS px, and whether it has a dark look of its own (Android 13 on). */
    private class Info(val height: Float, val dark: Boolean) {
        companion object {
            fun of(json: String): Info {
                val o = JSONObject(json)
                // The page's dark look follows the theme only from Android 13 on.
                return Info(o.getDouble("h").toFloat().coerceIn(1f, MAX_HEIGHT), o.optBoolean("dark") && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            }
        }
    }

    /** Whether the page's process has ended; told by the WebView's client. */
    private class Life {
        @Volatile
        var gone = false
    }

    /** A page loaded in a WebView not shown anywhere, sized to the reading width. */
    private class Loaded(val view: WebView, val density: Float, val darkLook: Boolean, private val life: Life) {
        var destroyed = false
            private set

        /** Closed, or its page's process has ended (it crashed or was let go of for memory): of no more use. */
        val dead: Boolean get() = destroyed || life.gone

        /** Runs [js] in the page and returns its result, a string. Throws if the page doesn't answer in a while (a script that never ends). */
        suspend fun evaluate(js: String): String = withTimeoutOrNull(EVALUATE_TIMEOUT_MS * patience) {
            withContext(Dispatchers.Main) {
                if (dead) throw IOException("Closed")
                suspendCancellableCoroutine { cont ->
                    view.evaluateJavascript(js) { raw ->
                        // The result comes as JSON: a string literal for a string.
                        val value = runCatching { JSONTokener(raw).nextValue() }.getOrNull()
                        if (cont.isActive) cont.resume(value as? String ?: "")
                    }
                }
            }
        } ?: run {
            // A script that never ends holds the page's process, which every page shares: ended,
            // so the others go on (they find it gone and show nothing more).
            withContext(Dispatchers.Main + NonCancellable) {
                if (!destroyed && WebViewFeature.isFeatureSupported(WebViewFeature.WEB_VIEW_RENDERER_TERMINATE)) {
                    runCatching { WebViewCompat.getWebViewRenderProcess(view)?.terminate() }
                }
            }
            throw IOException("Page not answering")
        }

        fun destroy() {
            if (destroyed) return
            destroyed = true
            view.stopLoading()
            view.destroy()
        }
    }

    companion object {
        /** Reading width in CSS px: a phone's (기획서 5.7). */
        const val WIDTH = 480f

        /** The page's viewport height (what `100vh` is), and how tall a page of the viewer is. */
        private const val VIEWPORT_HEIGHT = 1000f
        private const val PAGE_HEIGHT = 1000f

        /** Pages taller than this in all are cut short (a page that keeps growing). */
        private const val MAX_HEIGHT = 2_000_000f

        /** Files read up to this size; the rest is left out. */
        const val MAX_BYTES = 64L * 1024 * 1024

        private const val HEAD_BYTES = 256 * 1024

        /**
         * The time limits on a page are this many times longer: raised by tests on an emulator without
         * hardware acceleration, where a page's process takes longer than them to start. Always 1 in the app.
         */
        @VisibleForTesting
        internal var patience = 1L

        private const val LOAD_TIMEOUT_MS = 20_000L
        private const val SETTLE_TIMEOUT_MS = 5_000L
        private const val TEXT_SLICE_MS = 40
        private const val EXPORT_SCALE = 3f

        /** CSS px around a link that still count as on it. */
        private const val SLACK = 4f

        /**
         * Opens [uri]: as soon as the loading page fills a first page (a long file is shown while
         * the rest loads, as a browser does), or once a short one is laid out in full.
         */
        suspend fun open(context: Context, uri: Uri): Document {
            val (charset, fonts) = withContext(Dispatchers.IO) {
                val head = head(context, uri)
                // Without the fonts the page still opens, its lines a little off.
                charsetFor(head) to runCatching { PcFonts.script(TextDecoding.decode(head)) }.getOrDefault("")
            }
            return try {
                openOnce(context, uri, charset, fonts)
            } catch (e: Gone) {
                // The page process ended while loading: likely one shared with a page that was just
                // stopped (a script that never ended). Once more, in a new one.
                openOnce(context, uri, charset, fonts)
            }
        }

        private suspend fun openOnce(context: Context, uri: Uri, charset: String?, fonts: String): Document {
            val source = Source(uri, charset, fonts, "https://p${UUID.randomUUID().toString().replace("-", "").take(16)}.invalid")
            val (loaded, finished) = start(context, source, darkLook = false)
            try {
                // Shown early only once a first page has loaded and something of it is drawn (some
                // pages show nothing until their scripts have run: those are shown when loaded).
                val early = withTimeout(LOAD_TIMEOUT_MS * patience) {
                    var h = 0f
                    while (!finished.isCompleted) {
                        h = runCatching { loaded.evaluate(HEIGHT_JS).toFloat() }.getOrDefault(0f)
                        if (h >= PAGE_HEIGHT) {
                            visualState(loaded)
                            if (finished.isCompleted || drawsSomething(loaded)) break
                        }
                        delay(EARLY_POLL_MS)
                    }
                    h.takeIf { !finished.isCompleted && it >= PAGE_HEIGHT }
                }
                if (early != null) return WebDocument(context, source, loaded, finished, early, null)
                settle(loaded, finished)
                return WebDocument(context, source, loaded, finished, null, Info.of(loaded.evaluate(INFO_JS)))
            } catch (e: Throwable) {
                withContext(Dispatchers.Main + NonCancellable) {
                    loaded.destroy()
                    WebStorage.getInstance().deleteOrigin(source.origin)
                }
                throw if (e is kotlinx.coroutines.TimeoutCancellationException) IOException("Page did not load", e) else e
            }
        }

        /** Page tops for a page [height] CSS px tall: full pages, the last one the rest. */
        private fun cut(height: Float): FloatArray {
            val count = max(1, kotlin.math.ceil(height / PAGE_HEIGHT).toInt())
            return FloatArray(count + 1) { min(it * PAGE_HEIGHT, height) }.also { it[count] = height }
        }

        /** Page tops for the full pages of [height] (at least one). */
        private fun fullPages(height: Float): FloatArray {
            val count = max(1, (height / PAGE_HEIGHT).toInt())
            return FloatArray(count + 1) { it * PAGE_HEIGHT }
        }

        /** The start of the file: enough to tell its encoding and to hold its style sheet. */
        private fun head(context: Context, uri: Uri): ByteArray =
            context.contentResolver.openInputStream(uri)?.use { input ->
                val buffer = ByteArray(HEAD_BYTES)
                var n = 0
                while (n < buffer.size) {
                    val r = input.read(buffer, n, buffer.size - n)
                    if (r < 0) break
                    n += r
                }
                buffer.copyOf(n)
            } ?: throw java.io.FileNotFoundException(uri.toString())

        /**
         * The encoding to give the page when it declares none: none for a byte order mark or a
         * `<meta charset>` (the WebView reads those), else as for text files (UTF-8, or a guess).
         */
        private fun charsetFor(head: ByteArray): String? {
            if (TextDecoding.bom(head) != null) return null
            if (META_CHARSET.containsMatchIn(String(head, 0, min(head.size, 4096), Charsets.ISO_8859_1))) return null
            return TextDecoding.charsetOf(head).name()
        }

        private val META_CHARSET = Regex("""<meta[^>]*?charset\s*=""", RegexOption.IGNORE_CASE)

        /** Starts loading the page in a new WebView; the deferred is done when it has loaded. */
        @SuppressLint("SetJavaScriptEnabled")
        private suspend fun start(context: Context, source: Source, darkLook: Boolean): Pair<Loaded, CompletableDeferred<Unit>> {
            val finished = CompletableDeferred<Unit>()
            val life = Life()
            val loaded = withContext(Dispatchers.Main) {
                val view = try {
                    // Drawn whole into a canvas of any size, not just what a screen would show.
                    WebView.enableSlowWholeDocumentDraw()
                    // The page's light or dark look (prefers-color-scheme) follows the context's theme.
                    val themed = ContextThemeWrapper(
                        context.applicationContext,
                        if (darkLook) android.R.style.Theme_DeviceDefault_NoActionBar else android.R.style.Theme_DeviceDefault_Light_NoActionBar,
                    )
                    WebView(themed)
                } catch (e: Exception) {
                    // No WebView package, or it is disabled or being updated.
                    throw Unavailable(e)
                }
                val density = context.resources.displayMetrics.density
                view.setBackgroundColor(if (darkLook) DARK_CANVAS else Color.WHITE)
                view.isVerticalScrollBarEnabled = false
                view.isHorizontalScrollBarEnabled = false
                view.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    useWideViewPort = false
                    loadWithOverviewMode = false
                    textZoom = 100
                    allowFileAccess = false
                    allowContentAccess = false
                    blockNetworkLoads = true
                    setGeolocationEnabled(false)
                    setSupportMultipleWindows(false)
                    javaScriptCanOpenWindowsAutomatically = false
                    mediaPlaybackRequiresUserGesture = true
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) safeBrowsingEnabled = false
                }
                CookieManager.getInstance().setAcceptCookie(false)
                CookieManager.getInstance().setAcceptThirdPartyCookies(view, false)
                // Before the page's own scripts: keeps count of the short timers they set, so the page
                // is taken once they have run (content added a moment after loading).
                if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                    WebViewCompat.addDocumentStartJavaScript(view, START_JS + "\n" + source.fonts, setOf("*"))
                }
                view.webChromeClient = Quiet
                view.webViewClient = Client(context, source, finished, life)
                val w = (WIDTH * density).roundToInt()
                val h = (VIEWPORT_HEIGHT * density).roundToInt()
                view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
                view.layout(0, 0, w, h)
                view.loadUrl("${source.origin}/")
                Loaded(view, w / WIDTH, darkLook, life)
            }
            return loaded to finished
        }

        /** Whether the top of the page, drawn small, has anything but white on it. */
        private suspend fun drawsSomething(loaded: Loaded): Boolean = withContext(Dispatchers.Main) {
            if (loaded.dead) return@withContext false
            val w = 60
            val bitmap = Bitmap.createBitmap(w, (w * PAGE_HEIGHT / WIDTH).roundToInt(), Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(Color.WHITE)
                val canvas = Canvas(bitmap)
                canvas.scale(w / loaded.view.width.toFloat(), w / loaded.view.width.toFloat())
                loaded.view.draw(canvas)
                val pixels = IntArray(bitmap.width * bitmap.height)
                bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                pixels.any { it != Color.WHITE }
            } finally {
                bitmap.recycle()
            }
        }

        /** Waits (a while at most) until drawing the view shows the page as it is now. */
        private suspend fun visualState(loaded: Loaded) {
            withTimeoutOrNull(VISUAL_STATE_TIMEOUT_MS * patience) {
                withContext(Dispatchers.Main) {
                    suspendCancellableCoroutine<Unit> { cont ->
                        loaded.view.postVisualStateCallback(0, object : WebView.VisualStateCallback() {
                            override fun onComplete(requestId: Long) {
                                if (cont.isActive) cont.resume(Unit)
                            }
                        })
                    }
                }
            }
        }

        /** Waits for the page to load and settle, then holds it as it is. Throws if it doesn't load. */
        private suspend fun settle(loaded: Loaded, finished: CompletableDeferred<Unit>) {
            try {
                withTimeout(LOAD_TIMEOUT_MS * patience) { finished.await() }
                // Fonts, then until the page stops changing (scripts building it), at most a while.
                loaded.evaluate(SETTLE_JS)
                withTimeout(SETTLE_TIMEOUT_MS * patience) {
                    while (loaded.evaluate("window.__evSettled ? 'y' : ''") != "y") delay(SETTLE_POLL_MS)
                }
                // Held as it is now: no more timers, animations or playing media.
                loaded.evaluate(FREEZE_JS)
                loaded.evaluate(UNROLL_JS)
                // Drawn only once the page as it is now is ready to draw.
                visualState(loaded)
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                throw IOException("Page did not load", e)
            }
        }

        private const val SETTLE_POLL_MS = 30L
        private const val EVALUATE_TIMEOUT_MS = 5_000L
        private const val CONTENT_TIMEOUT_MS = 30_000L

        /** Behind a page in its dark look that gives no background of its own (as a browser's dark canvas). */
        private const val DARK_CANVAS = 0xFF121212.toInt()
        private const val EARLY_POLL_MS = 40L
        private const val GROW_POLL_MS = 250L
        private const val VISUAL_STATE_TIMEOUT_MS = 1000L

        /** No dialogs, prompts or permissions: the page is never shown as such. */
        private object Quiet : WebChromeClient() {
            override fun onJsAlert(view: WebView, url: String, message: String, result: JsResult): Boolean = true.also { result.cancel() }
            override fun onJsConfirm(view: WebView, url: String, message: String, result: JsResult): Boolean = true.also { result.cancel() }
            override fun onJsPrompt(view: WebView, url: String, message: String, defaultValue: String, result: JsPromptResult): Boolean = true.also { result.cancel() }
            override fun onJsBeforeUnload(view: WebView, url: String, message: String, result: JsResult): Boolean = true.also { result.cancel() }
        }

        /** Hands the page its file and nothing else; nothing loads from elsewhere and the page can't leave. */
        private class Client(val context: Context, val source: Source, val finished: CompletableDeferred<Unit>, val life: Life) : WebViewClient() {
            @Volatile
            private var served = false

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url
                if (url.scheme == "data") return null
                if (request.isForMainFrame && url.toString() == "${source.origin}/") {
                    // Once: a page that reloads itself (location.reload, a refresh <meta>) stays as it is,
                    // as a browser leaves a page whose next one answers "no content".
                    if (served) return blocked(204)
                    served = true
                    val input = try {
                        context.contentResolver.openInputStream(source.uri)
                    } catch (_: Exception) {
                        null
                    } ?: return blocked(404)
                    return WebResourceResponse("text/html", source.charset, Limited(input, MAX_BYTES))
                }
                return blocked(403)
            }

            private fun blocked(code: Int): WebResourceResponse =
                WebResourceResponse("text/plain", "utf-8", code, "Blocked", emptyMap(), "".byteInputStream())

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true

            override fun onPageFinished(view: WebView, url: String) {
                finished.complete(Unit)
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                // The page's process ended (it crashed or was let go of for memory): this view is
                // of no more use, but the app goes on.
                life.gone = true
                finished.completeExceptionally(Gone())
                return true
            }
        }

        /** [input] cut off after [limit] bytes. */
        private class Limited(input: InputStream, private var left: Long) : FilterInputStream(input) {
            override fun read(): Int = if (left <= 0) -1 else super.read().also { if (it >= 0) left-- }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (left <= 0) return -1
                return super.read(b, off, min(len.toLong(), left).toInt()).also { if (it > 0) left -= it }
            }
        }

        // ---- Scripts run in the page ----

        /** Counts the page's pending short timers (window.__evTimers.pending()); runs before its own scripts. */
        private val START_JS = """
            (() => {
              const set = window.setTimeout, clear = window.clearTimeout, pending = new Set();
              window.setTimeout = function (fn, ms, ...args) {
                if (typeof fn !== 'function' || (+ms || 0) > 1000) return set.call(this, fn, ms, ...args);
                const id = set.call(this, function () { pending.delete(id); return fn.apply(this, arguments); }, ms, ...args);
                pending.add(id);
                return id;
              };
              window.clearTimeout = function (id) { pending.delete(id); return clear.call(this, id); };
              window.__evTimers = { pending: () => pending.size };
            })();
        """.trimIndent()

        /** Sets window.__evSettled once fonts are in and the page has not changed for a moment (or long enough). */
        private val SETTLE_JS = """
            (() => {
              if (window.__evSettling) return '';
              window.__evSettling = true;
              // Without the count of pending timers (an older WebView), a longer quiet moment instead.
              const QUIET = window.__evTimers ? 150 : 600, LONGEST = 1500, start = performance.now();
              let last = start;
              const mo = new MutationObserver(() => { last = performance.now(); });
              try { mo.observe(document, { subtree: true, childList: true, attributes: true, characterData: true }); } catch (e) {}
              const fonts = document.fonts ? document.fonts.ready : Promise.resolve();
              const done = () => { mo.disconnect(); window.__evSettled = true; };
              const timers = () => window.__evTimers ? window.__evTimers.pending() : 0;
              const tick = () => {
                const now = performance.now();
                if ((now - last >= QUIET && timers() === 0) || now - start >= LONGEST) requestAnimationFrame(() => requestAnimationFrame(done));
                else setTimeout(tick, 50);
              };
              Promise.race([fonts, new Promise(r => setTimeout(r, LONGEST))]).then(tick, tick);
              return '';
            })()
        """.trimIndent()

        /** Stops what would change the page after it is taken: timers, animations, media. */
        private val FREEZE_JS = """
            (() => {
              try {
                const last = setTimeout(() => {}, 0);
                for (let i = 0; i <= last; i++) { clearTimeout(i); clearInterval(i); }
                window.setTimeout = () => 0; window.setInterval = () => 0;
                window.requestAnimationFrame = () => 0;
                const s = document.createElement('style');
                s.textContent = '*,*::before,*::after{animation-play-state:paused!important;transition:none!important;caret-color:transparent!important}';
                (document.head || document.documentElement).appendChild(s);
                for (const m of document.querySelectorAll('video,audio')) { try { m.pause(); } catch (e) {} }
                if (document.activeElement && document.activeElement.blur) document.activeElement.blur();
              } catch (e) {}
              return '';
            })()
        """.trimIndent()

        /**
         * A page that doesn't scroll itself but has a box that does, filling most of the screen (an
         * app-like page: a fixed frame with the text scrolling inside), is opened out: that box and
         * those around it grow to their content, so the whole text is on the pages.
         */
        private val UNROLL_JS = """
            (() => {
              const de = document.documentElement, vh = innerHeight, vw = innerWidth;
              for (let round = 0; round < 3; round++) {
                if (Math.max(de.scrollHeight, document.body ? document.body.scrollHeight : 0) > vh + 10) break;
                let best = null, bestArea = 0;
                for (const el of document.querySelectorAll('body *')) {
                  if (el.scrollHeight <= el.clientHeight + 20) continue;
                  const oy = getComputedStyle(el).overflowY;
                  if (oy !== 'auto' && oy !== 'scroll' && oy !== 'overlay') continue;
                  const r = el.getBoundingClientRect();
                  if (r.height < vh * 0.4 || r.width < vw * 0.5) continue;
                  if (r.width * r.height > bestArea) { best = el; bestArea = r.width * r.height; }
                }
                if (!best) break;
                for (let el = best; el && el !== de; el = el.parentElement) {
                  const st = el.style;
                  st.setProperty('overflow-y', 'visible', 'important');
                  st.setProperty('height', 'auto', 'important');
                  st.setProperty('max-height', 'none', 'important');
                  if (getComputedStyle(el).position === 'fixed') st.setProperty('position', 'absolute', 'important');
                }
                de.style.setProperty('height', 'auto', 'important');
                de.style.setProperty('overflow-y', 'visible', 'important');
              }
              return '';
            })()
        """.trimIndent()

        /** The page's height so far, 0 while the file's page hasn't started (still the blank one before it). */
        private val HEIGHT_JS = """
            (() => {
              if (!document.body || location.protocol !== 'https:') return '0';
              const de = document.documentElement;
              return String(Math.max(de.scrollHeight, document.body.scrollHeight));
            })()
        """.trimIndent()

        /** The page's height, and whether it has a dark look of its own (prefers-color-scheme: dark). */
        private val INFO_JS = """
            (() => {
              const de = document.documentElement, b = document.body;
              const h = Math.max(de.scrollHeight, b ? b.scrollHeight : 0, de.offsetHeight);
              let dark = false;
              const re = /prefers-color-scheme\s*:\s*dark/i;
              const walk = (rules) => {
                for (const r of rules) {
                  if (dark) return;
                  try {
                    if (r.media && re.test(r.media.mediaText || '')) { dark = true; return; }
                    if (r.conditionText && re.test(r.conditionText)) { dark = true; return; }
                    if (r.cssRules) walk(r.cssRules);
                    if (r.styleSheet) walk(r.styleSheet.cssRules);
                  } catch (e) {}
                }
              };
              for (const s of document.styleSheets) {
                try {
                  if (s.media && re.test(s.media.mediaText || '')) dark = true; else walk(s.cssRules);
                } catch (e) {}
                if (dark) break;
              }
              // A page saying it suits dark screens too (color-scheme: light dark) gets a browser's dark colours.
              const scheme = (getComputedStyle(de).colorScheme || '') + ' ' + ((document.querySelector('meta[name="color-scheme"]') || {}).content || '');
              if (/\bdark\b/.test(scheme) && !/\bonly\s+light\b/.test(scheme)) dark = true;
              return JSON.stringify({ h, dark });
            })()
        """.trimIndent()

        /**
         * Defines window.__evText(ms): the page's words in reading order, a slice of about [ms]
         * milliseconds at a time, as {t: text, k: [start, end, left, top, right, bottom, ...] per
         * word (offsets into t), d: done}. Words are runs of letters and digits, or single other
         * characters; between them nothing, a space, or a line break where a new block starts. A word that wraps (a long URL, a line of
         * Chinese) is split where it does, letter by letter.
         */
        private val TEXT_JS = """
            (() => {
              const skip = new Set(['SCRIPT','STYLE','NOSCRIPT','TEMPLATE','TITLE','HEAD','svg:style']);
              const root = document.body || document.documentElement;
              const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT | NodeFilter.SHOW_ELEMENT, {
                acceptNode: n => n.nodeType === 1 && skip.has(n.tagName) ? NodeFilter.FILTER_REJECT : NodeFilter.FILTER_ACCEPT
              });
              const range = document.createRange();
              const cache = new WeakMap();
              const info = el => {
                let v = cache.get(el);
                if (v) return v;
                const cs = getComputedStyle(el);
                v = {
                  shown: cs.visibility === 'visible' && cs.opacity !== '0',
                  pre: /^(pre|pre-wrap|pre-line|break-spaces)$/.test(cs.whiteSpace),
                  inline: cs.display.startsWith('inline') || cs.display === 'contents' || cs.display === 'ruby' || cs.display.startsWith('ruby-')
                };
                cache.set(el, v);
                return v;
              };
              const block = el => { while (el && el !== root) { if (!info(el).inline) return el; el = el.parentElement; } return root; };
              const r1 = v => Math.round(v * 10) / 10;
              let started = false, space = false, newline = false, lastBlock = null;
              window.__evText = (ms) => {
                const t0 = performance.now();
                let t = '';
                const k = [];
                const put = (word, rect, b) => {
                  if (started) t += (b !== lastBlock || newline) ? '\n' : (space ? ' ' : '');
                  started = true; space = false; newline = false; lastBlock = b;
                  k.push(t.length, t.length + word.length, r1(rect.left), r1(rect.top), r1(rect.right), r1(rect.bottom));
                  t += word;
                };
                const ok = r => r.width >= 0.5 && r.height >= 1 && r.right > 0 && r.bottom > 0;
                let n;
                while ((n = walker.nextNode())) {
                  if (n.nodeType === 1) {
                    if (n.tagName === 'BR') space = true;
                    continue;
                  }
                  const p = n.parentElement;
                  if (!p) continue;
                  const inf = info(p);
                  const data = n.data;
                  // Words: runs of letters and digits, or a single other mark (so a letter's place within one is near).
                  const re = /[\p{L}\p{N}\p{M}]+|[^\s\p{L}\p{N}\p{M}]/gu;
                  let m, prevEnd = 0, any = false;
                  while ((m = re.exec(data))) {
                    const gap = data.slice(prevEnd, m.index);
                    if (gap.length) { space = true; if (inf.pre && gap.includes('\n')) newline = true; }
                    prevEnd = m.index + m[0].length;
                    if (!inf.shown) continue;
                    range.setStart(n, m.index); range.setEnd(n, prevEnd);
                    const rs = range.getClientRects();
                    if (rs.length === 0) continue;
                    const b = block(p);
                    if (rs.length === 1) { if (ok(rs[0])) put(m[0], rs[0], b); continue; }
                    // Wrapped: letter by letter, joined again along each line.
                    let piece = '', box = null;
                    for (let i = m.index; i < prevEnd; i++) {
                      const c = data.charCodeAt(i);
                      const len = (c >= 0xD800 && c < 0xDC00) ? 2 : 1;
                      range.setStart(n, i); range.setEnd(n, i + len);
                      const cr = range.getClientRects()[0];
                      const ch = data.substr(i, len);
                      i += len - 1;
                      if (!cr || !ok(cr)) continue;
                      if (box && Math.abs(cr.top - box.top) < Math.max(2, (box.bottom - box.top) / 2)) {
                        piece += ch;
                        box = { left: Math.min(box.left, cr.left), top: Math.min(box.top, cr.top), right: Math.max(box.right, cr.right), bottom: Math.max(box.bottom, cr.bottom) };
                      } else {
                        if (box) put(piece, box, b);
                        piece = ch;
                        box = { left: cr.left, top: cr.top, right: cr.right, bottom: cr.bottom };
                      }
                    }
                    if (box) put(piece, box, b);
                  }
                  if (prevEnd < data.length) { space = true; if (inf.pre && data.slice(prevEnd).includes('\n')) newline = true; }
                  if (performance.now() - t0 > ms) return JSON.stringify({ t, k, d: false });
                }
                return JSON.stringify({ t, k, d: true });
              };
              return '';
            })()
        """.trimIndent()

        /** Links (where to, boxes, and for those within the page the y they lead to) and headings. */
        private val LINKS_JS = """
            (() => {
              const r1 = v => Math.round(v * 10) / 10;
              const links = [];
              for (const a of document.querySelectorAll('a[href], area[href]')) {
                if (links.length >= 20000) break;
                const href = a.getAttribute('href').trim();
                const rs = a.getClientRects();
                if (!rs.length) continue;
                const r = [];
                for (const x of rs) if (x.width > 0 && x.height > 0) r.push(r1(x.left), r1(x.top), r1(x.right), r1(x.bottom));
                if (!r.length) continue;
                let y = null;
                if (href.startsWith('#')) {
                  let id = href.slice(1);
                  try { id = decodeURIComponent(id); } catch (e) {}
                  const target = id ? (document.getElementById(id) || document.getElementsByName(id)[0]) : null;
                  if (target) {
                    let el = target, tr = el.getBoundingClientRect();
                    // A target with no box of its own (an empty anchor, display: contents): the next thing that has one.
                    while (el && tr.width === 0 && tr.height === 0 && el.nextElementSibling === null && el.parentElement) { el = el.parentElement; tr = el.getBoundingClientRect(); }
                    y = r1(Math.max(0, tr.top));
                  } else if (id === '' || id.toLowerCase() === 'top') y = 0;
                  else continue;
                }
                links.push({ h: href, r, y });
              }
              const headings = [];
              for (const h of document.querySelectorAll('h1,h2,h3,h4,h5,h6')) {
                const b = h.getBoundingClientRect();
                if (b.width === 0 && b.height === 0) continue;
                const t = (h.innerText || h.textContent || '').replace(/\s+/g, ' ').trim().slice(0, 200);
                if (t) headings.push({ l: +h.tagName[1] - 1, t, y: r1(Math.max(0, b.top)) });
                if (headings.length >= 5000) break;
              }
              return JSON.stringify({ links, headings });
            })()
        """.trimIndent()
    }
}

/**
 * A page's words in reading order: [text] (words with a space or line break between them), and for
 * each word where it starts and ends in [text] and its box in CSS px down the page. A letter's box
 * is its share of its word's.
 */
internal class WebText(
    val text: String,
    private val starts: IntArray,
    private val ends: IntArray,
    /** left, top, right, bottom of each word, in turn. */
    private val boxes: FloatArray,
) {
    private val count get() = starts.size

    /** Lowercased [text], letter for letter (so offsets stay the same), line breaks as spaces. */
    private val lower: String by lazy {
        val chars = CharArray(text.length) { text[it].let { c -> if (c == '\n') ' ' else c.lowercaseChar() } }
        String(chars)
    }

    /** The word holding [offset] of [text], or the one before it (between words). */
    private fun wordAt(offset: Int): Int {
        var lo = 0
        var hi = count - 1
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (starts[mid] <= offset) {
                found = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return found
    }

    private fun box(i: Int) = RectF(boxes[4 * i], boxes[4 * i + 1], boxes[4 * i + 2], boxes[4 * i + 3])

    /** Letters [from, to) of word [i]: its share of the word's box. */
    private fun part(i: Int, from: Int, to: Int): RectF {
        val b = box(i)
        val n = (ends[i] - starts[i]).coerceAtLeast(1)
        val w = b.width() / n
        // Right-to-left words (Arabic, Hebrew) start at the right.
        return if (rightToLeft(i)) {
            RectF(b.right - (to - starts[i]) * w, b.top, b.right - (from - starts[i]) * w, b.bottom)
        } else {
            RectF(b.left + (from - starts[i]) * w, b.top, b.left + (to - starts[i]) * w, b.bottom)
        }
    }

    private fun rightToLeft(i: Int): Boolean {
        for (c in starts[i] until ends[i]) {
            when (Character.getDirectionality(text[c])) {
                Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> return true
                Character.DIRECTIONALITY_LEFT_TO_RIGHT -> return false
            }
        }
        return false
    }

    /** Every place [query] (already normalized) occurs, as one rectangle per line, at most [TextSearch.MAX_MATCHES]. */
    fun search(normalized: String): List<List<RectF>> {
        // Words are taken apart by one space or line break, however the query spaces them.
        val query = normalized.replace(SPACES, " ")
        if (query.isBlank() || count == 0) return emptyList()
        val result = mutableListOf<List<RectF>>()
        var from = 0
        while (result.size < TextSearch.MAX_MATCHES) {
            val start = lower.indexOf(query, from)
            if (start < 0) break
            val end = start + query.length
            from = end
            val rects = mutableListOf<RectF>()
            var i = max(0, wordAt(start))
            while (i < count && starts[i] < end) {
                if (ends[i] > start) {
                    val r = part(i, max(start, starts[i]), min(end, ends[i]))
                    val last = rects.lastOrNull()
                    if (last != null && kotlin.math.abs(last.centerY() - r.centerY()) < last.height() / 2) last.union(r) else rects += r
                }
                i++
            }
            if (rects.isNotEmpty()) result += rects
        }
        return result
    }

    /** Calls [action] for each word whose middle is between [top] and [bottom]. */
    fun forEachToken(top: Float, bottom: Float, action: (start: Int, end: Int, box: RectF) -> Unit) {
        for (i in 0 until count) {
            val cy = (boxes[4 * i + 1] + boxes[4 * i + 3]) / 2
            if (cy >= top && cy < bottom) action(starts[i], ends[i], box(i))
        }
    }

    /** The characters between [top] and [bottom], with the spaces and line breaks between words. */
    fun collect(top: Float, bottom: Float, sink: com.tabpdf.doc.TextSink) {
        var previous = -1
        for (i in 0 until count) {
            val b = box(i)
            if (b.centerY() < top || b.centerY() >= bottom) continue
            if (previous >= 0) {
                val gap = text.substring(ends[previous], starts[i])
                val p = box(previous)
                if (gap.contains('\n')) {
                    sink.endBlock()
                } else if (gap.isNotEmpty()) {
                    // A space between two words on one line covers the gap; across lines, it sits at the end of the first.
                    val sameLine = kotlin.math.abs(p.centerY() - b.centerY()) < p.height() / 2
                    sink.char(' ', if (sameLine && b.left >= p.right) RectF(p.right, p.top, b.left, p.bottom) else RectF(p.right, p.top, p.right, p.bottom))
                }
            }
            for (c in starts[i] until ends[i]) sink.char(text[c], part(i, c, c + 1))
            previous = i
        }
        sink.endBlock()
    }

    private companion object {
        val SPACES = Regex("\\s+")
    }

    class Builder {
        private val text = StringBuilder()
        private var starts = IntArray(1024)
        private var ends = IntArray(1024)
        private var boxes = FloatArray(4096)
        private var count = 0

        /** A slice from the page script: [t] goes after the text so far, [k] its words (offsets into [t]). */
        fun add(t: String, k: JSONArray) {
            val base = text.length
            text.append(t)
            val n = k.length() / 6
            if (count + n > starts.size) {
                val size = max(starts.size * 2, count + n)
                starts = starts.copyOf(size)
                ends = ends.copyOf(size)
                boxes = boxes.copyOf(size * 4)
            }
            for (j in 0 until n) {
                starts[count] = base + k.getInt(6 * j)
                ends[count] = base + k.getInt(6 * j + 1)
                for (e in 0 until 4) boxes[4 * count + e] = k.getDouble(6 * j + 2 + e).toFloat()
                count++
            }
        }

        fun build() = WebText(text.toString(), starts.copyOf(count), ends.copyOf(count), boxes.copyOf(count * 4))
    }
}
