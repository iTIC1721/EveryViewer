package com.tabpdf.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

@Dao
interface InkDao {
    /** Tabs with any handwriting, text box or bookmark. */
    @Query("SELECT tabId FROM ink_strokes UNION SELECT tabId FROM ink_texts UNION SELECT tabId FROM bookmarks")
    suspend fun markedTabs(): List<String>

    @Query("SELECT * FROM ink_strokes WHERE tabId = :tabId ORDER BY page, seq")
    suspend fun strokesOf(tabId: String): List<InkStrokeEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(strokes: List<InkStrokeEntity>)

    // Room turns each id into a variable of the statement, and SQLite before Android 12 takes at most
    // 999: longer lists are deleted in parts, all or none.
    @Query("DELETE FROM ink_strokes WHERE id IN (:ids)")
    suspend fun deletePart(ids: List<String>)

    @Transaction
    suspend fun delete(ids: List<String>) = ids.chunked(MAX_IDS).forEach { deletePart(it) }

    @Query("DELETE FROM ink_strokes WHERE tabId IN (:tabIds)")
    suspend fun deleteStrokesOfTabs(tabIds: List<String>)

    /** Strokes of tabs that no longer exist (closed while the app died during the undo period). */
    @Query("DELETE FROM ink_strokes WHERE tabId NOT IN (SELECT id FROM tabs)")
    suspend fun deleteOrphanStrokes()

    @Query("SELECT * FROM ink_texts WHERE tabId = :tabId ORDER BY page, seq")
    suspend fun textsOf(tabId: String): List<InkTextEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTexts(texts: List<InkTextEntity>)

    @Query("DELETE FROM ink_texts WHERE id IN (:ids)")
    suspend fun deleteTextsPart(ids: List<String>)

    @Transaction
    suspend fun deleteTexts(ids: List<String>) = ids.chunked(MAX_IDS).forEach { deleteTextsPart(it) }

    @Query("DELETE FROM ink_texts WHERE tabId IN (:tabIds)")
    suspend fun deleteTextsOfTabs(tabIds: List<String>)

    @Query("DELETE FROM ink_texts WHERE tabId NOT IN (SELECT id FROM tabs)")
    suspend fun deleteOrphanTexts()

    @Query("SELECT * FROM bookmarks WHERE tabId = :tabId ORDER BY page")
    suspend fun bookmarksOf(tabId: String): List<BookmarkEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBookmarks(bookmarks: List<BookmarkEntity>)

    @Query("DELETE FROM bookmarks WHERE id IN (:ids)")
    suspend fun deleteBookmarksPart(ids: List<String>)

    @Transaction
    suspend fun deleteBookmarks(ids: List<String>) = ids.chunked(MAX_IDS).forEach { deleteBookmarksPart(it) }

    @Query("DELETE FROM bookmarks WHERE tabId IN (:tabIds)")
    suspend fun deleteBookmarksOfTabs(tabIds: List<String>)

    @Query("DELETE FROM bookmarks WHERE tabId NOT IN (SELECT id FROM tabs)")
    suspend fun deleteOrphanBookmarks()

    @Transaction
    suspend fun deleteTabs(tabIds: List<String>) {
        for (part in tabIds.chunked(MAX_IDS)) {
            deleteStrokesOfTabs(part)
            deleteTextsOfTabs(part)
            deleteBookmarksOfTabs(part)
        }
    }

    /** A tab's pages rearranged: what was on pages taken out goes, the rest is saved on its new page — all or none. */
    @Transaction
    suspend fun rearrange(
        goneStrokes: List<String>, goneTexts: List<String>, goneBookmarks: List<String>,
        strokes: List<InkStrokeEntity>, texts: List<InkTextEntity>, bookmarks: List<BookmarkEntity>,
    ) {
        delete(goneStrokes)
        deleteTexts(goneTexts)
        deleteBookmarks(goneBookmarks)
        insert(strokes)
        insertTexts(texts)
        insertBookmarks(bookmarks)
    }

    @Transaction
    suspend fun deleteOrphans() {
        deleteOrphanStrokes()
        deleteOrphanTexts()
        deleteOrphanBookmarks()
    }

    companion object {
        const val MAX_IDS = 500
    }
}
