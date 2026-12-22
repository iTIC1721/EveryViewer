package com.tabpdf.doc

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Cutting laid-out text into pages (기획서 5.7). */
@RunWith(AndroidJUnit4::class)
class FlowTest {
    @Test
    fun pagesEndAtTheLastBreakInReach() {
        val breaks = floatArrayOf(30f, 60f, 90f, 120f, 150f)
        assertArrayEquals(floatArrayOf(0f, 90f, 180f), paginate(180f, breaks, maxPage = 100f), 0f)
    }

    @Test
    fun contentWithoutBreaksIsCutAtTheLimit() {
        assertArrayEquals(floatArrayOf(0f, 100f, 200f, 250f), paginate(250f, FloatArray(0), maxPage = 100f), 0f)
    }

    @Test
    fun aBreakTooEarlyIsUsedOnlyWhenThereIsNothingLater() {
        // 10 would leave a nearly empty page; with nothing between 50 and 100 it is still better than a cut.
        assertArrayEquals(floatArrayOf(0f, 10f, 110f, 150f), paginate(150f, floatArrayOf(10f), maxPage = 100f), 0f)
    }

    @Test
    fun aBreakThatNeedsRoomBelowItIsUsedOnlyWhereThereIsThatRoom() {
        // A row of a table keeps its cells' margin under the last line it leaves on the page.
        val room = { y: Float -> if (y == 90f) 15f else 0f }
        assertArrayEquals(floatArrayOf(0f, 60f, 150f), paginate(150f, floatArrayOf(30f, 60f, 90f, 120f), maxPage = 100f, room = room), 0f)
    }

    @Test
    fun spaceUnderAPagesLastLineMayRunPastItsEnd() {
        // The line ending at 108 has 10 of space under its letters, the one at 214 only 5.
        val room = { y: Float -> if (y == 108f) -10f else -5f }
        val pages = { total: Float -> paginate(total, floatArrayOf(50f, 108f, 160f, 214f), maxPage = 100f, room = room, overhang = 10f) }
        assertArrayEquals(floatArrayOf(0f, 108f, 160f, 240f), pages(240f), 0f)
        // So may the document's end.
        assertArrayEquals(floatArrayOf(0f, 108f, 212f), pages(212f), 0f)
    }

    @Test
    fun aPageEndsWhereTheDocumentWouldRatherNotBeforeALineIsCut() {
        val pages = paginate(250f, floatArrayOf(240f), maxPage = 100f, tight = { floatArrayOf(40f, 80f, 120f, 160f, 200f, 240f) })
        assertArrayEquals(floatArrayOf(0f, 80f, 160f, 250f), pages, 0f)
    }

    @Test
    fun emptyContentIsOnePage() {
        assertEquals(2, paginate(0f, FloatArray(0), maxPage = 100f).size)
    }

    @Test
    fun chunksKeepEveryLineOnce() {
        val text = (1..5000).joinToString("\n") { "line $it with some text" }
        val chunks = TextDocument.chunks(text)
        assertTrue(chunks.size > 1)
        assertEquals(text, chunks.joinToString("\n"))
    }

    @Test
    fun longTextPagesCoverTheWholeFlowWithoutCuttingLines() = runBlocking {
        val doc = TextDocument.layOut((1..2000).joinToString("\n") { "줄 $it: 한글과 English가 섞인 텍스트" }, prose = true)
        assertTrue(doc.pageCount > 10)
        assertTrue(doc.pageSizes.all { it.width == FLOW_WIDTH && it.height <= TextDocument.MAX_PAGE_HEIGHT })
        assertTrue(doc.renderPage(doc.pageCount - 1, 200) != null)
        doc.close()
    }
}
