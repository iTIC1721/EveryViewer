package com.tabpdf.doc

import android.net.Uri
import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tabpdf.doc.html.WebDocument
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/**
 * Lines start where Word, PowerPoint and a PC's browser start them (기획서 5.7). The files in
 * assets/line-fit/ were made with those programs (tools/line-fit.ps1, line-fit.py); lines.txt holds
 * each line's first letters and where they are. A line broken a word early or late, or put a line
 * too low, throws off the ones after it.
 */
@RunWith(AndroidJUnit4::class)
class LineFitTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private class Line(val page: Int, val left: Float, val middle: Float, val start: String)

    private val expected: Map<String, List<Line>> = instrumentation.context.assets.open("line-fit/lines.txt").bufferedReader().readLines()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .map { it.split('\t') }
        .groupBy({ it[0] }) { Line(it[1].toInt(), it[2].toFloat(), it[3].toFloat(), it[4]) }

    /** What is wrong in the files ending in [ending]: those with more than [allowed] of their lines more than [points] off. */
    private fun misplaced(ending: String, format: FileFormat, allowed: Float, points: Float, pageHeight: Float): List<String> = runBlocking {
        val files = expected.filterKeys { it.endsWith(ending) }
        assertTrue("files to compare", files.isNotEmpty())
        files.mapNotNull { (name, lines) ->
            val file = File(instrumentation.targetContext.cacheDir, name)
            instrumentation.context.assets.open("line-fit/$name").use { input -> file.outputStream().use { input.copyTo(it) } }
            val doc = Documents.open(instrumentation.targetContext, Uri.fromFile(file), name, format)
            try {
                val found = lines.map { it.start }.distinct().associateWith { doc.search(it) }
                val off = lines.filter { line ->
                    found.getValue(line.start).none { match ->
                        val r = match.rects.first()
                        // A browser's page is as long as the text: its last one is shorter.
                        val height = if (ending == ".html") WebDocument.WIDTH * doc.pageSizes[match.page].aspect else pageHeight
                        match.page == line.page && abs(r.left - line.left) < 0.015f &&
                            abs((r.top + r.bottom) / 2 * height - line.middle * pageHeight) < points
                    }
                }
                if (off.size <= lines.size * allowed) null
                else "$name: ${off.size} of ${lines.size} lines, first page ${off[0].page + 1} \"${off[0].start}\""
            } finally {
                doc.close()
                file.delete()
            }
        }
    }

    @Test
    fun wordsLines() = assertEquals(emptyList<String>(), misplaced(".docx", FileFormat.Docx, allowed = 0f, points = 4f, pageHeight = 841.9f))

    /** A few lines in a hundred end within a hair of the box's edge and may go either way. */
    @Test
    fun powerPointsLines() = assertEquals(emptyList<String>(), misplaced(".pptx", FileFormat.Pptx, allowed = 0.1f, points = 8f, pageHeight = 540f))

    @Test
    fun aPcBrowsersLines() {
        // Fonts can't be scaled by an older one: the lines then break as the device's fonts have them.
        val version = WebView.getCurrentWebViewPackage()?.versionName?.substringBefore('.')?.toIntOrNull() ?: 0
        assumeTrue("WebView 92 or later", version >= 92)
        assertEquals(emptyList<String>(), misplaced(".html", FileFormat.Html, allowed = 0f, points = 8f, pageHeight = 1000f))
    }
}
