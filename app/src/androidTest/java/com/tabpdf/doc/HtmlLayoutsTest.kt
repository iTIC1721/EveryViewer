package com.tabpdf.doc

import android.net.Uri
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tabpdf.data.AppDatabase
import com.tabpdf.data.BookmarkEntity
import com.tabpdf.data.SessionRepository
import com.tabpdf.doc.html.HtmlLayouts
import com.tabpdf.tabs.DocTab
import com.tabpdf.tabs.SessionState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * HTML files that had handwriting, text boxes or bookmarks before the WebView keep the app's own
 * layout (기획서 11장 47번), on their own or in a bundle; others go to the WebView.
 */
@RunWith(AndroidJUnit4::class)
class HtmlLayoutsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var db: AppDatabase
    private var bundle: Uri? = null

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    }

    @After
    fun tearDown() {
        db.close()
        bundle?.path?.let { java.io.File(it).delete() }
    }

    private fun tab(id: String, format: FileFormat, uri: Uri = Uri.parse("content://test/$id")) =
        DocTab(id, null, uri, id, isInternalCopy = false, format)

    private fun bookmark(tabId: String) = BookmarkEntity("b-$tabId", tabId, 0, 0f, null, 0L)

    @Test
    fun onlyMarkedHtmlKeepsTheOldLayout() = runBlocking {
        val inBundle = BundleItem("i1", Uri.parse("content://test/in-bundle.html"), "in-bundle", FileFormat.Html, false)
        val pdfInBundle = BundleItem("i2", Uri.parse("content://test/in-bundle.pdf"), "in-bundle", FileFormat.Pdf, false)
        bundle = Bundles.create(context, listOf(inBundle, pdfInBundle))
        val tabs = listOf(
            tab("marked", FileFormat.Html),
            tab("plain", FileFormat.Html),
            tab("pdf", FileFormat.Pdf),
            tab("bundle", FileFormat.Bundle, bundle!!),
        )
        SessionRepository(db.sessionDao()).saveStructure(SessionState(top = tabs, groupTabs = emptyMap(), currentTabId = "plain"), emptyMap())
        db.inkDao().insertBookmarks(listOf(bookmark("marked"), bookmark("pdf"), bookmark("bundle")))
        assertEquals(setOf("content://test/marked", inBundle.uri.toString()), HtmlLayouts.markedFiles(db))
    }

    @Test
    fun nothingMarkedKeepsNothing() = runBlocking {
        SessionRepository(db.sessionDao()).saveStructure(SessionState(top = listOf(tab("plain", FileFormat.Html)), groupTabs = emptyMap(), currentTabId = "plain"), emptyMap())
        assertEquals(emptySet<String>(), HtmlLayouts.markedFiles(db))
    }
}
