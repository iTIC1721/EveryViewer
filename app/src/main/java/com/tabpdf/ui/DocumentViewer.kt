package com.tabpdf.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PointF
import android.graphics.RectF
import androidx.activity.compose.BackHandler
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import com.tabpdf.doc.TextSelection
import android.widget.Toast
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.tabpdf.doc.Document
import com.tabpdf.doc.Link
import com.tabpdf.doc.isWebLink
import com.tabpdf.doc.LayoutProgress
import com.tabpdf.doc.awaitPages
import com.tabpdf.doc.guarded
import com.tabpdf.doc.MAX_DRAWN_BYTES
import com.tabpdf.doc.SearchMatch
import androidx.compose.ui.graphics.BlendMode
import com.tabpdf.doc.DocumentOpenException
import com.tabpdf.doc.Documents
import com.tabpdf.doc.FileFormat
import com.tabpdf.pdf.PdfDocument
import com.tabpdf.pdf.PdfPasswords
import com.tabpdf.ink.INK_PAGE_WIDTH
import com.tabpdf.ink.InkBinding
import com.tabpdf.ink.InkPainter
import com.tabpdf.ink.InkStroke
import com.tabpdf.ink.InkText
import com.tabpdf.ink.InkTextLayout
import com.tabpdf.ink.CharStyle
import com.tabpdf.ink.RichText
import com.tabpdf.ink.ToolStyle
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.key
import com.tabpdf.ink.InkTool
import com.tabpdf.ink.Bookmark
import com.tabpdf.ink.InkOnDark
import com.tabpdf.ink.TextMark
import com.tabpdf.ink.markStrokes
import com.tabpdf.ink.LocalInkSurface
import com.tabpdf.ink.PageHit
import com.tabpdf.ink.inkInput
import com.tabpdf.ink.PageLayout
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import com.tabpdf.tabs.PageJump
import com.tabpdf.tabs.ViewerState
import com.tabpdf.ui.theme.Motion
import com.tabpdf.ui.theme.Paper
import com.tabpdf.ui.theme.desk
import com.tabpdf.ui.theme.floating
import com.tabpdf.ui.theme.onFloating
import com.tabpdf.ui.theme.tabularNumbers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

private const val MAX_ZOOM = 5f

/** Pages may be shrunk to half the screen width, centred with room on both sides (기획서 5.2). */
private const val MIN_ZOOM = 0.5f
private val OTHER_MATCH = Color(0xFFFFEB3B)
private val CURRENT_MATCH = Color(0xFFFF9632)
private const val DOUBLE_TAP_ZOOM = 2.5f
private val PAGE_GAP = 8.dp

/**
 * Tallest a page may be on screen, in px. Compose can't lay out a child taller than 262 142 px
 * beside one narrower than 8 191 px (its Constraints), and throws while measuring — a crash that
 * would come back on every start, as the zoom is saved. Very tall pages zoom less far instead.
 */
private const val MAX_PAGE_HEIGHT_PX = 200_000f

/** The largest height / width among the first [measured] pages of a document. */
private class TallestPage {
    var aspect = 0f
    var measured = 0
}

/** Largest bitmap we render for one page, to keep memory bounded on big zooms (~32 MB). */
private const val MAX_RENDER_PIXELS = 8_000_000f

/** Shorter documents scroll fine by hand; no fast-scroll handle for them. */
private const val FAST_SCROLL_MIN_PAGES = 8

/** How long after its first page is drawn a file still counts as being opened (OpenGuard). */
private const val DRAWN_SETTLE_MS = 1_000L

/**
 * Vertically scrolling, zoomable view of one file, whatever its format (기획서 5.7).
 *
 * Gesture rule (기획서 5.2): a horizontal drag is left unconsumed — so the enclosing tab pager
 * turns the tab — unless the page is zoomed in *and* can still pan in that direction when the
 * drag starts. A drag that starts panning keeps panning even after it hits the edge; the reader
 * has to lift and swipe again to change tabs, like a photo gallery.
 */
@Composable
fun DocumentViewer(
    uri: Uri,
    name: String,
    format: FileFormat,
    /** Changing this reopens the file even if [uri] is the same (after "파일 다시 선택"). */
    revision: Int,
    initialState: ViewerState,
    onStateChange: (ViewerState) -> Unit,
    onTap: () -> Unit,
    onRelocate: () -> Unit,
    onClose: () -> Unit,
    contentPadding: PaddingValues,
    /** A "go to page" request for this viewer, handled once via [onPageJumpHandled]. */
    pageJump: PageJump?,
    onPageJumpHandled: (PageJump) -> Unit,
    onDocumentOpened: (pageCount: Int) -> Unit,
    /** The document while it is shown, then null once it is let go of. */
    onDocument: (Document?) -> Unit = {},
    /** The tab's handwriting, all pages. */
    strokes: List<InkStroke>,
    /** The tab's text boxes, all pages (기획서 5.8.6). */
    texts: List<InkText> = emptyList(),
    /** Set while handwriting mode is on (기획서 5.8). */
    ink: InkBinding?,
    /** Text to find and mark (기획서 5.5), or null when not searching this tab. */
    searchQuery: String? = null,
    /** Which match to show. */
    searchIndex: Int = 0,
    /** How many matches [searchQuery] has; null while searching. */
    onSearchResults: (Int?) -> Unit = {},
    /** This is the tab being looked at (not a neighbour kept ready for swiping). */
    active: Boolean = true,
    /** The app ended while opening this file last time: it waits for [onReopen] ([com.tabpdf.tabs.OpenGuard]). */
    heldBack: Boolean = false,
    onReopen: () -> Unit = {},
    /** Told before the file is opened, and once its first page is drawn or it failed to open ([com.tabpdf.tabs.OpenGuard]). */
    onOpening: suspend () -> Unit = {},
    onOpened: suspend () -> Unit = {},
    /** Show the document in its dark look, if it has one (기획서 5.10). */
    dark: Boolean = false,
    /** The look button was pressed: show the document [dark] or not. Null: no button. */
    onDarkChange: ((Boolean) -> Unit)? = null,
    /** Told whether the pages are shown dark (the document has a dark look and [dark] is set). */
    onPageLook: (Boolean) -> Unit = {},
    /** The bars are on screen: the look button shows with them. */
    barsVisible: Boolean = true,
    /** The tab's bookmarks (기획서 5.5): their pages get a ribbon. */
    bookmarks: List<Bookmark> = emptyList(),
    /** The bookmark button was pressed, for [page] at [y] down it (the top of the screen). Null: no button. */
    onToggleBookmark: ((page: Int, y: Float) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var document by remember { mutableStateOf<Document?>(null) }
    var error by remember { mutableStateOf<Exception?>(null) }
    val currentOnDocumentOpened by rememberUpdatedState(onDocumentOpened)
    val currentOnDocument by rememberUpdatedState(onDocument)
    val currentOnOpening by rememberUpdatedState(onOpening)
    val currentOnOpened by rememberUpdatedState(onOpened)

    // Raised when a password is typed for a locked PDF: open it again with that.
    var attempt by remember { mutableStateOf(0) }
    // Set when a page of the open document has been drawn.
    val drawn = remember { MutableStateFlow(false) }

    LaunchedEffect(uri, revision, format, attempt, heldBack) {
        error = null
        if (heldBack) {
            error = DocumentOpenException(DocumentOpenException.Reason.Interrupted)
            return@LaunchedEffect
        }
        drawn.value = false
        // Marked until the page read last is drawn: if the app ends before that (a crash in the
        // system's code, nothing here can catch), the next start doesn't open it by itself again.
        currentOnOpening()
        var marked = true
        suspend fun unmark() {
            if (!marked) return
            marked = false
            withContext(NonCancellable) { currentOnOpened() }
        }
        try {
            val doc = try {
                // Not cancellable, so a document opened just as the page leaves is still closed below.
                withContext(NonCancellable) { Documents.open(context, uri, name, format) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e
                return@LaunchedEffect
            }
            try {
                // A document still being laid out is shown once it reaches the page last read.
                doc.awaitPages(initialState.page + 1)
                document = doc
                currentOnDocument(doc)
                currentOnDocumentOpened(doc.pageCount)
                launch {
                    drawn.first { it }
                    // The pages beside it are drawn just after.
                    delay(DRAWN_SETTLE_MS)
                    unmark()
                }
                doc.progress?.collect { currentOnDocumentOpened(it.pages) } ?: awaitCancellation()
            } finally {
                document = null
                currentOnDocument(null)
                doc.close()
            }
        } finally {
            // Opened and drawn, failed without ending the app, or let go of: no longer a risk.
            unmark()
        }
    }

    // Told once per opening, when the tab is the one being looked at.
    var noticeShown by remember(document) { mutableStateOf(false) }
    LaunchedEffect(document, active) {
        val notice = document?.notice ?: return@LaunchedEffect
        if (active && !noticeShown) {
            Toast.makeText(context, notice, Toast.LENGTH_LONG).show()
            noticeShown = true
        }
    }

    BoxWithConstraints(
        modifier
            .fillMaxSize()
            // Zoomed pages are drawn wider than the viewport; keep them off the neighbouring tab.
            .clipToBounds()
            .background(MaterialTheme.colorScheme.desk)
    ) {
        val doc = document
        val failure = error
        when {
            failure != null -> OpenFailure(
                failure, onRelocate, onClose, onReopen,
                pdf = format == FileFormat.Pdf,
                onPassword = if (format == FileFormat.Pdf && PdfDocument.takesPasswords) {
                    { password ->
                        PdfPasswords[uri] = password
                        attempt++
                    }
                } else null,
                Modifier.align(Alignment.Center),
            )
            doc == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            // Composed anew for each document: its remembered state (the pages laid out so far
            // among it) must not carry over to another one opened in its place (a tab made a bundle).
            else -> key(doc) { DocumentPages(
                document = doc,
                viewportWidth = constraints.maxWidth.toFloat(),
                viewportHeight = constraints.maxHeight.toFloat(),
                initialState = initialState,
                onStateChange = onStateChange,
                onTap = onTap,
                contentPadding = contentPadding,
                pageJump = pageJump,
                onPageJumpHandled = onPageJumpHandled,
                strokes = strokes,
                texts = texts,
                active = active,
                ink = ink,
                searchQuery = searchQuery,
                searchIndex = searchIndex,
                onSearchResults = onSearchResults,
                onPageDrawn = { drawn.value = true },
                dark = dark,
                onDarkChange = onDarkChange,
                onPageLook = onPageLook,
                barsVisible = barsVisible,
                bookmarks = bookmarks,
                onToggleBookmark = onToggleBookmark,
            ) }
        }
    }
}

@Composable
private fun DocumentPages(
    document: Document,
    viewportWidth: Float,
    viewportHeight: Float,
    initialState: ViewerState,
    onStateChange: (ViewerState) -> Unit,
    onTap: () -> Unit,
    contentPadding: PaddingValues,
    pageJump: PageJump?,
    onPageJumpHandled: (PageJump) -> Unit,
    strokes: List<InkStroke>,
    texts: List<InkText>,
    active: Boolean,
    ink: InkBinding?,
    searchQuery: String?,
    searchIndex: Int,
    onSearchResults: (Int?) -> Unit,
    onPageDrawn: () -> Unit,
    dark: Boolean,
    onDarkChange: ((Boolean) -> Unit)?,
    onPageLook: (Boolean) -> Unit,
    barsVisible: Boolean,
    bookmarks: List<Bookmark>,
    onToggleBookmark: ((page: Int, y: Float) -> Unit)?,
) {
    val density = LocalDensity.current
    val bookmarkedPages = remember(bookmarks) { bookmarks.associate { it.page to it.y } }
    // Pages laid out so far: a document laid out in the background grows (기획서 5.7).
    val progress by (document.progress ?: remember(document) { MutableStateFlow(LayoutProgress(document.pageCount, complete = true)) })
        .collectAsState()
    val strokesByPage = remember(strokes) { strokes.groupBy { it.page } }
    // The dark look (기획서 5.10): a book's may only show once chapters with one are laid out.
    val canBeDark = remember(document, progress.pages) { document.hasDarkLook }
    val shownDark = dark && canBeDark
    // Set before the pages' renders start (they are launched after this is applied).
    SideEffect { document.dark = shownDark }
    val currentOnPageLook by rememberUpdatedState(onPageLook)
    LaunchedEffect(shownDark) { currentOnPageLook(shownDark) }
    val currentInk by rememberUpdatedState(ink)
    var hover by remember { mutableStateOf<Offset?>(null) }
    // Handwriting has the current gesture: no panning, zooming or tapping for it. Read by the
    // gesture handlers below, so a plain holder rather than state.
    val inkClaimed = remember { booleanArrayOf(false) }
    // The text tool took the current gesture (a tap that makes or opens a box, or a box dragged).
    val textClaimed = remember { booleanArrayOf(false) }
    var editing by remember(document) { mutableStateOf<TextEditing?>(null) }
    // A box being dragged to another place, drawn there until it is let go.
    var movingText by remember(document) { mutableStateOf<InkText?>(null) }
    // The binding last seen, so a box can still be saved after handwriting mode was turned off.
    val lastInk = remember { arrayOfNulls<InkBinding>(1) }
    if (ink != null) lastInk[0] = ink
    // Where the format bar is, so touches on it stay its own.
    val textBar = remember { arrayOfNulls<Rect>(1) }
    // Where the look button is while shown, likewise.
    val lookBounds = remember { arrayOfNulls<Rect>(1) }
    val viewerOrigin = remember { arrayOf(Offset.Zero) }
    // Read by the gesture handlers, which keep the first composition's functions.
    val currentTexts by rememberUpdatedState(texts)
    val scope = rememberCoroutineScope()
    var fastScrolling by remember { mutableStateOf(false) }

    /** Height of page [index] at [zoom], in px — the unit the saved fractional offset is relative to. */
    fun pageHeight(index: Int, zoom: Float) = viewportWidth * zoom * document.pageSizes[index].aspect

    // Very tall pages zoom less far (MAX_PAGE_HEIGHT_PX); Documents.open refuses those that can't even fit at MIN_ZOOM.
    // Pages are measured once each as they are laid out (a large text file grows to many thousands).
    val tallest = remember(document) { TallestPage() }
    val maxZoom = remember(document, progress.pages, viewportWidth) {
        for (i in tallest.measured until progress.pages) tallest.aspect = maxOf(tallest.aspect, document.pageSizes[i].aspect)
        tallest.measured = progress.pages
        if (tallest.aspect <= 0f) MAX_ZOOM else (MAX_PAGE_HEIGHT_PX / (viewportWidth * tallest.aspect)).coerceIn(MIN_ZOOM, MAX_ZOOM)
    }
    // Read by the gesture handlers, which keep the first composition's functions.
    val currentMaxZoom by rememberUpdatedState(maxZoom)

    // The file may have fewer pages than when the position was saved.
    val initialPage = initialState.page.coerceIn(0, document.pageCount - 1)
    val initialZoom = initialState.zoom.coerceIn(MIN_ZOOM, maxZoom)
    val listState = rememberLazyListState(
        initialPage,
        (initialState.pageOffset * pageHeight(initialPage, initialZoom)).roundToInt(),
    )
    var zoom by remember { mutableFloatStateOf(initialZoom) }
    var panX by remember {
        mutableFloatStateOf((initialState.panX * viewportWidth).coerceIn(panRange(viewportWidth, initialZoom)))
    }
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnStateChange by rememberUpdatedState(onStateChange)
    val context = LocalContext.current

    // Text selection (기획서 5.5): two ends, each a point on a page; what lies between, page by page.
    val selectionAnchors = remember(document) { mutableStateOf<SelectionAnchors?>(null) }
    var selection by remember(document) { mutableStateOf<List<Pair<Int, TextSelection>>>(emptyList()) }
    LaunchedEffect(selectionAnchors.value) {
        selection = selectionAnchors.value?.let { selectRange(document, it) }.orEmpty()
    }
    // Marking text with the highlighter (기획서 5.8.7): while set, the selection is the
    // highlighter's, drawn in this colour with no toolbar, until it is marked or dropped.
    var markColor by remember(document) { mutableStateOf<Int?>(null) }
    val markLookup = remember { arrayOfNulls<Job>(1) }
    val markFound = remember { arrayOfNulls<Pair<Int, TextSelection>>(1) }
    // A long press took the current gesture for selecting: no tap or pan for it.
    val selectionClaimed = remember { booleanArrayOf(false) }
    // Where the selection handles and toolbar are, so touches on them are left to them.
    val handleBounds = remember { mutableMapOf<String, Rect>() }
    fun onHandle(position: Offset) = selectionAnchors.value != null && handleBounds.values.any { it.contains(position) }
    val haptics = LocalHapticFeedback.current

    /** The page under [position] (viewer coordinates), if any. */
    fun pageAt(position: Offset): PageHit? {
        val info = listState.layoutInfo
        // Item offsets are measured from the end of the top content padding, where viewportStartOffset is negative.
        val item = info.visibleItemsInfo.firstOrNull {
            val top = it.offset - info.viewportStartOffset
            position.y >= top && position.y < top + it.size
        } ?: return null
        val pageWidth = viewportWidth * zoom
        if (position.x + panX !in 0f..pageWidth) return null
        return PageHit(item.index, left = -panX, top = (item.offset - info.viewportStartOffset).toFloat(), scale = INK_PAGE_WIDTH / pageWidth)
    }

    /** [position] (viewer coordinates) as a selection end: its page and where on it, in fractions. */
    fun selectionEndAt(position: Offset): SelectionEnd? {
        val hit = pageAt(position) ?: return null
        val inPage = hit.toPage(position)
        val aspect = document.pageSizes[hit.index].aspect
        return SelectionEnd(hit.index, Offset((inPage.x / INK_PAGE_WIDTH).coerceIn(0f, 1f), (inPage.y / (INK_PAGE_WIDTH * aspect)).coerceIn(0f, 1f)))
    }

    /** Marks the range the highlighter left waiting (기획서 5.8.7), or with [keep] false drops it. */
    fun endMarking(keep: Boolean): Boolean {
        val color = markColor ?: return false
        val anchors = selectionAnchors.value
        markColor = null
        selectionAnchors.value = null
        val binding = lastInk[0]
        if (!keep || anchors == null || binding == null) return true
        scope.launch {
            val lines = selectRange(document, anchors).map { (page, part) -> page to part.rects }
            val strokes = markStrokes(lines, { document.pageSizes[it].aspect }, color)
            if (strokes.isNotEmpty()) binding.onStroke(strokes, InkTool.Highlighter)
        }
        return true
    }

    /** [endMarking] as the viewer goes away: at once, from the range as it is shown (nothing runs in [scope] any more). */
    fun markOnLeaving() {
        val color = markColor ?: return
        val strokes = markStrokes(selection.map { (page, part) -> page to part.rects }, { document.pageSizes[it].aspect }, color)
        markColor = null
        selectionAnchors.value = null
        if (strokes.isNotEmpty()) lastInk[0]?.onStroke?.invoke(strokes, InkTool.Highlighter)
    }
    val textMark = remember(document) {
        object : TextMark {
            override fun down(position: Offset, highlighter: Boolean): Boolean {
                val marked = endMarking(keep = true)
                markLookup[0]?.cancel()
                markFound[0] = null
                if (!highlighter) return marked
                val start = selectionEndAt(position) ?: return marked
                markLookup[0] = scope.launch {
                    val word = guarded(null) { document.selectWord(start.page, PointF(start.point.x, start.point.y)) }
                    markFound[0] = word?.let { start.page to it }
                }
                return marked
            }

            override fun held(): Boolean {
                val (page, word) = markFound[0] ?: return false
                val binding = currentInk ?: return false
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                markColor = binding.style.color
                selectionAnchors.value = SelectionAnchors.around(page, word)
                return true
            }

            override fun moved(position: Offset) {
                val end = selectionEndAt(position) ?: return
                selectionAnchors.value?.let { selectionAnchors.value = it.copy(end = end) }
            }
        }
    }
    // Turning handwriting on drops a selection; doing anything else than highlighting marks the waiting range.
    LaunchedEffect(ink != null) { if (ink != null && markColor == null) selectionAnchors.value = null }
    LaunchedEffect(ink?.tool, active) { if (ink?.tool != InkTool.Highlighter || !active) endMarking(keep = true) }
    BackHandler(enabled = selectionAnchors.value != null) {
        if (markColor != null) endMarking(keep = false) else selectionAnchors.value = null
    }

    /** A point on page [page] (fractions) in viewer coordinates, if that page is on screen. */
    fun viewerPoint(page: Int, x: Float, y: Float): Offset? {
        val info = listState.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.index == page } ?: return null
        val top = (item.offset - info.viewportStartOffset).toFloat()
        return Offset(x * viewportWidth * zoom - panX, top + y * pageHeight(page, zoom))
    }

    /** The link under [position] (viewer coordinates), if the document has one there. */
    suspend fun linkAt(position: Offset): Link? {
        val hit = pageAt(position) ?: return null
        val inPage = hit.toPage(position)
        return guarded(null) { document.link(hit.index, inPage.x / INK_PAGE_WIDTH, inPage.y / (INK_PAGE_WIDTH * document.pageSizes[hit.index].aspect)) }
    }

    /**
     * A tap on a link opens it in the browser (기획서 5.7), or goes to the place in the document it
     * points to; any other tap shows or hides the bars.
     */
    suspend fun tap(position: Offset) {
        if (selectionAnchors.value != null) {
            if (markColor != null) endMarking(keep = true) else selectionAnchors.value = null
            return
        }
        when (val link = linkAt(position)) {
            is Link.Page -> {
                // The place just below the top bar, as a reader would scroll to it.
                val offset = ((link.y ?: 0f) * pageHeight(link.page, zoom) - with(density) { 16.dp.toPx() }).roundToInt()
                listState.scrollToItem(link.page, offset.coerceAtLeast(0))
            }
            // Checked again here: whatever a document's reader let through, only web and mail links open.
            is Link.Web -> if (isWebLink(link.url)) {
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(context, "링크를 열 앱이 없습니다", Toast.LENGTH_SHORT).show()
                } catch (_: RuntimeException) {
                    Toast.makeText(context, "링크를 열 수 없습니다", Toast.LENGTH_SHORT).show()
                }
            } else currentOnTap()
            null -> currentOnTap()
        }
    }

    fun currentState(): ViewerState {
        val page = listState.firstVisibleItemIndex
        return ViewerState(
            page = page,
            pageOffset = listState.firstVisibleItemScrollOffset / pageHeight(page, zoom),
            zoom = zoom,
            panX = panX / viewportWidth,
        )
    }

    LaunchedEffect(Unit) {
        snapshotFlow { currentState() }.distinctUntilChanged().collect { currentOnStateChange(it) }
    }

    LaunchedEffect(pageJump) {
        val jump = pageJump ?: return@LaunchedEffect
        val page = jump.page.coerceIn(0, document.pageCount - 1)
        // Like a link: the place just below the top bar.
        val offset = jump.y?.let { (it * pageHeight(page, zoom) - with(density) { 16.dp.toPx() }).roundToInt() } ?: 0
        listState.scrollToItem(page, offset.coerceAtLeast(0))
        onPageJumpHandled(jump)
    }

    fun maxPan() = panRange(viewportWidth, zoom).endInclusive

    fun panBy(dx: Float) {
        panX = (panX + dx).coerceIn(panRange(viewportWidth, zoom))
    }

    /**
     * Zooms by [factor] keeping the content under [focus] (viewport coordinates) in place.
     * Pages and the gaps between them all scale together, so the content offset from the first
     * visible item's top scales exactly by the zoom ratio.
     */
    fun zoomBy(factor: Float, focus: Offset) {
        val newZoom = (zoom * factor).coerceIn(MIN_ZOOM, currentMaxZoom)
        val ratio = newZoom / zoom
        if (ratio == 1f) return
        val index = listState.firstVisibleItemIndex
        val offset = listState.firstVisibleItemScrollOffset
        zoom = newZoom
        panX = ((panX + focus.x) * ratio - focus.x).coerceIn(panRange(viewportWidth, newZoom))
        val newOffset = ((offset + focus.y) * ratio - focus.y).roundToInt().coerceAtLeast(0)
        // Undispatched so the scroll position updates before the next pointer event reads it.
        scope.launch(start = CoroutineStart.UNDISPATCHED) { listState.scrollToItem(index, newOffset) }
    }

    fun animateZoomTo(target: Float, focus: Offset) {
        scope.launch {
            animate(zoom, target, animationSpec = tween(200)) { value, _ -> zoomBy(value / zoom, focus) }
        }
    }

    // Pages laid out later may be taller than the first ones: zoom out to what they allow.
    LaunchedEffect(maxZoom) { if (zoom > maxZoom) zoomBy(maxZoom / zoom, Offset.Zero) }

    val gapPx = if (document.pageGaps) with(density) { PAGE_GAP.toPx() } else 0f
    // Where each page starts down the list (the last entry: where the last one ends), for the fast scroller.
    val pageTops = remember(document, progress.pages, zoom, viewportWidth, gapPx) {
        val tops = FloatArray(progress.pages + 1)
        for (i in 0 until progress.pages) tops[i + 1] = tops[i] + pageHeight(i, zoom) + if (i < progress.pages - 1) gapPx * zoom else 0f
        tops
    }
    // How the pages stack in page units, for a line or the eraser going on from one page to the
    // next; made again as pages are laid out.
    val inkPagesCache = remember(document, gapPx, viewportWidth) { arrayOfNulls<PageLayout>(1) }
    val inkPages by rememberUpdatedState {
        inkPagesCache[0]?.takeIf { it.heights.size == document.pageCount }
            ?: PageLayout(
                FloatArray(document.pageCount) { INK_PAGE_WIDTH * document.pageSizes[it].aspect },
                gapPx * INK_PAGE_WIDTH / viewportWidth,
            ).also { inkPagesCache[0] = it }
    }

    // ---- Text boxes (기획서 5.8.6) ----

    val currentPageTops by rememberUpdatedState(pageTops)

    /** Page units to px at the current zoom. */
    fun textScale() = viewportWidth * zoom / INK_PAGE_WIDTH

    /** Where page [page]'s top is in viewer px, whether or not it is on screen. */
    fun pageTopPx(page: Int): Float {
        val info = listState.layoutInfo
        val first = info.visibleItemsInfo.firstOrNull() ?: return 0f
        val top = (first.offset - info.viewportStartOffset).toFloat()
        val tops = currentPageTops
        if (page >= tops.size - 1 || first.index >= tops.size - 1) return top
        return top + tops[page] - tops[first.index]
    }

    fun boxOrigin(box: InkText) = Offset(box.x * textScale() - panX, pageTopPx(box.page) + box.y * textScale())

    fun pageHeightUnits(page: Int) = INK_PAGE_WIDTH * document.pageSizes[page].aspect

    /** The box under [position] (viewer px) on [hit]'s page, other than the open one. */
    fun textBoxAt(hit: PageHit, position: Offset): InkText? {
        val p = hit.toPage(position)
        val reach = 8f // page units around a box that still count as on it
        return currentTexts.lastOrNull { box ->
            if (box.page != hit.index || box.id == editing?.box?.id) return@lastOrNull false
            val l = InkTextLayout.layOut(box)
            p.x >= box.x - reach && p.x <= box.x + maxOf(l.width, box.content.base.size) + reach &&
                p.y >= box.y - reach && p.y <= box.y + l.height + reach
        }
    }

    /** On the look button: its touches are its own. */
    fun onLookButton(position: Offset) = lookBounds[0]?.contains(position) == true

    fun onEditorChrome(position: Offset): Boolean {
        val e = editing ?: return false
        return e.chrome(boxOrigin(e.box), density.density).any { it.contains(position) } || textBar[0]?.contains(position) == true
    }

    fun finishTyping() {
        val e = editing ?: return
        editing = null
        e.field?.let { f ->
            f.clearFocus()
            (context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                .hideSoftInputFromWindow(f.windowToken, 0)
        }
        val binding = lastInk[0] ?: return
        binding.onTyping(null)
        val after = e.current()
        when {
            after.content.text.isBlank() -> e.original?.let { binding.onTextChange(it, null) }
            after != e.original -> binding.onTextChange(e.original, after)
        }
    }

    fun open(e: TextEditing) {
        finishTyping()
        editing = e
        lastInk[0]?.onTyping(::finishTyping)
    }

    /** A new box where [position] is on [hit]'s page: the first line starts there. */
    fun newTextBox(hit: PageHit, position: Offset) {
        val binding = currentInk ?: return
        val style = CharStyle(binding.style.size, binding.style.color)
        val p = hit.toPage(position)
        val line = InkTextLayout.paint(style, 1f).fontMetrics.let { it.descent - it.ascent }
        val at = clampBox(p.x, p.y - line / 2, InkTextLayout.MIN_WIDTH, line, pageHeightUnits(hit.index))
        val box = InkText(java.util.UUID.randomUUID().toString(), hit.index, binding.nextSeq(), at.x, at.y, 0f, RichText.empty(style))
        open(TextEditing(null, box, 0))
    }

    /** Opens [box] with the cursor where [position] is in its text. */
    fun editTextBox(box: InkText, hit: PageHit, position: Offset) {
        val p = hit.toPage(position)
        val layout = InkTextLayout.layOut(box).layout
        val line = layout.getLineForVertical((p.y - box.y).roundToInt().coerceAtLeast(0))
        open(TextEditing(box, box, layout.getOffsetForHorizontal(line, p.x - box.x)))
    }

    // The tool changed, handwriting mode ended or another tab is shown: the box is done.
    LaunchedEffect(ink?.tool, active) { if (ink?.tool != InkTool.Text || !active) finishTyping() }
    BackHandler(enabled = editing != null) { finishTyping() }
    // The viewer goes away at once when a tab outside its swipe context is chosen: what was being
    // typed or marked is kept all the same.
    DisposableEffect(document) {
        onDispose {
            finishTyping()
            markOnLeaving()
        }
    }

    // Text search (기획서 5.5): find as the query changes, mark every match, bring the current one into view.
    var matches by remember(document) { mutableStateOf<List<SearchMatch>>(emptyList()) }
    val currentOnSearchResults by rememberUpdatedState(onSearchResults)
    LaunchedEffect(document, searchQuery) {
        if (searchQuery.isNullOrEmpty()) {
            matches = emptyList()
            if (searchQuery != null) currentOnSearchResults(0)
            return@LaunchedEffect
        }
        currentOnSearchResults(null)
        delay(250) // typing
        val found = guarded(emptyList()) { document.search(searchQuery) }
        matches = found
        currentOnSearchResults(found.size)
    }
    val matchesByPage = remember(matches) { matches.withIndex().groupBy { it.value.page } }
    val topPaddingPx = with(density) { contentPadding.calculateTopPadding().toPx() }
    val bottomPaddingPx = with(density) { contentPadding.calculateBottomPadding().toPx() }
    LaunchedEffect(matches, searchIndex) {
        val match = matches.getOrNull(searchIndex) ?: return@LaunchedEffect
        val rect = match.rects.first()
        val height = pageHeight(match.page, zoom)
        val info = listState.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.index == match.page }
        val shown = item != null && (item.offset - info.viewportStartOffset).let { top ->
            top + rect.top * height >= topPaddingPx && top + rect.bottom * height <= viewportHeight - bottomPaddingPx
        }
        if (!shown) {
            // A third of the way down the screen, as browsers put a found word.
            val target = (rect.top * height - (viewportHeight - topPaddingPx) / 3).roundToInt()
            listState.scrollToItem(match.page, target.coerceAtLeast(0))
            if (target < 0) listState.scrollBy(target.toFloat())
        }
        if (zoom > 1.01f) {
            val pageWidth = viewportWidth * zoom
            val left = rect.left * pageWidth
            val right = rect.right * pageWidth
            if (left < panX || right > panX + viewportWidth) panX = ((left + right - viewportWidth) / 2).coerceIn(0f, maxPan())
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { viewerOrigin[0] = it.positionInRoot() }
            // Handwriting first: a pointer that draws is consumed before anything below sees it.
            .inkInput(LocalInkSurface.current, { currentInk }, { p -> if (onLookButton(p) || onHandle(p)) null else pageAt(p) }, { inkPages() }, onClaim = { inkClaimed[0] = it }, onHover = { hover = it }, textMark = textMark)
            // Text tool (기획서 5.8.6): a tap makes or opens a box, dragging a box moves it; other
            // drags scroll as ever. The open box and its handles take their own touches.
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    textClaimed[0] = false
                    val binding = currentInk
                    if (binding == null || binding.tool != InkTool.Text || inkClaimed[0] || onEditorChrome(down.position) || onLookButton(down.position)) return@awaitEachGesture
                    val hit = pageAt(down.position)
                    val box = hit?.let { textBoxAt(it, down.position) }
                    val slop = viewConfiguration.touchSlop
                    var dragged = false
                    var released = false
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.count { it.pressed } > 1) {
                            movingText = null
                            return@awaitEachGesture
                        }
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        val moved = change.position - down.position
                        if (box != null && (dragged || moved.getDistance() > slop)) {
                            dragged = true
                            textClaimed[0] = true
                            val l = InkTextLayout.layOut(box)
                            val at = clampBox(box.x + moved.x / textScale(), box.y + moved.y / textScale(), l.width, l.height, pageHeightUnits(box.page))
                            movingText = box.copy(x = at.x, y = at.y)
                            change.consume()
                        } else if (moved.getDistance() > slop) {
                            break // a scroll
                        }
                        if (!change.pressed) {
                            released = true
                            break
                        }
                    }
                    val moved = movingText
                    if (dragged && moved != null && box != null) {
                        movingText = null
                        if (moved.x != box.x || moved.y != box.y) currentInk?.onTextChange(box, moved)
                    } else if (released && !dragged && hit != null) {
                        textClaimed[0] = true
                        when {
                            box != null -> editTextBox(box, hit, down.position)
                            // A tap beside the open box only closes it.
                            editing != null -> finishTyping()
                            else -> newTextBox(hit, down.position)
                        }
                    } else if (released && editing != null) {
                        textClaimed[0] = true
                        finishTyping()
                    }
                }
            }
            // Pinch: watched on the Initial pass so two-finger moves never reach the list or pager.
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.count { it.pressed } >= 2 && !inkClaimed[0]) {
                            val pan = event.calculatePan()
                            zoomBy(event.calculateZoom(), event.calculateCentroid(useCurrent = true))
                            panBy(-pan.x)
                            listState.dispatchRawDelta(-pan.y)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            // Long press: select the word there; dragging on extends the selection. On the Initial
            // pass, so once selecting, moves never reach the list or the pager. Not while drawing.
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    selectionClaimed[0] = false
                    if (currentInk != null || onHandle(down.position) || onLookButton(down.position)) return@awaitEachGesture
                    val slop = viewConfiguration.touchSlop
                    val letGo = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (change == null || !change.pressed || event.changes.count { it.pressed } > 1 ||
                                (change.position - down.position).getDistance() > slop
                            ) break
                        }
                        true
                    }
                    if (letGo != null || inkClaimed[0]) return@awaitEachGesture
                    val start = selectionEndAt(down.position) ?: return@awaitEachGesture
                    selectionClaimed[0] = true
                    scope.launch {
                        val word = guarded(null) { document.selectWord(start.page, PointF(start.point.x, start.point.y)) } ?: return@launch
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        selectionAnchors.value = SelectionAnchors.around(start.page, word)
                    }
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        change.consume()
                        if (!change.pressed) break
                        val end = selectionEndAt(change.position) ?: continue
                        selectionAnchors.value?.let { selectionAnchors.value = it.copy(end = end) }
                    }
                }
            }
            // One finger: horizontal pan while zoomed, taps. Main pass, after the list has seen
            // the event (so vertical scrolling and fling stay the list's) and before the pager.
            .pointerInput(Unit) {
                coroutineScope {
                    var lastTapTime = 0L
                    var lastTapPosition = Offset.Zero
                    var pendingTap: Job? = null
                    val doubleTapTimeout = viewConfiguration.doubleTapTimeoutMillis
                    val slop = viewConfiguration.touchSlop

                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        // The selection handles and the open text box move themselves.
                        if (onHandle(down.position) || onEditorChrome(down.position) || onLookButton(down.position)) return@awaitEachGesture
                        var total = Offset.Zero
                        var decided = false
                        var panning = false
                        var multiTouch = false
                        var released = false
                        // Drawn on: neither a pan nor a tap.
                        var inked = inkClaimed[0]
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.changes.count { it.pressed } > 1) multiTouch = true
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (inkClaimed[0]) inked = true
                            if (!change.pressed) {
                                released = true
                                break
                            }
                            // Raw movement: the list may already have consumed the vertical part.
                            val delta = change.position - change.previousPosition
                            total += delta
                            if (!decided && !multiTouch && total.getDistance() > slop) {
                                decided = true
                                val dir = -total.x // content moves opposite to the finger
                                panning = zoom > 1.01f && when {
                                    abs(total.x) < slop / 2 -> true // mostly vertical: keep 2D panning
                                    dir > 0 -> panX < maxPan() - 0.5f
                                    else -> panX > 0.5f
                                }
                            }
                            if (panning && !multiTouch && !inked) {
                                panBy(-delta.x)
                                change.consume()
                            }
                        }
                        if (released && !decided && !multiTouch && !inked && !selectionClaimed[0] && !textClaimed[0]) {
                            val now = down.uptimeMillis
                            val position = down.position
                            if (now - lastTapTime < doubleTapTimeout &&
                                (position - lastTapPosition).getDistance() < slop * 4
                            ) {
                                pendingTap?.cancel()
                                lastTapTime = 0L
                                // Back to the screen's width from any zoom, in or out; from there, in.
                                animateZoomTo(if (abs(zoom - 1f) > 0.01f) 1f else DOUBLE_TAP_ZOOM, position)
                            } else {
                                lastTapTime = now
                                lastTapPosition = position
                                pendingTap = launch {
                                    delay(doubleTapTimeout)
                                    tap(position)
                                }
                            }
                        }
                    }
                }
            }
    ) {
        val pageWidth = viewportWidth * zoom
        val textsByPage = remember(texts, movingText) {
            val moving = movingText
            (if (moving == null) texts else texts.map { if (it.id == moving.id) moving else it }).groupBy { it.page }
        }
        // On the light desk a page needs an edge; on the dark one a white page already stands out,
        // a dark one (기획서 5.10) gets a faint light edge.
        val pageEdge = MaterialTheme.colorScheme.let { if (it.desk.luminance() > 0.5f) it.onSurface else if (shownDark) Color.White else null }
        // While a text box is open, room below the last page to bring it above the keyboard.
        val typingRoom = if (editing != null) with(density) { (WindowInsets.ime.getBottom(this) + (textBar[0]?.height ?: 0f)).toDp() } else 0.dp
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = contentPadding.calculateTopPadding(),
                bottom = contentPadding.calculateBottomPadding() + typingRoom,
            ),
            verticalArrangement = Arrangement.spacedBy(with(density) { (gapPx * zoom).toDp() }),
        ) {
            items(progress.pages) { index ->
                val aspect = document.pageSizes[index].aspect
                PageImage(
                    document = document,
                    index = index,
                    pageWidth = pageWidth,
                    height = with(density) { (pageWidth * aspect).toDp() },
                    renderWidth = renderWidthFor(viewportWidth, zoom, aspect),
                    panX = { panX },
                    strokes = strokesByPage[index].orEmpty(),
                    texts = textsByPage[index].orEmpty(),
                    skipText = editing?.box?.id,
                    found = matchesByPage[index].orEmpty(),
                    selected = selection.firstOrNull { it.first == index }?.second?.rects.orEmpty(),
                    selectionColor = markColor?.let { Color(InkOnDark.color(it, shownDark)) } ?: MaterialTheme.colorScheme.primary.copy(alpha = 0.3f),
                    currentMatch = searchIndex,
                    edge = pageEdge,
                    onDrawn = onPageDrawn,
                    dark = shownDark,
                    settled = !document.provisional || progress.complete,
                    // Pages apart hang it from the top edge; text running on marks the place itself.
                    bookmarkAt = bookmarkedPages[index]?.let { if (document.pageGaps) 0f else it },
                )
            }
        }
        FastScroller(
            listState = listState,
            pageCount = progress.pages,
            pageTops = pageTops,
            contentPadding = contentPadding,
            onDraggingChange = { fastScrolling = it },
            modifier = Modifier.align(Alignment.TopEnd),
        )
        PageIndicator(listState, progress.pages, progress.complete, active = fastScrolling, Modifier.align(Alignment.BottomEnd))
        val lookButton = onDarkChange != null && canBeDark
        if ((onToggleBookmark != null || lookButton) && editing == null) PageButtons(
            listState = listState,
            barsVisible = barsVisible,
            onBounds = { lookBounds[0] = it?.translate(-viewerOrigin[0]) },
            // Below the bars: the handwriting tools sit under the top bar while drawing.
            modifier = Modifier.padding(start = 8.dp, top = contentPadding.calculateTopPadding() + if (ink != null) INK_TOOLBAR_HEIGHT else 0.dp),
        ) {
            if (onToggleBookmark != null) {
                // The page being read, as the page number shows it. Kept at the top of the screen
                // where that is in the page (a long page read on down), else at the page's top.
                val topPx = with(density) { contentPadding.calculateTopPadding().toPx() }
                val spot by remember(listState, topPx) {
                    derivedStateOf {
                        val info = listState.layoutInfo
                        listState.centerPage()?.let { item ->
                            item.index to ((topPx - (item.offset - info.viewportStartOffset)) / item.size).coerceIn(0f, 1f)
                        }
                    }
                }
                val marked = spot?.first in bookmarkedPages.keys
                PageButton(if (marked) BookmarkedIcon else BookmarkIcon, if (marked) "북마크 삭제" else "북마크 추가") {
                    spot?.let { (page, y) -> onToggleBookmark(page, y) }
                }
            }
            if (lookButton) PageButton(if (shownDark) SunIcon else MoonIcon, if (shownDark) "밝게 보기" else "어둡게 보기") {
                onDarkChange?.invoke(!shownDark)
            }
        } else lookBounds[0] = null
        if (selection.isNotEmpty()) {
            val first = selection.first()
            val last = selection.last()
            val startRect = first.second.rects.first()
            val endRect = last.second.rects.last()
            // Derived, as the list lays out anew each time this is composed: reading its layout here
            // directly would compose this again after every layout, without end.
            val startTip by remember(document, selection, viewportWidth) {
                derivedStateOf { viewerPoint(first.first, startRect.left, startRect.bottom) }
            }
            val startTop by remember(document, selection, viewportWidth) {
                derivedStateOf { viewerPoint(first.first, startRect.left, startRect.top) }
            }
            val endTip by remember(document, selection, viewportWidth) {
                derivedStateOf { viewerPoint(last.first, endRect.right, endRect.bottom) }
            }
            /** Moves one end of the selection to the text under [tip] (a handle's point, under the line). */
            fun moveEnd(isStart: Boolean, tip: Offset, lift: Float) {
                val end = selectionEndAt(tip - Offset(0f, lift)) ?: return
                val (s, e) = selectionAnchors.value?.ordered() ?: return
                selectionAnchors.value = if (isStart) SelectionAnchors(end, e) else SelectionAnchors(s, end)
            }
            val lineHeight = { r: RectF, page: Int -> r.height() * pageHeight(page, zoom) / 2 }
            startTip?.let { tip ->
                SelectionHandle(tip, isStart = true, onBounds = { handleBounds["start"] = it }) { at -> moveEnd(true, at, lineHeight(startRect, first.first)) }
            } ?: handleBounds.remove("start")
            endTip?.let { tip ->
                SelectionHandle(tip, isStart = false, onBounds = { handleBounds["end"] = it }) { at -> moveEnd(false, at, lineHeight(endRect, last.first)) }
            } ?: handleBounds.remove("end")
            val topPx = with(density) { contentPadding.calculateTopPadding().toPx() }
            val above = startTop?.y?.minus(with(density) { 64.dp.toPx() })
            val below = endTip?.y?.plus(with(density) { 36.dp.toPx() })
            val toolbarY = when {
                above != null && above >= topPx -> above
                below != null && below < viewportHeight - with(density) { 120.dp.toPx() } -> below
                else -> topPx + with(density) { 8.dp.toPx() }
            }
            if (markColor == null) SelectionToolbar(
                text = { joinSelection(selection) },
                onDone = { selectionAnchors.value = null },
                sensitive = document.locked,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset { IntOffset(0, toolbarY.roundToInt()) }
                    .onGloballyPositioned { handleBounds["toolbar"] = it.boundsInParent() },
            )
        } else {
            handleBounds.clear()
        }
        editing?.let { e ->
            key(e) {
                TextBoxEditor(
                    editing = e,
                    origin = { boxOrigin(e.box) },
                    scale = textScale(),
                    onMoveBy = { drag ->
                        val l = e.size
                        val k = textScale()
                        val at = clampBox(e.box.x + drag.x / k, e.box.y + drag.y / k, l.width / k, l.height / k, pageHeightUnits(e.box.page))
                        e.box = e.box.copy(x = at.x, y = at.y)
                    },
                    onWidthBy = { dx ->
                        val k = textScale()
                        val now = if (e.box.width > 0f) e.box.width else e.size.width / k
                        e.box = e.box.copy(width = (now + dx / k).coerceIn(InkTextLayout.MIN_WIDTH, INK_PAGE_WIDTH - e.box.x))
                    },
                    darkPage = shownDark,
                )
                val binding = ink
                if (binding != null) TextFormatBar(
                    editing = e,
                    recentColors = binding.recentTextColors,
                    onCustomColor = binding.onCustomTextColor,
                    onDefault = { binding.onTextStyle(ToolStyle(it.color, it.size)) },
                    onDelete = {
                        e.field?.setText("")
                        finishTyping()
                    },
                    onDone = ::finishTyping,
                    onShown = { if (!it) textBar[0] = null },
                    darkPage = shownDark,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
                        .onGloballyPositioned { textBar[0] = it.boundsInParent() },
                )
            }
            // Keep the line being typed on above the keyboard and the bar.
            val imeBottom = WindowInsets.ime.getBottom(density)
            LaunchedEffect(e, e.version, e.size, imeBottom) {
                val f = e.field ?: return@LaunchedEffect
                val layout = f.layout ?: return@LaunchedEffect
                val line = layout.getLineForOffset(f.selectionEnd.coerceAtLeast(0))
                val origin = boxOrigin(e.box)
                val barTop = textBar[0]?.top ?: (viewportHeight - imeBottom)
                val limit = minOf(barTop, viewportHeight - imeBottom) - with(density) { 8.dp.toPx() }
                // The whole box when it fits between the bars, else the line being typed on.
                val fits = layout.height <= limit - topPaddingPx
                val bottom = origin.y + if (fits) layout.height.toFloat() else layout.getLineBottom(line).toFloat()
                if (bottom > limit) listState.scrollBy(bottom - limit)
            }
        } ?: run { textBar[0] = null }
        // Where a hovering pen would draw or erase, and how wide (기획서 5.8.4).
        val hoverAt = hover
        val hoverInk = ink?.takeIf { it.tool != InkTool.Text }
        if (hoverAt != null && hoverInk != null) {
            val size = if (hoverInk.tool == InkTool.Eraser) hoverInk.eraserSize else hoverInk.style.size
            val radius = (size / 2 * viewportWidth * zoom / INK_PAGE_WIDTH).coerceAtLeast(3f)
            Canvas(Modifier.fillMaxSize()) {
                drawCircle(Color.Black.copy(alpha = 0.5f), radius, hoverAt, style = Stroke(width = 2f))
                drawCircle(Color.White.copy(alpha = 0.7f), radius + 2f, hoverAt, style = Stroke(width = 1.5f))
            }
        }
    }
}

/**
 * Where the page's left edge may be ([panX], in px of the page at [zoom]): from 0 to the part that
 * doesn't fit when zoomed in; when shrunk, fixed so the page sits in the middle of the screen.
 */
private fun panRange(viewportWidth: Float, zoom: Float): ClosedFloatingPointRange<Float> {
    val extra = viewportWidth * (zoom - 1f)
    return if (extra < 0f) (extra / 2).let { it..it } else 0f..extra
}

/**
 * Bitmap width for a page: re-rendered only at a few zoom steps (½×, 1×, 2×, 3×) so pinching does not
 * trigger a render per frame, capped by [MAX_RENDER_PIXELS].
 */
private fun renderWidthFor(viewportWidth: Float, zoom: Float, aspect: Float): Int {
    val step = when {
        // Shrunk: more pages show at once, each drawn smaller.
        zoom < 0.75f -> 0.5f
        zoom < 1.5f -> 1f
        zoom < 2.5f -> 2f
        else -> 3f
    }
    val maxWidth = sqrt(MAX_RENDER_PIXELS / aspect)
    return (viewportWidth * step).coerceAtMost(maxWidth).roundToInt().coerceAtLeast(1)
}

@Composable
private fun PageImage(
    document: Document,
    index: Int,
    pageWidth: Float,
    height: Dp,
    renderWidth: Int,
    panX: () -> Float,
    strokes: List<InkStroke>,
    texts: List<InkText>,
    /** The text box being typed into: its editor shows it. */
    skipText: String?,
    /** Search matches on this page, with their number among all matches. */
    found: List<IndexedValue<SearchMatch>>,
    currentMatch: Int,
    /** Selected text on this page. */
    selected: List<RectF>,
    selectionColor: Color,
    /** Colour of the page's edge and the shade under it; null draws neither. */
    edge: Color?,
    /** Told each time the page has been drawn (or found not drawable). */
    onDrawn: () -> Unit,
    /** Drawn in the document's dark look (기획서 5.10); handwriting's black and white swap with it. */
    dark: Boolean,
    /** False while the page may still change ([Document.provisional]): drawn again when it turns true. */
    settled: Boolean = true,
    /** Where the page's bookmark is (기획서 5.5), a fraction down it: a small ribbon at its right there. */
    bookmarkAt: Float? = null,
) {
    val ribbon = MaterialTheme.colorScheme.primary
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    // The look the bitmap was drawn in: a new look is drawn at once, a new zoom after a moment.
    val drawnDark = remember { booleanArrayOf(dark) }
    LaunchedEffect(renderWidth, dark, settled) {
        // Keep showing the previous (blurrier) bitmap while a sharper one renders.
        if (bitmap != null && drawnDark[0] == dark) delay(150)
        drawnDark[0] = dark
        // A page that can't be drawn stays blank; the rest of the document is still readable.
        guarded(null) { document.renderPage(index, renderWidth) }?.takeIf { it.allocationByteCount <= MAX_DRAWN_BYTES }?.let { bitmap = it }
        onDrawn()
    }
    val image = remember(bitmap) { bitmap?.asImageBitmap() }
    // The first drawing fades in over the blank page; sharper redraws replace it at once.
    val appear by animateFloatAsState(if (image != null) 1f else 0f, tween(Motion.APPEAR_MS), label = "page")
    Canvas(Modifier.fillMaxWidth().height(height)) {
        val left = -panX()
        val dstSize = IntSize(pageWidth.roundToInt(), size.height.roundToInt())
        if (edge != null) {
            // A sheet lying on the desk: a hairline around it and a soft shade under its bottom edge,
            // drawn in the gap between pages.
            val dp = 1.dp.toPx()
            drawRect(edge.copy(alpha = 0.04f), Offset(left, size.height), androidx.compose.ui.geometry.Size(pageWidth, 4 * dp))
            drawRect(edge.copy(alpha = 0.04f), Offset(left, size.height), androidx.compose.ui.geometry.Size(pageWidth, 1.5f * dp))
            // One device pixel, just outside the page.
            drawRect(
                edge.copy(alpha = 0.14f), Offset(left - 0.5f, -0.5f),
                androidx.compose.ui.geometry.Size(pageWidth + 1f, size.height + 1f), style = Stroke(width = 1f),
            )
        }
        if (image == null || appear < 1f) drawRect(if (dark) DarkPaper else Paper, topLeft = Offset(left, 0f), size = dstSize.toSize())
        if (image != null) drawImage(image, dstOffset = IntOffset(left.roundToInt(), 0), dstSize = dstSize, alpha = appear)
        for (r in selected) {
            drawRect(
                selectionColor,
                topLeft = Offset(left + r.left * pageWidth, r.top * size.height),
                size = androidx.compose.ui.geometry.Size(r.width() * pageWidth, r.height() * size.height),
            )
        }
        // Found text in yellow, the current match in orange, as browsers mark it; under the handwriting.
        val pad = 1.dp.toPx()
        for ((i, match) in found) {
            val color = if (i == currentMatch) CURRENT_MATCH else OTHER_MATCH
            for (r in match.rects) {
                val topLeft = Offset(left + r.left * pageWidth - pad, r.top * size.height - pad)
                val box = androidx.compose.ui.geometry.Size(r.width() * pageWidth + 2 * pad, r.height() * size.height + 2 * pad)
                // Multiplying darkens, which shows nothing on a page shown dark: there, see-through on top.
                if (dark) drawRect(color.copy(alpha = 0.45f), topLeft, box) else drawRect(color, topLeft, box, blendMode = BlendMode.Multiply)
                // Multiplying vanishes on dark or coloured backgrounds; outline the current match too.
                if (i == currentMatch) drawRect(CURRENT_MATCH, topLeft, box, style = Stroke(width = 2 * pad))
            }
        }
        if (strokes.isNotEmpty() || texts.isNotEmpty()) drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            native.save()
            // A stroke that ran off the page is cut at its edge.
            native.clipRect(left, 0f, left + pageWidth, size.height)
            native.translate(left, 0f)
            InkPainter.draw(native, strokes, texts, pageWidth, skipText, dark)
            native.restore()
        }
        if (bookmarkAt != null) {
            // A ribbon tucked in at the page's top edge, as in a book: 10 by 16 dp, notched at the end.
            val w = 10.dp.toPx()
            val h = 16.dp.toPx()
            val x = left + pageWidth - 16.dp.toPx() - w
            val y = (bookmarkAt * size.height).coerceAtMost(size.height - h)
            val path = androidx.compose.ui.graphics.Path().apply {
                moveTo(x, y)
                lineTo(x + w, y)
                lineTo(x + w, y + h)
                lineTo(x + w / 2, y + h - w / 2)
                lineTo(x, y + h)
                close()
            }
            drawPath(path, ribbon)
        }
    }
}

private fun IntSize.toSize() = androidx.compose.ui.geometry.Size(width.toFloat(), height.toFloat())

/**
 * Missing or unreadable file: say so and offer to find it again or close the tab (기획서 5.3).
 * A locked PDF asks for its password where the device can take one ([onPassword]); one that ended
 * the app while opening last time can be opened again ([onReopen]).
 */
@Composable
private fun OpenFailure(
    error: Exception,
    onRelocate: () -> Unit,
    onClose: () -> Unit,
    onReopen: () -> Unit,
    pdf: Boolean,
    onPassword: ((String) -> Unit)?,
    modifier: Modifier,
) {
    // A SecurityException here comes from opening the file (access lost), not from PdfRenderer —
    // PdfDocument turns the renderer's one into PasswordProtected.
    val missing = error is FileNotFoundException || error is SecurityException
    val reason = (error as? DocumentOpenException)?.reason
    val wrongPassword = reason == DocumentOpenException.Reason.WrongPassword
    val asksPassword = onPassword != null && (reason == DocumentOpenException.Reason.PasswordProtected || wrongPassword)
    val (title, detail) = when {
        missing -> "파일을 찾을 수 없습니다" to "파일이 이동 또는 삭제되었을 수 있습니다."
        asksPassword -> "암호로 보호된 문서입니다" to "문서를 열려면 암호를 입력하세요."
        reason == DocumentOpenException.Reason.PasswordProtected || wrongPassword ->
            "암호로 보호된 문서입니다" to if (pdf) "이 기기에서는 암호 PDF를 열 수 없습니다." else "암호 문서는 아직 지원하지 않습니다."
        reason == DocumentOpenException.Reason.Protected -> "DRM이 적용된 문서입니다" to "DRM이 적용된 문서는 열 수 없습니다."
        reason == DocumentOpenException.Reason.NoPages -> "빈 PDF입니다" to "이 PDF에는 페이지가 없습니다."
        reason == DocumentOpenException.Reason.Unsupported -> "이 형식은 열 수 없습니다" to "아직 지원하지 않는 파일 형식입니다."
        reason == DocumentOpenException.Reason.TooLarge -> "파일이 너무 큽니다" to "이 기기에서 열 수 있는 크기를 초과합니다."
        reason == DocumentOpenException.Reason.PageTooTall -> "페이지 비율이 지원 범위를 벗어납니다" to "가로 대비 세로가 지나치게 긴 페이지는 열 수 없습니다."
        reason == DocumentOpenException.Reason.Interrupted -> "이 파일을 여는 중 앱이 종료되었습니다" to "다시 열면 같은 문제가 반복될 수 있습니다."
        else -> "파일을 열 수 없습니다" to "손상되었거나 지원하지 않는 파일입니다."
    }
    Column(modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))
        // Not saved with the screen's state: a password stays in memory only (기획서 5.5).
        var password by remember { mutableStateOf("") }
        val submit = { if (password.isNotEmpty()) onPassword?.invoke(password) }
        if (asksPassword) {
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("암호") },
                singleLine = true,
                isError = wrongPassword,
                supportingText = if (wrongPassword) {
                    { Text("암호가 맞지 않습니다.") }
                } else null,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
            )
            Spacer(Modifier.height(8.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onClose, shape = MaterialTheme.shapes.small) { Text("탭 닫기") }
            // Finding the file again only helps when it went missing.
            if (missing) Button(onClick = onRelocate, shape = MaterialTheme.shapes.small) { Text("파일 다시 선택") }
            if (asksPassword) Button(onClick = submit, enabled = password.isNotEmpty(), shape = MaterialTheme.shapes.small) { Text("열기") }
            if (reason == DocumentOpenException.Reason.Interrupted) Button(onClick = onReopen, shape = MaterialTheme.shapes.small) { Text("다시 열기") }
        }
    }
}

/**
 * Draggable handle on the right edge for jumping through long documents (기획서 5.5). Appears
 * while scrolling, like Android's fast scroller, so it never sits on top of the page otherwise.
 */
@Composable
private fun FastScroller(
    listState: LazyListState,
    pageCount: Int,
    pageTops: FloatArray,
    contentPadding: PaddingValues,
    onDraggingChange: (Boolean) -> Unit,
    modifier: Modifier,
) {
    if (pageCount < FAST_SCROLL_MIN_PAGES) return
    val scope = rememberCoroutineScope()
    var dragging by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(listState.isScrollInProgress, dragging) {
        if (listState.isScrollInProgress || dragging) {
            visible = true
        } else {
            delay(1500)
            visible = false
        }
    }
    // Read live by the position and the drag handler: a document laid out in the background grows.
    val tops by rememberUpdatedState(pageTops)
    // How far the list can scroll: every page, the gaps and the padding, less the screen.
    fun scrollRange(): Float {
        val info = listState.layoutInfo
        return (tops.last() + info.beforeContentPadding + info.afterContentPadding - info.viewportSize.height).coerceAtLeast(1f)
    }
    // How far through the document, 0..1: how far the list is scrolled, in pixels, of how far it can.
    val progress by remember {
        derivedStateOf {
            val first = listState.firstVisibleItemIndex.coerceIn(0, tops.size - 1)
            ((tops[first] + listState.firstVisibleItemScrollOffset) / scrollRange()).coerceIn(0f, 1f)
        }
    }
    AnimatedVisibility(
        visible,
        modifier
            .fillMaxHeight()
            .padding(top = contentPadding.calculateTopPadding(), bottom = contentPadding.calculateBottomPadding()),
        enter = fadeIn(),
        exit = fadeOut(),
    ) {
        BoxWithConstraints(Modifier.fillMaxHeight().width(36.dp)) {
            val trackHeight = constraints.maxHeight.toFloat()
            val thumbHeight = with(LocalDensity.current) { 48.dp.toPx() }
            // Where on the handle it was picked up, so it moves with the finger instead of jumping under it.
            var grab by remember { mutableFloatStateOf(0f) }
            // The same sum as [progress], backwards: the page and the place in it that far down.
            fun jumpTo(y: Float) {
                val fraction = ((y - grab) / (trackHeight - thumbHeight)).coerceIn(0f, 1f)
                val target = fraction * scrollRange()
                var page = 0
                var last = tops.size - 2
                while (page < last) {
                    val mid = (page + last + 1) / 2
                    if (tops[mid] <= target) page = mid else last = mid - 1
                }
                scope.launch { listState.scrollToItem(page, (target - tops[page]).roundToInt()) }
            }
            fun setDragging(value: Boolean) {
                dragging = value
                onDraggingChange(value)
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectVerticalDragGestures(
                            onDragStart = {
                                val thumbTop = progress * (trackHeight - thumbHeight)
                                grab = if (it.y in thumbTop..thumbTop + thumbHeight) it.y - thumbTop else thumbHeight / 2
                                setDragging(true)
                                jumpTo(it.y)
                            },
                            onDragEnd = { setDragging(false) },
                            onDragCancel = { setDragging(false) },
                        ) { change, _ ->
                            change.consume()
                            jumpTo(change.position.y)
                        }
                    }
            )
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .offset { IntOffset(0, (progress * (trackHeight - thumbHeight)).roundToInt()) }
                    .padding(end = 4.dp)
                    .size(width = if (dragging) 8.dp else 6.dp, height = 48.dp)
                    .background(
                        // Held: the accent, so it reads as picked up.
                        if (dragging) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        MaterialTheme.shapes.extraSmall,
                    )
            )
        }
    }
}

/** "12 / 240", shown while scrolling (or [active]) and briefly after; "240+" while more pages are being laid out. */
/**
 * The page being read: the one across the middle of the screen (in the gap between two, the one
 * below). The page number and the bookmark button both go by it (기획서 5.5).
 */
private fun LazyListState.centerPage(): androidx.compose.foundation.lazy.LazyListItemInfo? {
    val info = layoutInfo
    val center = (info.viewportStartOffset + info.viewportEndOffset) / 2
    return info.visibleItemsInfo.firstOrNull { it.offset + it.size > center } ?: info.visibleItemsInfo.lastOrNull()
}

@Composable
private fun PageIndicator(listState: LazyListState, pageCount: Int, complete: Boolean, active: Boolean, modifier: Modifier) {
    val currentPage by remember { derivedStateOf { (listState.centerPage()?.index ?: 0) + 1 } }
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(listState.isScrollInProgress, active, currentPage) {
        if (listState.isScrollInProgress || active) {
            visible = true
        } else {
            delay(1200)
            visible = false
        }
    }
    // Extra end padding keeps it clear of the fast-scroll handle.
    AnimatedVisibility(visible, modifier.navigationBarsPadding().padding(start = 16.dp, top = 16.dp, bottom = 16.dp, end = 44.dp), enter = fadeIn(), exit = fadeOut()) {
        Text(
            "$currentPage / $pageCount" + if (complete) "" else "+",
            Modifier
                .background(MaterialTheme.colorScheme.floating, CircleShape)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            color = MaterialTheme.colorScheme.onFloating,
            style = MaterialTheme.typography.labelMedium.tabularNumbers(),
        )
    }
}
