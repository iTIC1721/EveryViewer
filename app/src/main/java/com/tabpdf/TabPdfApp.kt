package com.tabpdf

import android.app.Application
import android.database.SQLException
import com.tabpdf.data.AppDatabase
import com.tabpdf.data.SessionRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

open class TabPdfApp : Application() {
    val database by lazy { AppDatabase.create(this) }
    val repository by lazy { SessionRepository(database.sessionDao()) }
    val inkDao by lazy { database.inkDao() }
    val settings by lazy { AppSettings(this) }

    /** When this process started. Files and grants from before it belong to earlier sessions. */
    val startedAt: Long = System.currentTimeMillis()

    /** Outlives screens, so saves started as the app goes to the background still finish. */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val writes = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    /** Something couldn't be saved, even when tried again: the user is told ([saveFailureShown]). */
    private val _saveFailed = MutableStateFlow(false)
    val saveFailed: StateFlow<Boolean> = _saveFailed.asStateFlow()

    fun saveFailureShown() {
        _saveFailed.value = false
    }

    override fun onCreate() {
        super.onCreate()
        com.tabpdf.pdf.RenderProcess.app = this
        com.tabpdf.ink.InkFonts.init(this)
        appScope.launch {
            for (write in writes) {
                try {
                    runWrite(write)
                } catch (e: Exception) {
                    android.util.Log.e("EveryViewer", "Session write failed: ${e.javaClass.simpleName}")
                    if (e is SQLException) _saveFailed.value = true
                }
            }
        }
    }

    /** Runs [write], again after a moment if the database refuses it (storage full, busy): every write can be repeated. */
    private suspend fun runWrite(write: suspend () -> Unit) {
        for (wait in RETRY_AFTER_MS) {
            try {
                return write()
            } catch (_: SQLException) {
                delay(wait)
            }
        }
        write()
    }

    /**
     * Runs [write] after every previously enqueued write, so a newer reading position can never be
     * overwritten by an older one and a tab's row always exists before it is updated.
     */
    fun enqueueWrite(write: suspend () -> Unit) {
        writes.trySend(write)
    }

    private companion object {
        val RETRY_AFTER_MS = longArrayOf(100, 1_000)
    }
}
