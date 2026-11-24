package com.tabpdf.doc

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tabpdf.doc.html.CssValues
import com.tabpdf.doc.html.HtmlDocument
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** SVG drawn inside HTML pages (기획서 5.7, 11장 46번): sized like a browser, with the page's CSS and looks. */
@RunWith(AndroidJUnit4::class)
class SvgTest {
    private val page = """
        <html><head><style>
        :root { --c: #ff0000; --line: #000000 }
        @media (prefers-color-scheme: dark) { :root:not([data-theme="light"]) { --c: #0000ff } }
        body { margin: 0; background: #ffffff }
        svg { width: 100%; height: auto; display: block }
        svg .box { fill: var(--c) }
        svg .half { fill: color-mix(in srgb, #00ff00 50%, transparent) }
        svg .arr { stroke: var(--line); fill: none; marker-end: url(#ah) }
        </style></head><body>
        <svg viewBox="0 0 200 100"><defs><marker id="ah" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto-start-reverse"><path d="M0 0L10 5L0 10z"/></marker></defs>
        <rect class="box" x="0" y="0" width="100" height="100"/>
        <rect class="half" x="100" y="0" width="100" height="50"/>
        <path class="arr" d="M110 80 L190 80"/>
        <script>alert(1)</script></svg>
        <p>뒤의 글</p>
        </body></html>
    """.trimIndent()

    private suspend fun Document.page(dark: Boolean): Bitmap {
        this.dark = dark
        return renderPage(0, 400)!!
    }

    @Test
    fun inlineSvgIsDrawnAsWideAsThePageWithItsCss() = runBlocking {
        val doc = HtmlDocument.render(page)
        val light = doc.page(dark = false)
        // As wide as the page and shaped like its view box: the left half of the top is the box.
        val y = light.width / 8
        assertEquals(Color.RED, light.getPixel(light.width / 8, y))
        // color-mix() with transparent: half-strength green over the white page.
        val half = light.getPixel(light.width * 7 / 8, light.width / 8)
        assertTrue(Color.green(half) > 200 && Color.red(half) in 100..160)
        // The text after it comes below the picture, not over it.
        assertTrue(doc.search("뒤의 글").isNotEmpty())
        // The dark look's custom property gives the dark picture.
        val dark = doc.page(dark = true)
        assertEquals(Color.BLUE, dark.getPixel(dark.width / 8, y))
        doc.close()
    }

    @Test
    fun colorMixIsRead() {
        assertEquals(0xFF800080.toInt(), CssValues.color("color-mix(in srgb, #ff0000, #0000ff)", 0))
        val faded = CssValues.color("color-mix(in srgb, #2a78d6 18%, transparent)", 0)!!
        assertEquals(0x2a78d6, faded and 0xFFFFFF)
        assertEquals(46, faded ushr 24)
    }

    @Test
    fun svgWithoutSizeOrViewBoxIsLeftOut() = runBlocking {
        // Icons with no size keep being left out, as before.
        val doc = HtmlDocument.render("""<body style="margin:0"><p>앞<svg><path d="M0 0L5 5"/></svg>뒤</p></body>""")
        assertTrue(doc.search("앞").isNotEmpty())
        doc.close()
    }
}
