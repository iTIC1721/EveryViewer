package com.tabpdf.bench

import android.net.Uri
import android.os.Debug
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tabpdf.doc.Document
import com.tabpdf.doc.html.HtmlDocument
import com.tabpdf.doc.awaitComplete
import com.tabpdf.doc.html.WebDocument
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Measuring device for the invariants of .delusional/html-fidelity: how long an HTML file takes
 * from opening to its first page drawn at a phone's width (1080 px), with the app's own layout
 * ("old", [HtmlDocument]) and the WebView's ("web", [WebDocument]), in the same build.
 * Files: the test APK's assets (bench/timing.sh packs them, -PbenchTiming=<dir>), copied to files/timing-in/.
 * Reports lines "mode engine file firstMs heapKb blank fullMs" as instrumentation status "timing" (am instrument -r).
 *
 *   -e mode warm [-e engines old,web] : one warm-up open per engine, then [ROUNDS] rounds, engines alternating, every file.
 *   -e mode cold -e engine web|old -e file name : one open (run in a fresh process, after force-stop).
 */
@RunWith(AndroidJUnit4::class)
class OpenTiming {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private suspend fun open(engine: String, file: File): Document =
        if (engine == "web") WebDocument.open(context, Uri.fromFile(file)) else HtmlDocument.open(context, Uri.fromFile(file))

    /** One open: ms to the first page drawn, whether that page had anything on it, and ms until laid out in full with its text read. */
    private class Timed(val first: Long, val blank: Boolean, val full: Long)

    private fun time(engine: String, file: File): Timed = runBlocking {
        val start = SystemClock.elapsedRealtime()
        val doc = open(engine, file)
        try {
            val page = doc.renderPage(0, 1080)
            val first = SystemClock.elapsedRealtime() - start
            val blank = page == null || isBlank(page)
            page?.recycle()
            // The rest a reader waits for: the whole page laid out and its text (search) read.
            doc.awaitComplete()
            doc.search("the")
            Timed(first, blank, SystemClock.elapsedRealtime() - start)
        } finally {
            doc.close()
        }
    }

    /** No pixel off white in a coarse grid. */
    private fun isBlank(b: android.graphics.Bitmap): Boolean {
        for (y in 0 until b.height step 8) for (x in 0 until b.width step 8) if (b.getPixel(x, y) != android.graphics.Color.WHITE) return false
        return true
    }

    @Test
    fun measure() {
        val args = InstrumentationRegistry.getArguments()
        val dir = File(context.filesDir, "timing-in").apply { mkdirs() }
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        for (name in assets.list("").orEmpty().filter { it.endsWith(".html") }) {
            val target = File(dir, name)
            if (!target.exists()) assets.open(name).use { input -> target.outputStream().use { input.copyTo(it) } }
        }
        val files = dir.listFiles().orEmpty().filter { it.isFile }.sortedBy { it.name }
        assumeTrue(files.isNotEmpty())
        fun record(mode: String, engine: String, file: File, t: Timed) {
            val heap = (Debug.getNativeHeapAllocatedSize() + Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }) / 1024
            InstrumentationRegistry.getInstrumentation().sendStatus(0, android.os.Bundle().apply { putString("timing", "$mode $engine ${file.nameWithoutExtension} ${t.first} $heap ${if (t.blank) 1 else 0} ${t.full}") })
        }
        when (args.getString("mode", "warm")) {
            "cold" -> {
                val engine = args.getString("engine", "web")
                val file = files.first { it.nameWithoutExtension == args.getString("file") }
                record("cold", engine, file, time(engine, file))
            }
            else -> {
                val engines = args.getString("engines")?.split(',') ?: ENGINES
                for (engine in engines) time(engine, files.first())
                repeat(ROUNDS) {
                    for (file in files) for (engine in engines) record("warm", engine, file, time(engine, file))
                }
            }
        }
    }

    companion object {
        const val ROUNDS = 10
        val ENGINES = listOf("old", "web")
    }
}
