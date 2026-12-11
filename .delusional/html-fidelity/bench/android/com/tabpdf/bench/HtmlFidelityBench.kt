package com.tabpdf.bench

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tabpdf.MainActivity
import com.tabpdf.doc.Document
import com.tabpdf.doc.Documents
import com.tabpdf.doc.FileFormats
import com.tabpdf.doc.Link
import com.tabpdf.doc.awaitComplete
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.random.Random

/**
 * Measuring device for .delusional/html-fidelity (not a check; not part of the app's tests).
 * For each file in files/bench-in/: the reference (this device's WebView, 480 CSS px wide, scripts
 * on, no network) gives the visible words with their boxes, in-page links and a picture; the app
 * opens the same file through the public [Document] interface only (search, link, renderPage) so
 * any implementation is measured the same way. Writes files/bench-out/<name>.json, -ref.png, -app.png;
 * bench/score.py on the PC turns them into numbers.
 *
 * Run (built with -PhtmlBench):
 *   adb shell am instrument -w -e class com.tabpdf.bench.HtmlFidelityBench io.github.itic1721.everyviewer.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(AndroidJUnit4::class)
class HtmlFidelityBench {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val main = Handler(Looper.getMainLooper())

    @Test
    fun measureAll() {
        val input = File(context.filesDir, "bench-in")
        val only = InstrumentationRegistry.getArguments().getString("only")
        val files = input.listFiles().orEmpty().filter { it.isFile && (only == null || it.nameWithoutExtension == only) }.sortedBy { it.name }
        assumeTrue(files.isNotEmpty())
        val output = File(context.filesDir, "bench-out").apply { if (only == null) deleteRecursively(); mkdirs() }
        instrumentation.runOnMainSync { WebView.enableSlowWholeDocumentDraw() }
        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        try {
            for (file in files) {
                val result = JSONObject().put("name", file.nameWithoutExtension)
                val started = System.nanoTime()
                val ref = runCatching { reference(activity, file, File(output, "${file.nameWithoutExtension}-ref.png")) }
                result.put("refMs", (System.nanoTime() - started) / 1_000_000)
                val refJson = ref.getOrElse { JSONObject().put("error", it.toString()) }
                result.put("ref", refJson)
                if (ref.isSuccess) {
                    val appStarted = System.nanoTime()
                    val app = runCatching { runBlocking { app(file, refJson, File(output, "${file.nameWithoutExtension}-app.png")) } }
                    result.put("appMs", (System.nanoTime() - appStarted) / 1_000_000)
                    result.put("app", app.getOrElse { JSONObject().put("error", it.toString()) })
                }
                File(output, "${file.nameWithoutExtension}.json").writeText(result.toString())
                android.util.Log.i("HtmlBench", "${file.name}: done")
            }
        } finally {
            activity.finish()
        }
    }

    // ---- Reference: the device's WebView ----

    @SuppressLint("SetJavaScriptEnabled")
    private fun reference(activity: Activity, file: File, png: File): JSONObject {
        val density = context.resources.displayMetrics.density
        val widthPx = (VIEWPORT * density).toInt()
        val heightPx = (VIEWPORT_HEIGHT * density).toInt()
        var web: WebView? = null
        val loaded = CountDownLatch(1)
        instrumentation.runOnMainSync {
            val w = WebView(activity)
            w.setBackgroundColor(Color.WHITE)
            w.settings.apply {
                javaScriptEnabled = true
                useWideViewPort = false
                loadWithOverviewMode = false
                textZoom = 100
                allowFileAccess = false
                allowContentAccess = false
                blockNetworkLoads = true
                domStorageEnabled = true
            }
            w.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                    if (request.url.scheme == "data") null else WebResourceResponse("text/plain", "utf-8", "".byteInputStream())

                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                override fun onPageFinished(view: WebView, url: String) = loaded.countDown()
            }
            val holder = FrameLayout(activity)
            holder.addView(w, FrameLayout.LayoutParams(widthPx, heightPx))
            (activity.window.decorView as ViewGroup).addView(holder, ViewGroup.LayoutParams(widthPx, heightPx))
            // Read here so the page's text is not held while the app side runs (corpus files are UTF-8).
            w.loadDataWithBaseURL("https://bench.invalid/", String(file.readBytes(), Charsets.UTF_8), "text/html", "utf-8", null)
            web = w
        }
        try {
            loaded.await(30, TimeUnit.SECONDS)
            Thread.sleep(SETTLE_MS)
            val fontsReady = CountDownLatch(1)
            instrumentation.runOnMainSync {
                web!!.evaluateJavascript("document.fonts ? document.fonts.ready.then(()=>1) : 1") { fontsReady.countDown() }
            }
            fontsReady.await(5, TimeUnit.SECONDS)
            Thread.sleep(300)
            val json = evaluate(web!!, EXTRACT_JS)
            val out = JSONObject(json)
            val h = out.getDouble("h").toFloat().coerceIn(1f, MAX_HEIGHT)
            val bitmap = Bitmap.createBitmap(VIEWPORT.toInt(), h.toInt(), Bitmap.Config.ARGB_8888)
            instrumentation.runOnMainSync {
                val canvas = Canvas(bitmap)
                canvas.drawColor(Color.WHITE)
                canvas.scale(1f / density, 1f / density)
                web!!.draw(canvas)
            }
            png.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            out.put("webview", WebView.getCurrentWebViewPackage()?.versionName)
            return out
        } finally {
            instrumentation.runOnMainSync {
                web?.let { w -> (w.parent?.parent as? ViewGroup)?.removeView(w.parent as FrameLayout); w.destroy() }
            }
        }
    }

    private fun evaluate(web: WebView, js: String): String {
        val latch = CountDownLatch(1)
        var result = ""
        instrumentation.runOnMainSync { web.evaluateJavascript(js) { result = it; latch.countDown() } }
        latch.await(30, TimeUnit.SECONDS)
        return JSONArray("[$result]").getString(0) // evaluateJavascript returns a JSON string literal
    }

    // ---- The app, through Document only ----

    private suspend fun app(file: File, ref: JSONObject, png: File): JSONObject {
        val uri = Uri.fromFile(file)
        val format = FileFormats.detect(context, uri, file.name)
        val doc = Documents.open(context, uri, file.name, format)
        try {
            runCatching { doc.awaitComplete() }
            val out = JSONObject().put("format", format.toString()).put("pages", doc.pageCount)
            val tops = FloatArray(doc.pageCount + 1)
            for (i in 0 until doc.pageCount) {
                val s = doc.pageSizes[i]
                tops[i + 1] = tops[i] + VIEWPORT * s.aspect
            }
            out.put("h", tops[doc.pageCount])
            // Anchor words: unique (as a substring, ignoring case) in the reference's visible text.
            val words = ref.getJSONArray("words")
            val joined = buildString { for (i in 0 until words.length()) append(words.getJSONArray(i).getString(0).lowercase()).append(' ') }
            // Candidates in a fixed random order, tested until MAX_ANCHORS are found (testing every word
            // would scan the text once per word: hours on a long page).
            val anchors = ArrayList<Int>()
            for ((tried, i) in (0 until words.length()).shuffled(Random(42)).withIndex()) {
                if (anchors.size >= MAX_ANCHORS || tried >= MAX_TRIES) break
                val w = words.getJSONArray(i).getString(0).lowercase()
                if (w.length >= 3 && joined.indexOf(w) == joined.lastIndexOf(w)) anchors += i
            }
            anchors.sort()
            val found = JSONArray()
            for (i in anchors) {
                val r = words.getJSONArray(i)
                val cx = r.getDouble(1) + r.getDouble(3) / 2
                val cy = r.getDouble(2) + r.getDouble(4) / 2
                val box = nearest(doc, tops, r.getString(0), cx, cy)
                found.put(JSONArray().put(i).put(box ?: JSONObject.NULL))
            }
            out.put("anchors", found)
            // In-page links: find the link's text, then ask the document what tapping it does.
            val links = ref.getJSONArray("links")
            val linkOut = JSONArray()
            for (k in 0 until links.length()) {
                val l = links.getJSONObject(k)
                val box = nearest(doc, tops, l.getString("text"), l.getDouble("x"), l.getDouble("y"))
                var target: Any = JSONObject.NULL
                if (box != null) {
                    val x = box.getDouble(0) + box.getDouble(2) / 2
                    val y = box.getDouble(1) + box.getDouble(3) / 2
                    val page = (0 until doc.pageCount).lastOrNull { tops[it] <= y } ?: 0
                    val pageH = tops[page + 1] - tops[page]
                    val link = doc.link(page, (x / VIEWPORT).toFloat(), ((y - tops[page]) / pageH).toFloat())
                    if (link is Link.Page) target = tops[link.page] + (link.y ?: 0f) * (tops[link.page + 1] - tops[link.page])
                }
                linkOut.put(JSONArray().put(k).put(target))
            }
            out.put("links", linkOut)
            // Picture: pages at 1 px per CSS px, stacked.
            val h = tops[doc.pageCount].coerceIn(1f, MAX_HEIGHT)
            val bitmap = Bitmap.createBitmap(VIEWPORT.toInt(), h.toInt(), Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            for (i in 0 until doc.pageCount) {
                if (tops[i] >= h) break
                val page = doc.renderPage(i, VIEWPORT.toInt()) ?: continue
                canvas.drawBitmap(page, 0f, tops[i], null)
            }
            png.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            return out
        } finally {
            doc.close()
        }
    }

    /** The match of [text] nearest the reference centre, as [x, y, w, h] in CSS px down the document. */
    private suspend fun nearest(doc: Document, tops: FloatArray, text: String, cx: Double, cy: Double): JSONArray? {
        var best: JSONArray? = null
        var bestD = Double.MAX_VALUE
        for (m in doc.search(text)) {
            val r = m.rects.firstOrNull() ?: continue
            val pageH = tops[m.page + 1] - tops[m.page]
            val x = r.left * VIEWPORT
            val y = tops[m.page] + r.top * pageH
            val w = r.width() * VIEWPORT
            val h = r.height() * pageH
            val d = abs(x + w / 2 - cx) + abs(y + h / 2 - cy)
            if (d < bestD) {
                bestD = d
                best = JSONArray().put(x.toDouble()).put(y.toDouble()).put(w.toDouble()).put(h.toDouble())
            }
        }
        return best
    }

    companion object {
        const val VIEWPORT = 480f
        const val VIEWPORT_HEIGHT = 1000f
        const val MAX_HEIGHT = 20000f
        const val MAX_ANCHORS = 300
        const val MAX_TRIES = 5000
        const val SETTLE_MS = 1500L

        /** Visible words (letters/digits runs) with their first box, and in-page links with their targets. */
        val EXTRACT_JS = """
            (() => {
              const sx = window.scrollX, sy = window.scrollY;
              const words = [];
              const root = document.body || document.documentElement;
              const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT);
              const re = /[\p{L}\p{N}]+/gu;
              const skip = new Set(['SCRIPT','STYLE','NOSCRIPT','TEMPLATE','TITLE']);
              let n;
              while ((n = walker.nextNode())) {
                const p = n.parentElement;
                if (!p || skip.has(p.tagName)) continue;
                const cs = getComputedStyle(p);
                if (cs.visibility !== 'visible' || parseFloat(cs.opacity) === 0) continue;
                const t = n.data; re.lastIndex = 0; let m;
                while ((m = re.exec(t))) {
                  const r = document.createRange();
                  r.setStart(n, m.index); r.setEnd(n, m.index + m[0].length);
                  const rs = r.getClientRects();
                  if (!rs.length) continue;
                  const b = rs[0];
                  if (b.width < 1 || b.height < 4 || b.right + sx < 0 || b.bottom + sy < 0) continue;
                  words.push([m[0], b.left + sx, b.top + sy, b.width, b.height]);
                }
              }
              const links = [];
              for (const a of document.querySelectorAll('a[href^="#"]')) {
                const id = decodeURIComponent(a.getAttribute('href').slice(1));
                if (!id) continue;
                const target = document.getElementById(id) || document.getElementsByName(id)[0];
                const text = (a.textContent || '').trim();
                if (!target || text.length < 3) continue;
                const ar = a.getClientRects()[0];
                const tr = target.getBoundingClientRect();
                if (!ar || ar.width < 1) continue;
                links.push({ text: text.slice(0, 60), x: ar.left + sx + ar.width / 2, y: ar.top + sy + ar.height / 2, target: tr.top + sy });
              }
              const de = document.documentElement;
              return JSON.stringify({ w: de.scrollWidth, h: Math.max(de.scrollHeight, document.body ? document.body.scrollHeight : 0), words, links });
            })()
        """.trimIndent()
    }
}
