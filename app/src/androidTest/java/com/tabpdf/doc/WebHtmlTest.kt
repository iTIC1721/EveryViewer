package com.tabpdf.doc

import com.tabpdf.NeedsDevice
import com.tabpdf.patience
import android.graphics.Color
import android.graphics.PointF
import android.net.Uri
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tabpdf.doc.html.WebDocument
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/** HTML laid out and drawn by the WebView (기획서 5.7): layout as a browser's, text, links, and nothing let out. */
@Category(NeedsDevice::class)
@RunWith(AndroidJUnit4::class)
class WebHtmlTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(context.cacheDir, "web-html-test").apply { mkdirs() }

    @Before
    fun setUp() {
        WebDocument.patience = patience(1)
    }

    @After
    fun cleanUp() {
        WebDocument.patience = 1
        dir.deleteRecursively()
    }

    private suspend fun open(html: String, name: String = "page.html"): Document {
        val file = File(dir, name).apply { writeText(html) }
        return WebDocument.open(context, Uri.fromFile(file))
    }

    /** Where [text] is found first, in CSS px down the document: left, top. */
    private suspend fun Document.at(text: String): PointF? {
        val m = search(text).firstOrNull() ?: return null
        val r = m.rects.first()
        var top = 0f
        for (i in 0 until m.page) top += WebDocument.WIDTH * pageSizes[i].aspect
        return PointF(r.left * WebDocument.WIDTH, top + r.top * WebDocument.WIDTH * pageSizes[m.page].aspect)
    }

    @Test
    fun layoutIsTheBrowsers() = runBlocking {
        val doc = open(
            """<body style="margin:0;font:16px sans-serif">
               <div style="display:flex"><div style="width:100px">왼쪽칸</div><div style="flex:1">오른쪽칸</div></div>
               <div style="display:grid;grid-template-columns:1fr 1fr"><div>첫칸</div><div>둘째칸</div></div>
               <div style="float:right">떠있음</div>
               <p style="margin-top:2000px">아래쪽</p></body>"""
        )
        val left = doc.at("왼쪽칸")!!
        val right = doc.at("오른쪽칸")!!
        assertEquals(0f, left.x, 1f)
        assertEquals(100f, right.x, 1f)
        assertEquals(left.y, right.y, 1f)
        assertEquals(240f, doc.at("둘째칸")!!.x, 1f)
        assertTrue(doc.at("떠있음")!!.x > 300f)
        // A page longer than one slice comes as several, the text where the browser puts it.
        assertTrue(doc.pageCount >= 2)
        assertTrue(doc.at("아래쪽")!!.y > 2000f)
        assertFalse(doc.pageGaps)
        doc.close()
    }

    @Test
    fun scriptsBuildThePage() = runBlocking {
        val doc = open(
            """<body><div id="x"></div><script>
               document.getElementById('x').textContent = '스크립트로만든글';
               setTimeout(() => document.body.insertAdjacentHTML('beforeend', '<p>조금뒤에붙은글</p>'), 300);
               </script></body>"""
        )
        assertNotNull(doc.at("스크립트로만든글"))
        assertNotNull(doc.at("조금뒤에붙은글"))
        // Script source isn't text.
        assertNull(doc.at("insertAdjacentHTML"))
        doc.close()
    }

    @Test
    fun hiddenTextIsNotFound() = runBlocking {
        val doc = open(
            """<head><title>제목은안보임</title><style>.g{display:none}</style></head><body><p>보이는문단</p><p class="g">숨긴문단</p>
               <p style="visibility:hidden">안보이는문단</p><noscript>스크립트없을때</noscript></body>"""
        )
        assertNotNull(doc.at("보이는문단"))
        for (hidden in listOf("제목은안보임", "숨긴문단", "안보이는문단", "스크립트없을때")) assertNull(hidden, doc.at(hidden))
        doc.close()
    }

    @Test
    fun linksWithinThePageLeadThere() = runBlocking {
        val doc = open(
            """<body style="margin:0;font:20px sans-serif"><p><a href="#far">멀리가기</a> <a href="https://example.com/x">웹으로</a>
               <a href="other.html">다른파일</a></p><div style="height:3000px"></div><h2 id="far">여기도착</h2></body>"""
        )
        suspend fun linkOf(word: String): Link? {
            val m = doc.search(word).first()
            val r = m.rects.first()
            return doc.link(m.page, r.centerX(), r.centerY())
        }
        val far = linkOf("멀리가기") as Link.Page
        val target = doc.at("여기도착")!!
        var top = 0f
        for (i in 0 until far.page) top += WebDocument.WIDTH * doc.pageSizes[i].aspect
        val y = top + far.y!! * WebDocument.WIDTH * doc.pageSizes[far.page].aspect
        assertTrue("link to $y, heading at ${target.y}", abs(y - target.y) < 30f)
        assertEquals(Link.Web("https://example.com/x"), linkOf("웹으로"))
        // Other files are not opened.
        assertNull(linkOf("다른파일"))
        doc.close()
    }

    @Test
    fun headingsMakeTheContents() = runBlocking {
        val doc = open("<h1>첫장</h1><p>글</p><h2>첫절</h2><div style='height:2500px'></div><h1>둘째장</h1>")
        val toc = doc.tableOfContents()
        assertEquals(listOf("첫장", "둘째장"), toc.map { it.title })
        assertEquals(listOf("첫절"), toc[0].children.map { it.title })
        assertTrue(toc[1].page >= 2)
        doc.close()
    }

    @Test
    fun textCanBeSelected() = runBlocking {
        val doc = open("""<body style="margin:0;font:24px sans-serif"><p style="margin:0">하나 둘셋 넷</p><p>다음 문단</p></body>""")
        val m = doc.search("둘셋").first()
        val r = m.rects.first()
        assertEquals("둘셋", doc.selectWord(m.page, PointF(r.centerX(), r.centerY()))!!.text)
        val all = doc.selectText(0, PointF(0f, 0f), PointF(1f, 0.2f))!!.text
        assertTrue(all, all.startsWith("하나 둘셋 넷\n다음 문단"))
        // Search runs across words, and ignores case.
        assertEquals(1, doc.search("하나 둘").size)
        doc.close()
    }

    @Test
    fun pagesAreDrawnAsTheBrowserDoes() = runBlocking {
        val doc = open("""<body style="margin:0"><div style="height:200px;background:#ff0000"></div><div style="display:flex"><div style="width:240px;height:100px;background:#0000ff"></div></div></body>""")
        val page = doc.renderPage(0, 480)!!
        assertEquals(Color.RED, page.getPixel(10, 100))
        assertEquals(Color.BLUE, page.getPixel(100, 250))
        assertEquals(Color.WHITE, page.getPixel(400, 250))
        doc.close()
    }

    /** The page's script can reach nothing: no network, no files, no other app's content, and it can't navigate away. */
    @Test
    fun pageReachesNothing() = runBlocking {
        val secret = File(context.filesDir, "secret.txt").apply { writeText("비밀내용") }
        val doc = open(
            """<body><p>시작</p><script>
               const tries = [
                 fetch('https://example.com/'),
                 fetch('file://${secret.absolutePath}'),
                 fetch('content://com.tabpdf.test.pdfs/shared.pdf'),
                 fetch('other.html'),
                 new Promise((ok, no) => { const x = new XMLHttpRequest(); x.open('GET', 'file://${secret.absolutePath}'); x.onload = () => ok(x.responseText); x.onerror = no; x.send(); }),
                 new Promise((ok, no) => { const i = new Image(); i.onload = ok; i.onerror = no; i.src = 'https://example.com/a.png'; }),
               ];
               Promise.allSettled(tries).then(rs => {
                 const leaked = rs.filter(r => r.status === 'fulfilled' && !(r.value && r.value.ok === false && r.value.status >= 400));
                 document.body.insertAdjacentHTML('beforeend', '<p>결과' + (leaked.length ? '새어나감' : '모두막힘') + '</p>');
               });
               </script></body>"""
        )
        assertNotNull(doc.at("결과모두막힘"))
        assertNull(doc.at("비밀내용"))
        doc.close()
        val moving = open("""<body><p>머무는페이지</p><script>location.href = 'https://example.com/';</script></body>""")
        assertNotNull(moving.at("머무는페이지"))
        moving.close()
        assertTrue(secret.delete())
    }

    @Test
    fun darkLookFromThePagesOwnCss() = runBlocking {
        val doc = open(
            """<style>body{background:#ffffff;color:#000} @media (prefers-color-scheme: dark){body{background:#000080}}</style>
               <body style="margin:0"><p>글</p></body>"""
        )
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            assertFalse(doc.hasDarkLook)
        } else {
            assertTrue(doc.hasDarkLook)
            assertEquals(Color.WHITE, doc.renderPage(0, 480)!!.getPixel(240, 500))
            doc.dark = true
            assertEquals(Color.rgb(0, 0, 0x80), doc.renderPage(0, 480)!!.getPixel(240, 500))
        }
        doc.close()
        val plain = open("<p>그냥</p>")
        assertFalse(plain.hasDarkLook)
        plain.close()
    }

    @Test
    fun exportDrawsThePage() = runBlocking {
        val doc = open("<p>내보낼글</p>")
        val pdf = android.graphics.pdf.PdfDocument()
        val page = pdf.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(360, 750, 1).create())
        page.canvas.scale(360f / WebDocument.WIDTH, 360f / WebDocument.WIDTH)
        assertTrue(doc.drawPage(0, page.canvas))
        pdf.finishPage(page)
        pdf.close()
        doc.close()
    }

    /** A page whose script never ends doesn't hold the tab: opening gives up in a while (the app then lays it out itself). */
    @Test
    fun endlessScriptGivesUp() = runBlocking {
        // Open before, its page process shared with the stuck one.
        val before = open("""<body style="background:#008000"><p>먼저연페이지</p></body>""", "before.html")
        val started = android.os.SystemClock.elapsedRealtime()
        val failed = try {
            open("""<body><p>멈춘페이지</p><script>onload = () => setTimeout(() => { for (;;) {} }, 0);</script></body>""", "stuck.html").close()
            false
        } catch (e: java.io.IOException) {
            true
        }
        assertTrue(failed)
        assertTrue(android.os.SystemClock.elapsedRealtime() - started < patience(30_000))
        // The next page still opens, and the one open before is drawn again.
        val doc = open("<p>다음페이지</p>")
        assertNotNull(doc.at("다음페이지"))
        doc.close()
        val page = before.renderPage(0, 480)!!
        assertEquals(android.graphics.Color.rgb(0, 128, 0), page.getPixel(10, 10))
        before.close()
    }

    /** A page that reloads itself stays as it was first shown. */
    @Test
    fun reloadingPageStays() = runBlocking {
        val doc = open("""<head><meta http-equiv="refresh" content="0"></head><body><p>새로고침하는글</p><script>setTimeout(() => location.reload(), 50);</script></body>""")
        assertNotNull(doc.at("새로고침하는글"))
        kotlinx.coroutines.delay(1500)
        assertNotNull(doc.at("새로고침하는글"))
        doc.close()
    }
}
