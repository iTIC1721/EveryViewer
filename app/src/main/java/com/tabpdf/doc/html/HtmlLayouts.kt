package com.tabpdf.doc.html

import android.content.Context
import android.net.Uri
import com.tabpdf.TabPdfApp
import com.tabpdf.data.AppDatabase
import com.tabpdf.doc.Bundles
import com.tabpdf.doc.FileFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Which way an HTML file is laid out: by the WebView ([WebDocument]) or by this app ([HtmlDocument],
 * the way before). Files whose tabs had handwriting, text boxes or bookmarks before the WebView
 * came in keep the app's own layout, so what was written stays where it was (pages and their
 * contents would move). Kept by file address.
 */
object HtmlLayouts {
    private const val PREFS = "html_layout"
    private const val OLD = "old_layout_uris"
    private const val CHECKED = "checked_tabs"
    private const val FELL_BACK = "fell_back_uris"

    private val checking = Mutex()

    suspend fun usesOldLayout(context: Context, uri: Uri): Boolean {
        check(context)
        val p = prefs(context)
        val key = uri.toString()
        if (key in p.getStringSet(OLD, emptySet()).orEmpty()) return true
        // Opened the app's own way once (the WebView failed): if handwriting, text boxes or bookmarks
        // were added then, the file keeps that layout.
        if (key !in p.getStringSet(FELL_BACK, emptySet()).orEmpty()) return false
        val app = context.applicationContext as TabPdfApp
        if (key !in withContext(Dispatchers.IO) { markedFiles(app.database) }) return false
        checking.withLock { p.edit().putStringSet(OLD, p.getStringSet(OLD, emptySet()).orEmpty() + key).commit() }
        return true
    }

    /** [uri] opened with the WebView (no marks on the app's layout, or it would have kept that): no longer fallen back. */
    suspend fun openedWithWebView(context: Context, uri: Uri) {
        val p = prefs(context)
        val key = uri.toString()
        if (key !in p.getStringSet(FELL_BACK, emptySet()).orEmpty()) return
        checking.withLock { p.edit().putStringSet(FELL_BACK, p.getStringSet(FELL_BACK, emptySet()).orEmpty() - key).commit() }
    }

    /**
     * A tab with handwriting now shows the file at [to] instead of [from] (it went missing and was
     * chosen again): the app's own layout goes with it — unless another tab has handwriting on [to]
     * as the WebView lays it out.
     */
    suspend fun follow(context: Context, from: Uri, to: Uri) {
        if (from == to || !usesOldLayout(context, from) || usesOldLayout(context, to)) return
        val app = context.applicationContext as TabPdfApp
        val key = to.toString()
        if (key in withContext(Dispatchers.IO) { markedFiles(app.database) }) return
        val p = prefs(context)
        checking.withLock { p.edit().putStringSet(OLD, p.getStringSet(OLD, emptySet()).orEmpty() + key).commit() }
    }

    /**
     * [uri] was opened the app's own way because the WebView failed. Not for a file already marked
     * on the WebView's layout (that one stays with the WebView).
     */
    suspend fun fellBack(context: Context, uri: Uri) {
        val p = prefs(context)
        val key = uri.toString()
        if (key in p.getStringSet(FELL_BACK, emptySet()).orEmpty()) return
        val app = context.applicationContext as TabPdfApp
        if (key in withContext(Dispatchers.IO) { markedFiles(app.database) }) return
        checking.withLock { p.edit().putStringSet(FELL_BACK, p.getStringSet(FELL_BACK, emptySet()).orEmpty() + key).commit() }
    }

    /**
     * Once, on the first start with the WebView: the HTML files of tabs with handwriting, text
     * boxes or bookmarks (on their own or in a bundle) keep the app's own layout.
     */
    private suspend fun check(context: Context) {
        if (prefs(context).getBoolean(CHECKED, false)) return
        checking.withLock {
            if (prefs(context).getBoolean(CHECKED, false)) return
            val app = context.applicationContext as TabPdfApp
            val uris = withContext(Dispatchers.IO) { markedFiles(app.database) }
            val p = prefs(context)
            p.edit().putStringSet(OLD, p.getStringSet(OLD, emptySet()).orEmpty() + uris).putBoolean(CHECKED, true).commit()
        }
    }

    /** The HTML files of tabs with handwriting, text boxes or bookmarks, on their own or in a bundle. */
    internal suspend fun markedFiles(database: AppDatabase): Set<String> {
        val marked = database.inkDao().markedTabs().toSet()
        val found = mutableSetOf<String>()
        for (tab in database.sessionDao().tabs()) {
            if (tab.id !in marked) continue
            when (tab.format) {
                FileFormat.Html.key -> found += tab.uri
                FileFormat.Bundle.key -> try {
                    Bundles.read(Uri.parse(tab.uri)).filter { it.format == FileFormat.Html }.forEach { found += it.uri.toString() }
                } catch (_: Exception) {
                    // A bundle whose list is gone has nothing to keep.
                }
            }
        }
        return found
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
