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

    private val checking = Mutex()

    suspend fun usesOldLayout(context: Context, uri: Uri): Boolean {
        check(context)
        return uri.toString() in prefs(context).getStringSet(OLD, emptySet()).orEmpty()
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
