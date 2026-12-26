package com.tabpdf.ink

import androidx.ink.brush.InputToolType
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tabpdf.NeedsInk
import com.tabpdf.TabPdfApp
import com.tabpdf.data.BookmarkEntity
import com.tabpdf.data.InkDao
import com.tabpdf.data.InkStrokeEntity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.Executors

/**
 * What is changed between a tab's handwriting being read and it being shown stays as changed
 * (기획서 5.8). The reads are held, so the order is always the same: something is made and saved,
 * the load reads it, it is changed, the load goes on.
 */
@RunWith(AndroidJUnit4::class)
class InkLoadingTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TabPdfApp

    /** Opened to let the load read. */
    private val mayRead = CompletableDeferred<Unit>()
    /** Everything has been read. */
    private val read = CompletableDeferred<Unit>()
    /** Opened to let the load go on with what it read. */
    private val mayGoOn = CompletableDeferred<Unit>()

    /** The app's, stopping before the first read of a load and after the last. */
    private val heldDao = object : InkDao by app.inkDao {
        override suspend fun strokesOf(tabId: String): List<InkStrokeEntity> {
            mayRead.await()
            return app.inkDao.strokesOf(tabId)
        }

        override suspend fun bookmarksOf(tabId: String): List<BookmarkEntity> {
            val marks = app.inkDao.bookmarksOf(tabId)
            read.complete(Unit)
            mayGoOn.await()
            return marks
        }
    }

    /** The store's thread, in place of the main one: that is the test's own in the JVM tests. */
    private val storeThread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + storeThread)
    private val tabId = "loading-test-" + UUID.randomUUID()
    private val store = InkStore(app, scope) { heldDao }

    @After
    fun tearDown() {
        scope.cancel()
        written()
        runBlocking { app.inkDao.deleteTabs(listOf(tabId)) }
        storeThread.close()
    }

    private fun <T> onStore(block: suspend () -> T): T = runBlocking { withContext(storeThread) { block() } }

    private fun wait(what: suspend () -> Unit) = runBlocking { withTimeout(60_000) { what() } }

    /** Waits until everything written so far is saved. */
    private fun written() {
        val done = CompletableDeferred<Unit>()
        app.enqueueWrite { done.complete(Unit) }
        wait { done.await() }
    }

    /**
     * [make]s something while the tab is loading, and does [change] once the load has read it but
     * not shown it yet. [saved] are the ids saved, [shown] those shown; an older one, [OLD], is saved before
     * and is shown in the end, unless it is [replaced].
     */
    private fun whileLoading(
        saved: suspend () -> List<String>,
        shown: () -> List<String>,
        make: () -> Unit,
        replaced: Boolean = false,
        change: () -> Unit,
    ) {
        onStore { make() } // starts the load too
        val made = onStore { shown() }
        assertEquals("one was made", 1, made.size)
        written()
        assertEquals("both are there to be read", setOf(OLD) + made, runBlocking { saved() }.toSet())
        mayRead.complete(Unit)
        wait { read.await() }
        assertEquals("read, not shown yet", made, onStore { shown() })
        onStore { change() }
        mayGoOn.complete(Unit)
        wait { withContext(storeThread) { store.awaitLoaded(tabId) } }
        assertEquals("what was saved before is shown now", if (replaced) 0 else 1, onStore { shown() }.count { it == OLD })
    }

    /** The older one is on [oldPage], the one put there while loading on page 3. */
    private fun bookmarkWhileLoading(oldPage: Int = 0, replaced: Boolean = false, change: (id: String) -> Unit) {
        runBlocking { app.inkDao.insertBookmarks(listOf(Bookmark(OLD, oldPage, 0f, null, 0L).toEntity(tabId))) }
        whileLoading(
            saved = { app.inkDao.bookmarksOf(tabId).map { it.id } },
            shown = { store.bookmarks(tabId).value.map { it.id } },
            make = { store.toggleBookmark(tabId, 3, 0.5f) },
            replaced = replaced,
            change = { change(store.bookmarks(tabId).value.single().id) },
        )
    }

    private fun strokeWhileLoading(change: (id: String) -> Unit) {
        runBlocking { app.inkDao.insert(listOf(stroke(OLD, 1L).toEntity(tabId))) }
        whileLoading(
            saved = { app.inkDao.strokesOf(tabId).map { it.id } },
            shown = { store.strokes(tabId).value.map { it.id } },
            make = { store.add(tabId, listOf(stroke(NEW, 2L))) },
            change = { change(NEW) },
        )
    }

    private fun textWhileLoading(change: () -> Unit) {
        runBlocking { app.inkDao.insertTexts(listOf(text(OLD, 1L).toEntity(tabId))) }
        whileLoading(
            saved = { app.inkDao.textsOf(tabId).map { it.id } },
            shown = { store.texts(tabId).value.map { it.id } },
            make = { store.changeText(tabId, null, text(NEW, 2L)) },
            change = change,
        )
    }

    private fun stroke(id: String, seq: Long): InkStroke {
        val batch = MutableStrokeInputBatch()
        batch.add(InputToolType.STYLUS, 100f, 100f, 0L)
        batch.add(InputToolType.STYLUS, 200f, 100f, 10L)
        return InkStroke(id, 0, seq, InkTool.Pen, Stroke(Brushes.forTool(InkTool.Pen, ToolStyle(BLACK, 3f)), batch))
    }

    private fun text(id: String, seq: Long) = InkText(id, 0, seq, 100f, 100f, 0f, RichText.empty(CharStyle(DEFAULT_TEXT_SIZE, BLACK)))

    private fun bookmarks() = onStore { store.bookmarks(tabId).value.map { it.id } }

    /** The ids of the bookmarks when the tab is opened again later. */
    private fun bookmarksReopened(): List<String> {
        written()
        val later = InkStore(app, scope)
        wait { withContext(storeThread) { later.awaitLoaded(tabId) } }
        return onStore { later.bookmarks(tabId).value.map { it.id } }
    }

    private fun strokes() = onStore { store.strokes(tabId).value.map { it.id } }
    private fun texts() = onStore { store.texts(tabId).value.map { it.id } }

    @Test
    fun aBookmarkTakenAwayStaysAway() {
        bookmarkWhileLoading { store.toggleBookmark(tabId, 3, 0.5f) }
        assertEquals(listOf(OLD), bookmarks())
    }

    @Test
    fun aBookmarkNamedKeepsItsName() {
        bookmarkWhileLoading { store.renameBookmark(tabId, it, "name") }
        assertEquals(listOf(null, "name"), onStore { store.bookmarks(tabId).value.map { it.name } })
    }

    @Test
    fun aBookmarkPutOnAPageWithOneReplacesIt() {
        var put = ""
        bookmarkWhileLoading(oldPage = 3, replaced = true) { put = it }
        assertEquals(listOf(put), bookmarks())
        assertEquals("opened again", listOf(put), bookmarksReopened())
    }

    @Test
    fun aBookmarkPutOnAPageWithOneAndTakenAwayLeavesIt() {
        bookmarkWhileLoading(oldPage = 3) { store.toggleBookmark(tabId, 3, 0.5f) }
        assertEquals(listOf(OLD), bookmarks())
        assertEquals("opened again", listOf(OLD), bookmarksReopened())
    }

    /** Two on a page, saved by an earlier version: not ours to choose between. */
    @Test
    fun bookmarksSavedOnTheSamePageBeforeAreKept() {
        runBlocking { app.inkDao.insertBookmarks(listOf("a", "b").map { Bookmark("$tabId-$it", 5, 0f, it, 0L).toEntity(tabId) }) }
        assertEquals(setOf("$tabId-a", "$tabId-b"), bookmarksReopened().toSet())
        assertEquals("opened again", setOf("$tabId-a", "$tabId-b"), bookmarksReopened().toSet())
    }

    @Category(NeedsInk::class)
    @Test
    fun aStrokeUndoneStaysAway() {
        strokeWhileLoading { store.undo(tabId) }
        assertEquals(listOf(OLD), strokes())
    }

    @Category(NeedsInk::class)
    @Test
    fun aStrokeErasedStaysAwayUntilUndone() {
        strokeWhileLoading { store.erase(tabId, setOf(it), gesture = 1L) }
        assertEquals(listOf(OLD), strokes())
        onStore { store.undo(tabId) }
        assertEquals(listOf(OLD, NEW), strokes())
    }

    @Category(NeedsInk::class)
    @Test
    fun aStrokeUndoneAndRedoneIsThereOnce() {
        strokeWhileLoading {
            store.undo(tabId)
            store.redo(tabId)
        }
        assertEquals(listOf(OLD, NEW), strokes())
    }

    @Test
    fun aTextBoxUndoneStaysAway() {
        textWhileLoading { store.undo(tabId) }
        assertEquals(listOf(OLD), texts())
    }

    @Test
    fun aTextBoxUndoneAndRedoneIsThereOnce() {
        textWhileLoading {
            store.undo(tabId)
            store.redo(tabId)
        }
        assertEquals(listOf(OLD, NEW), texts())
    }

    private companion object {
        const val OLD = "loading-test-old"
        const val NEW = "loading-test-new"
        const val BLACK = 0xFF000000.toInt()
    }
}
