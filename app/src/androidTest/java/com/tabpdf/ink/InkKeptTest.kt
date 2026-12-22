package com.tabpdf.ink

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tabpdf.FingerDrawing
import com.tabpdf.MainActivity
import com.tabpdf.TabPdfApp
import com.tabpdf.data.BookmarkEntity
import com.tabpdf.doc.Bundles
import com.tabpdf.doc.FileFormat
import com.tabpdf.doc.html.HtmlLayouts
import com.tabpdf.tabs.OpenedFile
import com.tabpdf.tabs.SessionState
import com.tabpdf.tabs.TabsViewModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Handwriting, text boxes and bookmarks are never lost by something else the user does (기획서 5.8):
 * editing a bundle with a file that can't be opened, choosing a missing file again, going to another
 * tab while typing. Starts from an empty app: tabs, ink, files and settings are wiped.
 */
@RunWith(AndroidJUnit4::class)
class InkKeptTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val app = context.applicationContext as TabPdfApp
    private lateinit var scenario: ActivityScenario<MainActivity>
    private lateinit var vm: TabsViewModel
    private var width = 0
    private var height = 0

    @Before
    fun setUp() {
        runBlocking {
            Thread.sleep(300) // let the previous test's queued writes land first
            app.repository.saveStructure(SessionState.Empty, emptyMap())
            app.inkDao.deleteOrphans()
        }
        context.filesDir.listFiles()?.forEach { it.deleteRecursively() }
        context.getSharedPreferences("settings", 0).edit().clear().commit()
        instrumentation.runOnMainSync {
            app.settings.setFingerDrawing(FingerDrawing.Auto)
            app.settings.setInkTool(InkTool.Pen)
        }
        scenario = ActivityScenario.launch(Intent(context, MainActivity::class.java))
        scenario.onActivity { activity ->
            vm = ViewModelProvider(activity)[TabsViewModel::class.java]
            width = activity.window.decorView.width
            height = activity.window.decorView.height
        }
        waitUntil("the session is loaded") { vm.state.value != null }
    }

    @After
    fun tearDown() = scenario.close()

    private fun <T> onMain(block: () -> T): T {
        var result: T? = null
        instrumentation.runOnMainSync { result = block() }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private fun waitUntil(what: String, condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 10_000
        while (!onMain(condition)) {
            if (SystemClock.uptimeMillis() > end) throw AssertionError("Timed out waiting until $what")
            Thread.sleep(50)
        }
    }

    /** [waitUntil] for what is asked from the test's own thread. */
    private fun poll(what: String, condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 5_000
        while (!condition()) {
            if (SystemClock.uptimeMillis() > end) throw AssertionError("Timed out waiting until $what")
            Thread.sleep(50)
        }
    }

    private fun file(name: String, lines: Int = 400) = File(context.filesDir, name).apply {
        writeText((1..lines).joinToString("\n") { "$name line $it to write on" })
    }

    private fun opened(file: File, format: FileFormat = FileFormat.Text) = OpenedFile(Uri.fromFile(file), file.name, false, format)

    /** Opens [files], as a tab each, in a group of their own if [group]; the first is shown. */
    private fun open(vararg files: File, group: Boolean = false): List<String> {
        val before = onMain { vm.state.value!!.allTabs.map { it.id } }
        onMain { vm.open(files.map { opened(it) }, null, asNewGroup = group) }
        waitUntil("the tabs are there") { vm.state.value!!.allTabs.size == before.size + files.size }
        waitUntil("the first file is open") { vm.pageCount(vm.state.value!!.currentTabId!!) != null }
        settle()
        return onMain { vm.state.value!!.allTabs.map { it.id } - before.toSet() }
    }

    private fun settle() {
        instrumentation.waitForIdleSync()
        Thread.sleep(300)
        instrumentation.waitForIdleSync()
    }

    /** A pen on the screen at ([x0], [y0]), held [holdMs], moved to ([x1], [y1]) (fractions of the window) and lifted. */
    private fun pen(x0: Float, y0: Float, x1: Float = x0, y1: Float = y0, holdMs: Long = 0) {
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, f: Float) {
            val properties = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_STYLUS }
            val coords = MotionEvent.PointerCoords().apply {
                x = (x0 + (x1 - x0) * f) * width
                y = (y0 + (y1 - y0) * f) * height
                pressure = 0.6f
                size = 0.05f
            }
            val event = MotionEvent.obtain(
                down, SystemClock.uptimeMillis(), action, 1, arrayOf(properties), arrayOf(coords),
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_STYLUS or InputDevice.SOURCE_TOUCHSCREEN, 0,
            )
            instrumentation.uiAutomation.injectInputEvent(event, true)
            event.recycle()
        }
        send(MotionEvent.ACTION_DOWN, 0f)
        repeat((holdMs / 50).toInt()) {
            Thread.sleep(50)
            send(MotionEvent.ACTION_MOVE, 0f)
        }
        if (x1 != x0 || y1 != y0) for (i in 1..20) {
            Thread.sleep(12)
            send(MotionEvent.ACTION_MOVE, i / 20f)
        }
        send(MotionEvent.ACTION_UP, 1f)
        settle()
    }

    /** What is saved of tab [id]'s bookmarks, once it is [expected]. */
    private fun assertBookmarksSaved(message: String, expected: List<Int>, id: String) {
        val end = SystemClock.uptimeMillis() + 5_000
        var saved: List<Int>
        do {
            Thread.sleep(100)
            saved = runBlocking { app.inkDao.bookmarksOf(id).map { it.page } }
        } while (saved != expected && SystemClock.uptimeMillis() < end)
        assertEquals(message, expected, saved)
    }

    /** A bundle of [first] and [second] as a tab; returns its id and the first file's page count. */
    private fun openBundle(first: File, second: File): Pair<String, Int> {
        onMain {
            vm.open(listOf(opened(first), opened(second)), null, askToBundle = true)
            vm.resolveOpenChoice(bundle = true)
        }
        waitUntil("the bundle is open") { vm.state.value?.currentTab?.let { vm.pageCount(it.id) } != null }
        val tab = onMain { vm.state.value!!.currentTab!! }
        waitUntil("its files' page counts are noted") { Bundles.read(tab.uri).all { it.pages != null } }
        return tab.id to Bundles.read(tab.uri).first().pages!!
    }

    private fun reopen(tabId: String) {
        // A new revision, as after an edit: the viewer reads the files again.
        onMain {
            vm.startBundleEdit(tabId)
        }
        waitUntil("the editor is open") { vm.bundleEdit.value != null }
        val revision = onMain { vm.state.value!!.tab(tabId)!!.revision }
        onMain {
            vm.renameBundle("renamed " + SystemClock.uptimeMillis())
            vm.finishBundleEdit()
        }
        waitUntil("the bundle is opened anew") { vm.state.value!!.tab(tabId)!!.revision > revision }
        settle()
    }

    @Test
    fun aBundleEditedWithAFileGoneKeepsWhatIsOnTheOthers() {
        val first = file("first.txt")
        val (tabId, firstPages) = openBundle(first, file("second.txt"))
        assertTrue("several pages", firstPages > 2)
        onMain {
            vm.ink.toggleBookmark(tabId, 1, 0.5f)
            vm.ink.toggleBookmark(tabId, firstPages + 1, 0.5f)
        }
        first.delete()
        reopen(tabId)
        assertBookmarksSaved("the missing file keeps its pages", listOf(1, firstPages + 1), tabId)

        // The missing file goes to the end: what is on both files moves with them.
        onMain { vm.startBundleEdit(tabId) }
        waitUntil("the editor is open") { vm.bundleEdit.value != null }
        val secondPages = onMain { Bundles.read(vm.state.value!!.tab(tabId)!!.uri)[1].pages!! }
        onMain {
            val (a, b) = vm.bundleEdit.value!!.items
            vm.moveBundleItem(a.id, b.id)
            vm.finishBundleEdit()
        }
        assertBookmarksSaved("moved with the files", listOf(1, secondPages + 1), tabId)

        // Taken out: only what is on it goes.
        onMain { vm.startBundleEdit(tabId) }
        waitUntil("the editor is open") { vm.bundleEdit.value != null }
        onMain {
            vm.removeBundleItem(vm.bundleEdit.value!!.items[1].id)
            vm.finishBundleEdit()
        }
        assertBookmarksSaved("the other file's stays", listOf(1), tabId)
    }

    /** A bundle saved by an earlier version doesn't know the missing file's pages: nothing past the end is deleted. */
    @Test
    fun aBundleNeverCountedDeletesNothingItCannotPlace() {
        val (tabId, firstPages) = openBundle(file("first.txt"), file("second.txt"))
        val uri = onMain { vm.state.value!!.tab(tabId)!!.uri }
        val total = onMain { vm.pageCount(tabId)!! }
        onMain { vm.ink.toggleBookmark(tabId, total - 1, 0.5f) }
        File(context.filesDir, "first.txt").delete()
        Bundles.write(uri, Bundles.read(uri).map { it.copy(pages = null) })
        reopen(tabId)
        onMain { vm.startBundleEdit(tabId) }
        waitUntil("the editor is open") { vm.bundleEdit.value != null }
        onMain {
            val (a, b) = vm.bundleEdit.value!!.items
            vm.moveBundleItem(a.id, b.id)
            vm.finishBundleEdit()
        }
        settle()
        assertTrue(firstPages > 1)
        assertEquals("still there", 1, runBlocking { app.inkDao.bookmarksOf(tabId) }.size)
    }

    @Test
    fun choosingAFileAnotherTabShowsKeepsTheTabAndItsInk() {
        val shown = file("shown.txt")
        val missing = file("missing.txt")
        val (other, tabId) = open(shown, missing)
        onMain { vm.select(tabId) }
        settle()
        onMain { vm.ink.toggleBookmark(tabId, 2, 0.5f) }
        onMain { vm.replaceFile(tabId, opened(shown)) }
        waitUntil("the tab shows the file") { vm.state.value!!.tab(tabId)?.uri == Uri.fromFile(shown) }
        assertNotNull("the other tab stays", onMain { vm.state.value!!.tab(other) })
        assertBookmarksSaved("the bookmark stays", listOf(2), tabId)
    }

    /** Handwriting mode with [tool], once tab [tabId]'s viewer takes the pen (a busy emulator is late to). */
    private fun write(tabId: String, tool: InkTool) {
        onMain {
            vm.settings.setInkTool(InkTool.Pen)
            vm.setInkMode(true)
        }
        settle()
        poll("the pen draws") {
            pen(0.5f, 0.8f, 0.7f, 0.8f)
            onMain { vm.ink.strokes(tabId).value.isNotEmpty() }
        }
        onMain { while (vm.ink.strokes(tabId).value.isNotEmpty()) vm.undoInk() }
        onMain { vm.settings.setInkTool(tool) }
        settle()
        settle()
    }

    /** The text box being typed into. */
    private fun focused(): android.widget.EditText? {
        var focus: android.view.View? = null
        scenario.onActivity { focus = it.currentFocus }
        return focus as? android.widget.EditText
    }

    @Test
    fun textBeingTypedIsKeptWhenATabOfAnotherGroupIsShown() {
        val (typedIn) = open(file("plain.txt"))
        val (grouped) = open(file("grouped.txt"), group = true)
        for (leave in listOf<() -> Unit>({ vm.select(grouped) }, { vm.close(typedIn) })) {
            onMain { vm.select(typedIn) }
            write(typedIn, InkTool.Text)
            val before = onMain { vm.ink.texts(typedIn).value.size }
            poll("a tap opens a box and it takes the keyboard") {
                if (focused() == null) pen(0.3f, 0.4f + 0.2f * before)
                focused() != null
            }
            instrumentation.sendStringSync("abc")
            poll("it is typed") { focused()?.text?.toString() == "abc" }
            onMain(leave)
            settle()
            assertEquals("what was typed is kept", List(before + 1) { "abc" }, onMain { vm.ink.texts(typedIn).value.map { it.content.text.toString() } })
        }
        onMain { vm.undo() }
        settle()
        assertEquals("and comes back with the closed tab", 2, onMain { vm.ink.texts(typedIn).value.size })
    }

    @Test
    fun aMarkedRangeIsKeptWhenATabOfAnotherGroupIsShown() {
        val (marked) = open(file("plain.txt"))
        val (grouped) = open(file("grouped.txt"), group = true)
        onMain { vm.select(marked) }
        write(marked, InkTool.Highlighter)
        fun count() = onMain { vm.ink.strokes(marked).value.size }
        // Between two lines a hold just draws: a little lower until it lands on one.
        for (step in 0..12) {
            pen(0.08f, 0.45f + step * 0.005f, 0.2f, 0.53f + step * 0.005f, holdMs = 600)
            if (count() == 0) break
            onMain { vm.undoInk() }
            settle()
        }
        assertEquals("the range waits", 0, count())
        onMain { vm.select(grouped) }
        settle()
        assertTrue("one stroke per line: ${count()}", count() >= 2)
    }

    @Test
    fun handwritingNotLoadedYetMovesWithItsPages() = runBlocking {
        val (tabId) = open(file("a.txt"))
        app.inkDao.insertBookmarks(listOf(BookmarkEntity("kept-1", tabId, 3, 0.5f, null, 0L)))
        val store = onMain { InkStore(app, kotlinx.coroutines.MainScope()) }
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { store.movePages(tabId) { it + 4 } }
        assertEquals(listOf(7), onMain { store.bookmarks(tabId).value.map { it.page } })
        assertBookmarksSaved("saved on the new page", listOf(7), tabId)
    }

    @Test
    fun moreThanSQLiteTakesAtOnceIsDeleted() = runBlocking {
        val (tabId) = open(file("a.txt"))
        val ids = (1..2_500).map { "many-$it" }
        app.inkDao.insertBookmarks(ids.mapIndexed { i, id -> BookmarkEntity(id, tabId, i, 0f, null, 0L) })
        app.inkDao.deleteBookmarks(ids.drop(1))
        assertEquals(listOf("many-1"), app.inkDao.bookmarksOf(tabId).map { it.id })
        // The same for strokes and text boxes: no such rows, but the statements must run.
        app.inkDao.delete(ids)
        app.inkDao.deleteTexts(ids)
    }

    @Test
    fun theOldHtmlLayoutFollowsAFileChosenAgain() = runBlocking {
        val key = SystemClock.uptimeMillis()
        val old = Uri.parse("content://test/old-$key.html")
        val new = Uri.parse("content://test/new-$key.html")
        assertEquals(false, HtmlLayouts.usesOldLayout(context, new))
        HtmlLayouts.follow(context, old, new)
        assertEquals("the WebView's stays the WebView's", false, HtmlLayouts.usesOldLayout(context, new))
        val prefs = context.getSharedPreferences("html_layout", 0)
        val before = prefs.getStringSet("old_layout_uris", emptySet()).orEmpty()
        prefs.edit().putStringSet("old_layout_uris", before + old.toString()).commit()
        try {
            HtmlLayouts.follow(context, old, new)
            assertEquals(true, HtmlLayouts.usesOldLayout(context, new))
        } finally {
            prefs.edit().putStringSet("old_layout_uris", before).commit()
        }
        Unit
    }

    /** Writes the database refuses for a moment are tried again; ones it keeps refusing are told. */
    @Test
    fun aRefusedWriteIsTriedAgainThenTold() {
        var tries = 0
        app.enqueueWrite { if (++tries < 3) throw android.database.sqlite.SQLiteFullException() }
        waitUntil("it went through") { tries == 3 }
        assertEquals(false, app.saveFailed.value)
        app.enqueueWrite { throw android.database.sqlite.SQLiteFullException() }
        waitUntil("the user is told") { app.saveFailed.value }
    }
}
