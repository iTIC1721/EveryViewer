package com.tabpdf.bench

import android.net.Uri
import android.os.Debug
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tabpdf.doc.Document
import com.tabpdf.doc.html.HtmlDocument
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
 * Reports lines "mode engine file ms heapKb" as instrumentation status "timing" (am instrument -r).
 *
 *   -e mode warm [-e engines old,web] : one warm-up open per engine, then [ROUNDS] rounds, engines alternating, every file.
 *   -e mode cold -e engine web|old -e file name : one open (run in a fresh process, after force-stop).
 */
@RunWith(AndroidJUnit4::class)
class OpenTiming {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private suspend fun open(engine: String, file: File): Document =
        if (engine == "web") WebDocument.open(context, Uri.fromFile(file)) else HtmlDocument.open(context, Uri.fromFile(file))

    /** Milliseconds from opening to the first page drawn. */
    private fun time(engine: String, file: File): Long = runBlocking {
        val start = SystemClock.elapsedRealtime()
        val doc = open(engine, file)
        try {
            doc.renderPage(0, 1080)?.recycle()
            SystemClock.elapsedRealtime() - start
        } finally {
            doc.close()
        }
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
        fun record(mode: String, engine: String, file: File, ms: Long) {
            val heap = (Debug.getNativeHeapAllocatedSize() + Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }) / 1024
            InstrumentationRegistry.getInstrumentation().sendStatus(0, android.os.Bundle().apply { putString("timing", "$mode $engine ${file.nameWithoutExtension} $ms $heap") })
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
