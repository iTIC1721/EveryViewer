package com.tabpdf.doc.office

import com.tabpdf.doc.Pictures
import com.tabpdf.doc.SvgPictures
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.BackgroundColorSpan
import com.tabpdf.doc.DocLook
import com.tabpdf.doc.LookBackgroundSpan
import com.tabpdf.doc.LookColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.LineHeightSpan
import android.text.style.MetricAffectingSpan
import android.text.style.ReplacementSpan
import android.text.style.StrikethroughSpan
import android.text.style.TabStopSpan
import android.text.style.UnderlineSpan
import com.tabpdf.doc.FLOW_PAINT_FLAGS
import com.tabpdf.doc.FLOW_WIDTH
import com.tabpdf.doc.FileFormats
import com.tabpdf.doc.FlowBlock
import com.tabpdf.doc.FlowBuilder
import com.tabpdf.doc.FlowDocument
import com.tabpdf.doc.Found
import com.tabpdf.doc.TextSink
import com.tabpdf.doc.LinkSpan
import com.tabpdf.doc.Placed
import com.tabpdf.doc.SheetDocument
import com.tabpdf.doc.SheetFrame
import com.tabpdf.doc.StackBlock
import com.tabpdf.doc.TextBlock
import com.tabpdf.doc.flowPaint
import com.tabpdf.doc.offset
import com.tabpdf.doc.paginate
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Lays an [OfficeDocument] out on sheets (기획서 5.7). The sheet is FLOW_WIDTH units wide, so one
 * point is FLOW_WIDTH / page width units; text keeps its size relative to the sheet, as in print.
 */
class OfficeLayout private constructor(private val unit: Float) {
    /** The page's left margin and width in flow units, for pictures placed from the page's edge. */
    private var pageLeft = 0f
    private var pageWidth = 0f

    companion object {
        fun layOut(doc: OfficeDocument): SheetDocument {
            val page = doc.page
            checkPaper(page.width, page.height)
            // Margins wider or taller than the paper: no room to lay anything out (the pages would never end).
            if (page.width - page.left - page.right < 1f || page.bodyBottom - page.bodyTop < 1f) {
                throw java.io.IOException("Margins leave no room")
            }
            val layout = OfficeLayout(FLOW_WIDTH / page.width)
            val u = layout.unit
            val left = page.left * u
            val width = (page.width - page.left - page.right) * u
            layout.pageLeft = left
            layout.pageWidth = FLOW_WIDTH

            val body = FlowBuilder()
            layout.blocks(doc.body, width, left, body)

            fun header(blocks: List<OfficeBlock>) =
                if (blocks.isEmpty()) emptyList() else listOf(Placed(layout.stack(blocks, width), left, page.headerTop * u))
            fun footer(blocks: List<OfficeBlock>) = if (blocks.isEmpty()) emptyList() else {
                val footer = layout.stack(blocks, width)
                listOf(Placed(footer, left, page.footerBottom * u - footer.height))
            }
            val frame = SheetFrame(
                height = page.height * u,
                bodyTop = page.bodyTop * u,
                bodyHeight = (page.bodyBottom - page.bodyTop) * u,
                header = header(doc.header),
                footer = footer(doc.footer),
                firstHeader = doc.firstHeader?.let(::header),
                firstFooter = doc.firstFooter?.let(::footer),
            )
            val boundaries = paginate(
                body.contentEnd, body.breaks(), frame.bodyHeight, body.pageBreaks(), body::nextContent,
                lead = { y -> body.repeatAt(y)?.block?.repeatedTop ?: 0f },
                // Word's own page ends, saved in the file, win over small differences in the layout,
                // the page then running a little into its bottom margin.
                savedEnds = body.pageEnds(),
                overrun = min(frame.bodyHeight * 0.05f, (frame.height - frame.bodyTop - frame.bodyHeight) / 2),
                room = body::roomBelow,
                overhang = body.overhang,
                tight = body::tightBreaks,
            )
            val repeated = List(boundaries.size - 1) { i -> if (i == 0) null else body.repeatAt(boundaries[i]) }
            return SheetDocument(body.blocks.toList(), boundaries, frame, page.width, body.headings.toList(), repeated)
        }

        /**
         * [blocks] as one block [width] points wide, at [unit] flow units per point (a slide's text
         * box or table). Without [wrap] lines are only broken where the text breaks them and the
         * block is as wide as its longest line. Returns the block and its width in flow units.
         */
        fun box(blocks: List<OfficeBlock>, width: Float, unit: Float, wrap: Boolean = true): Pair<StackBlock, Float> {
            val layout = OfficeLayout(unit)
            val w = if (wrap) width * unit else max(width * unit, layout.naturalWidth(blocks))
            return layout.stack(blocks, w) to w
        }

        /**
         * [body] as one flowing sheet [pageWidth] points wide, cut into pages only for drawing
         * (HTML: the page has no paper size), with [bottom] points of room after the last block.
         */
        /** [darkPaper]: the paper of the content's dark look (기획서 5.10), null if it has none. */
        fun flow(body: List<OfficeBlock>, pageWidth: Float, bottom: Float, maxPageHeight: Float, darkPaper: Int? = null): FlowDocument {
            val layout = OfficeLayout(FLOW_WIDTH / pageWidth)
            val out = FlowBuilder()
            layout.blocks(body, FLOW_WIDTH, 0f, out)
            out.space(bottom * layout.unit)
            return out.build(maxPageHeight, pageGaps = false, darkPaper = darkPaper)
        }

        /** No break is allowed between two of these (Korean words kept whole, like both editors). */
        private fun isCjk(c: Char): Boolean {
            val block = Character.UnicodeBlock.of(c)
            return block == Character.UnicodeBlock.HANGUL_SYLLABLES ||
                block == Character.UnicodeBlock.HANGUL_JAMO ||
                block == Character.UnicodeBlock.HANGUL_COMPATIBILITY_JAMO ||
                block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
        }

        /** Where a line may break with [Paragraph.breaksAtSpaces], besides spaces: after these. */
        private const val DASHES = "-–—"

        /** Set apart from the letters around them. */
        private const val GAPS = " \t\u205F"

        /** The room Word leaves between two scripts: a space of its own kind, to be left out of searches and copies. */
        private const val GAP_SPACE = '\u205F'
        /** Lines are laid out without the letter spacing at their ends ([trimmedSpacing]). */
        private val TRIMS_SPACING = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM

        private const val WORD_JOINER = '⁠'
        private const val ZERO_WIDTH_SPACE = '​'

        /** Marks Unicode won't put at the start of a line even after a space (UAX #14 LB13). */
        private const val NO_BREAK_BEFORE = ")]}!?;:/,.、。」』〉》】〕），．：；！？"
    }

    /** Lays [list] out top to bottom into [out], [width] wide starting at [x]. */
    private fun blocks(list: List<OfficeBlock>, width: Float, x: Float, out: FlowBuilder) {
        for ((i, block) in list.withIndex()) {
            when (block) {
                is Paragraph -> {
                    fun sameStyle(other: OfficeBlock?) = block.contextualSpacing && other is Paragraph && other.styleKey == block.styleKey
                    val previous = list.getOrNull(i - 1) as? Paragraph
                    // What the paragraph before already left, where the two spaces merge.
                    val left = if (block.mergesSpace && previous != null && !(previous.contextualSpacing && previous.styleKey == block.styleKey)) previous.spaceAfter else 0f
                    val before = if (sameStyle(previous)) 0f else (block.spaceBefore - left).coerceAtLeast(0f)
                    // Neighbours with the same lines around them stand in one frame.
                    fun sameFrame(other: OfficeBlock?) = other is Paragraph && other.frame == block.frame &&
                        other.indentLeft == block.indentLeft && other.indentRight == block.indentRight
                    val frame = block.frame?.let { FrameLines(it, unit, top = !sameFrame(previous), bottom = !sameFrame(list.getOrNull(i + 1)), above = ((previous?.spaceAfter ?: 0f) + before) * unit) }
                    paragraph(block, width, x, out, before, spaceAfter = !sameStyle(list.getOrNull(i + 1)), frame)
                }
                is Table -> {
                    if (block.pageBreakBefore) out.pageBreak()
                    out.space(block.spaceBefore * unit)
                    // Content-sized (HTML) tables fit beside their indent; Word and Hangul tables keep their widths.
                    val contentSized = block.columns.any { it <= 0f }
                    // A Word table wider than the text runs on into the right margin (to the paper's edge) rather than shrinking.
                    val room = if (block.bordersInRows && pageWidth > 0f && x == pageLeft) pageWidth - x else width
                    val table = TableBlock(block, if (contentSized) width - (block.indent.coerceAtLeast(0f) + block.indentRight) * unit else room)
                    val offset = when (block.align) {
                        Align.Center -> (width - table.width) / 2
                        Align.Right -> width - table.width
                        else -> block.indent * unit
                    }
                    out.add(table, x + offset.coerceAtLeast(0f))
                }
                is Box -> {
                    out.space(block.spaceBefore * unit)
                    // Headings inside count as at the box's top (it is laid out as one block).
                    fun inner(list: List<OfficeBlock>) {
                        for (b in list) when (b) {
                            is Paragraph -> marks(b, out)
                            is Box -> inner(b.blocks)
                            is Table -> Unit
                        }
                    }
                    inner(block.blocks)
                    val left = block.indentLeft * unit
                    out.add(BoxBlock(block, (width - left - block.indentRight * unit).coerceAtLeast(unit * 20)), x + left)
                }
            }
        }
    }

    /**
     * [list] as one block [width] wide (a cell's content, a header). Hangul doesn't count the
     * spacing under the last line of a cell, so neither do we.
     */
    private fun stack(list: List<OfficeBlock>, width: Float): StackBlock {
        val out = FlowBuilder()
        blocks(list, width, 0f, out)
        val last = out.blocks.lastOrNull()
        val trailing = (last?.block as? ParagraphBlock)?.takeIf { last.bottom == out.y }?.trailingSpace ?: 0f
        return StackBlock(out.blocks.toList(), out.y - trailing)
    }

    // ---- Paragraphs ----

    private fun paragraph(p: Paragraph, width: Float, x: Float, out: FlowBuilder, spaceBefore: Float, spaceAfter: Boolean, frame: FrameLines?) {
        if (p.pageBreakBefore) out.pageBreak()
        out.space(spaceBefore * unit)
        marks(p, out)
        val hanging = (-p.firstLine).coerceAtLeast(0f) * unit
        val left = (p.indentLeft * unit - hanging).coerceAtLeast(0f)
        val textWidth = (width - left - p.indentRight * unit).coerceAtLeast(unit * 20)
        val layout = paragraphLayout(p, textWidth, hanging)
        val spacing = p.lineSpacing
        val trailing = if (spacing is LineSpacing.Multiple && spacing.factor > spacing.textHeight) {
            val lastSize = (layout.text as? Spanned)?.let { t ->
                val start = layout.getLineStart(layout.lineCount - 1)
                t.getSpans(start, t.length, RunStyleSpan::class.java).maxOfOrNull { it.size }
            } ?: 0f
            (spacing.factor - spacing.textHeight) * lastSize
        } else {
            0f
        }
        frame?.topBlock(textWidth)?.let {
            out.add(it, x + left)
            out.keepWithNext()
        }
        out.add(ParagraphBlock(layout, trailing, floating(layout, width, left), frame, textWidth, p.keepsPairs, p.keepsLines), x + left)
        if (p.keepsWithNext) out.keepWithNext()
        if (spaceAfter) out.space(p.spaceAfter * unit)
    }

    /** [p]'s heading and named places, at the flow's current position. */
    private fun marks(p: Paragraph, out: FlowBuilder) {
        p.outlineLevel?.let { out.heading(it, p.plainText) }
        for (id in p.anchors) out.anchor(id)
    }

    /** Width the blocks of [list] take when no line is broken. */
    private fun naturalWidth(list: List<OfficeBlock>): Float = list.maxOfOrNull { block ->
        when (block) {
            is Paragraph -> {
                val hanging = (-block.firstLine).coerceAtLeast(0f) * unit
                val layout = paragraphLayout(block, 1_000_000f, hanging, Align.Left)
                val lines = (0 until layout.lineCount).maxOfOrNull { layout.getLineWidth(it) } ?: 0f
                lines + (block.indentLeft + block.indentRight) * unit - hanging + 1f
            }
            is Table -> naturalColumns(block).sum() + block.indent * unit
            is Box -> naturalWidth(block.blocks) + (block.indentLeft + block.indentRight + block.padding.left + block.padding.right) * unit
        }
    } ?: 0f

    /**
     * Column widths of [table] with no line broken: as given, or for columns sized to their
     * content (0), as wide as their widest cell. A cell spanning columns widens them evenly.
     */
    private fun naturalColumns(table: Table): FloatArray {
        val widths = FloatArray(table.columns.size) { table.columns[it] * unit }
        val auto = BooleanArray(widths.size) { table.columns[it] <= 0f }
        if (auto.none { it }) return widths
        fun need(c: TableCell) = naturalWidth(c.blocks) + (c.padding.left + c.padding.right) * unit
        val inRange = table.cells.filter { it.column in widths.indices }
        for (c in inRange.filter { it.columnSpan == 1 }) {
            if (auto[c.column]) widths[c.column] = max(widths[c.column], need(c))
        }
        for (c in inRange.filter { it.columnSpan > 1 }) {
            val span = c.column until (c.column + c.columnSpan).coerceAtMost(widths.size)
            val autoInSpan = span.filter { auto[it] }
            val lack = need(c) - span.sumOf { widths[it].toDouble() }.toFloat()
            if (lack > 0f && autoInSpan.isNotEmpty()) autoInSpan.forEach { widths[it] += lack / autoInSpan.size }
        }
        return widths
    }

    /**
     * Columns sized to content (HTML's automatic table layout, simplified): at their natural width
     * if the table fits in [available], widened to the width the table asks for; otherwise every
     * column first gets up to an equal share, and what is left goes to the wider ones in proportion.
     */
    private fun fittedColumns(table: Table, available: Float): FloatArray {
        val natural = naturalColumns(table)
        val total = natural.sum()
        val wanted = table.width?.let { minOf(it * unit, available) }
        if (total <= available) {
            if (wanted == null || wanted <= total || total <= 0f) return natural
            // The room left goes to the content-sized columns; columns with a given width keep it.
            val auto = natural.indices.filter { table.columns[it] <= 0f }
            val autoTotal = auto.sumOf { natural[it].toDouble() }.toFloat()
            val extra = wanted - total
            return FloatArray(natural.size) {
                when {
                    it !in auto -> natural[it]
                    autoTotal > 0f -> natural[it] + extra * natural[it] / autoTotal
                    else -> natural[it] + extra / auto.size
                }
            }
        }
        val share = available / natural.size
        val widths = FloatArray(natural.size) { minOf(natural[it], share) }
        val left = available - widths.sum()
        val wanting = natural.indices.sumOf { (natural[it] - widths[it]).toDouble() }.toFloat()
        if (wanting > 0f) for (i in widths.indices) widths[i] += left * (natural[i] - widths[i]) / wanting
        return widths
    }

    private fun paragraphLayout(p: Paragraph, width: Float, hanging: Float, align: Align = p.align): StaticLayout {
        val text = SpannableStringBuilder()
        var hasObjects = false
        val sizes = mutableListOf<Float>()
        val pageEnds = mutableListOf<Int>()
        val floats = mutableListOf<Run.Picture>()
        fun appendRun(run: Run, nextLetter: Char? = null) {
            val start = text.length
            when (run) {
                is Run.Text -> {
                    val s = run.style
                    if (s.latinFont == null && s.eastAsiaFont == null) {
                        appendLetters(text, run.text, p.keepWords)
                        if (text.length == start) return
                        text.setSpan(RunStyleSpan(s, unit), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    } else {
                        appendInWordFonts(text, run.text, s, p, after = nextLetter)
                        if (text.length == start) return
                    }
                    sizes += s.size
                    text.setSpan(
                        if (s.darkColor != null) LookColorSpan(s.color, s.darkColor) else ForegroundColorSpan(s.color),
                        start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                    if (s.darkBackground != null) {
                        if (s.background != 0 || s.darkBackground != 0) text.setSpan(LookBackgroundSpan(s.background, s.darkBackground), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    } else if (s.background != 0) {
                        text.setSpan(BackgroundColorSpan(s.background), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    if (s.underline) text.setSpan(UnderlineSpan(), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    if (s.strike) text.setSpan(StrikethroughSpan(), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    run.link?.let { text.setSpan(LinkSpan(it), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
                }
                is Run.Picture -> if (run.floating != null) {
                    floats += run
                } else {
                    hasObjects = true
                    text.append('￼')
                    val scale = minOf(1f, width / (run.width * unit))
                    text.setSpan(
                        PictureSpan(run.bytes, run.width * unit * scale, run.height * unit * scale, run.dark),
                        start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
                Run.PageEnd -> pageEnds += text.length
                is Run.Unsupported -> {
                    hasObjects = true
                    text.append('￼')
                    val scale = minOf(1f, width / (run.width * unit))
                    text.setSpan(EmptyBoxSpan(run.width * unit * scale, run.height * unit * scale), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
        }
        p.label?.let {
            if (p.labelInHang && it is Run.Text) {
                val start = text.length
                text.append('￼')
                text.setSpan(LabelSpan(it, unit, hanging), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            } else {
                appendRun(it)
                text.append(p.labelEnd)
            }
        }
        p.runs.forEachIndexed { i, run ->
            appendRun(run, p.runs.getOrNull(i + 1).let { (it as? Run.Text)?.text?.firstOrNull() })
        }
        val baseSize = sizes.maxOrNull() ?: p.markStyle?.size ?: (p.label as? Run.Text)?.style?.size ?: 10f
        val paint = flowPaint(baseSize * unit)
        if (text.isEmpty()) {
            // An empty paragraph still takes a line, in the size of its paragraph mark.
            text.append(' ')
            val mark = p.markStyle ?: TextStyle(size = baseSize)
            text.setSpan(RunStyleSpan(mark, unit, line = OfficeFonts.find(OfficeFonts.fontFor(' ', mark))), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        } else if (text.last() == '\n') {
            // A line break that ends the paragraph leaves an empty line in Word; StaticLayout makes none.
            text.append(ZERO_WIDTH_SPACE)
        }
        // Only the paragraph's first line takes the first-line indent: lines after a line break
        // ('\n', which starts a new paragraph for StaticLayout) stay at the left indent.
        val firstBreak = text.indexOf('\n').let { if (it < 0) text.length else it + 1 }
        if (hanging > 0f) {
            text.setSpan(LeadingMarginSpan.Standard(0, hanging.roundToInt()), 0, firstBreak, Spanned.SPAN_INCLUSIVE_EXCLUSIVE)
            if (firstBreak < text.length) {
                text.setSpan(LeadingMarginSpan.Standard(hanging.roundToInt()), firstBreak, text.length, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
            }
        } else if (p.firstLine > 0f) {
            text.setSpan(LeadingMarginSpan.Standard((p.firstLine * unit).roundToInt(), 0), 0, firstBreak, Spanned.SPAN_INCLUSIVE_EXCLUSIVE)
        }
        val lineWidth = width - trimmedSpacing(text)
        val layoutWidth = ceil(lineWidth - 0.1f).toInt().coerceAtLeast(1)
        // A layout is a whole number of units wide: its letters are made as much wider as it is, or a
        // line would hold a word that just doesn't fit.
        if (p.breaksAtSpaces && lineWidth > 1f) {
            for (span in text.getSpans(0, text.length, RunStyleSpan::class.java)) span.stretch = layoutWidth / lineWidth
        }
        p.tabs?.let { setTabStops(text, it, p, lineWidth, hanging, paint) }
        if (floats.isNotEmpty()) text.setSpan(FloatsSpan(floats), 0, text.length, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
        if (pageEnds.isNotEmpty()) text.setSpan(PageEndsSpan(pageEnds.toIntArray()), 0, text.length, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
        // A line with no text (after a line break that ends the paragraph) takes the paragraph mark's font.
        val mark = p.markStyle?.let { RunStyleSpan(it, unit, line = OfficeFonts.find(OfficeFonts.fontFor(' ', it))) }
        text.setSpan(LineHeightRule(p.lineSpacing, unit, hasObjects, mark, p.lineGrid * unit), 0, text.length, Spanned.SPAN_INCLUSIVE_INCLUSIVE)

        return StaticLayout.Builder.obtain(text, 0, text.length, paint, layoutWidth)
            .setAlignment(
                when (align) {
                    Align.Center -> Layout.Alignment.ALIGN_CENTER
                    Align.Right -> Layout.Alignment.ALIGN_OPPOSITE
                    else -> Layout.Alignment.ALIGN_NORMAL
                }
            )
            .setJustificationMode(if (align == Align.Justify) Layout.JUSTIFICATION_MODE_INTER_WORD else Layout.JUSTIFICATION_MODE_NONE)
            .setIncludePad(false)
            .setLineSpacing(0f, 1f)
            .build()
    }

    /**
     * Tab stops for each line of [text] that has tabs. Android knows left stops only, so what comes
     * after a tab to a right or centred stop is measured and its tab ends that much earlier. Such a
     * line is one that isn't wrapped; the lines of one that is go by the left stops.
     */
    private fun setTabStops(text: SpannableStringBuilder, tabs: Tabs, p: Paragraph, width: Float, hanging: Float, paint: TextPaint) {
        val edge = (p.indentLeft * unit - hanging).coerceAtLeast(0f)
        var start = 0
        while (start < text.length) {
            val end = text.indexOf('\n', start).let { if (it < 0) text.length else it }
            val inLine = (start until end).filter { text[it] == '\t' }
            if (inLine.isNotEmpty()) {
                // The text layout measures stops from the line's own start.
                val margin = if (start == 0) p.firstLine.coerceAtLeast(0f) * unit else hanging
                val own = tabs.stops.map { TabStop(it.position * unit - edge - margin, it.align, it.leader) } +
                    // The hanging indent is a stop too.
                    if (hanging > 0f && start == 0) listOf(TabStop(hanging)) else emptyList()
                val last = own.maxOfOrNull { it.position } ?: 0f
                val room = width - margin
                // Counted from the line's start: a broken file's huge indent must not make this endless.
                val every = tabs.every * unit
                val steps = if (every < 1f) emptyList() else generateSequence(every - (edge + margin) % every) { it + every }
                    .takeWhile { it < room }.filter { it > last }.toList()
                val stops = (own + steps.map { TabStop(it) }).filter { it.position > 0f }.sortedBy { it.position }
                fun measured(from: Int, to: Int) = if (to > from) Layout.getDesiredWidth(text, from, to, paint) else 0f

                var x = measured(start, inLine[0])
                val leaders = mutableListOf<Pair<Int, LeaderSpan>>()
                val targets = inLine.mapIndexed { i, at ->
                    val next = measured(at + 1, inLine.getOrElse(i + 1) { end })
                    val stop = stops.firstOrNull { it.position > x + 0.5f }
                    val target = when (stop?.align) {
                        // A unit short, so that text ending at the line's end isn't wrapped for the rounding.
                        Align.Right -> max(x + 1f, min(stop.position, room) - next - 1f)
                        Align.Center -> max(x + 1f, min(stop.position - next / 2, room - next - 1f))
                        else -> stop?.position ?: (x + 1f)
                    }
                    stop?.leader?.let { leaders += at to LeaderSpan(it, target - x) }
                    x = target + next
                    target
                }
                val used = if (x <= room) targets else stops.filter { it.align == Align.Left }.map { it.position }
                if (x <= room) for ((at, leader) in leaders) text.setSpan(leader, at, at + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                for (t in used) {
                    text.setSpan(TabStopSpan.Standard(t.roundToInt()), start, end, Spanned.SPAN_INCLUSIVE_EXCLUSIVE)
                }
            }
            start = end + 1
        }
    }

    /**
     * From Android 15 a line is laid out without the letter spacing at its two ends (half a letter's
     * at each), which Word's widths — here made of letter spacing — count: how much too long the
     * lines would get.
     */
    private fun trimmedSpacing(text: Spanned): Float {
        if (!TRIMS_SPACING) return 0f
        var sum = 0f
        var letters = 0
        for (eastAsian in listOf(true, false)) {
            // Hangul has much more of it than Latin letters, and Korean lines mostly begin and end with it.
            for (span in text.getSpans(0, text.length, RunStyleSpan::class.java)) {
                val from = text.getSpanStart(span)
                val to = text.getSpanEnd(span)
                if (span.line == null || text[from] in GAPS || OfficeFonts.isEastAsian(text[from]) != eastAsian) continue
                sum += span.spacing * (to - from)
                letters += to - from
            }
            if (letters > 0) break
        }
        return if (letters > 0) sum / letters else 0f
    }

    private fun appendLetters(text: SpannableStringBuilder, letters: CharSequence, keepWords: Boolean, officeBreaks: Boolean = false, atSpaces: Boolean = false) {
        for (c in letters) {
            val last = text.lastOrNull()
            if (keepWords && last != null && if (atSpaces) !mayBreakBetween(last, c) else isCjk(last) && isCjk(c)) text.append(WORD_JOINER)
            // Office may end a line at any space (Unicode keeps a space with a closing mark after it)
            // and after a hyphen inside a word.
            if (officeBreaks && last == ' ' && c in NO_BREAK_BEFORE) text.append(ZERO_WIDTH_SPACE)
            if (atSpaces && last != null && last in DASHES && c !in DASHES && c !in NO_BREAK_BEFORE && !c.isWhitespace()) text.append(ZERO_WIDTH_SPACE)
            if (officeBreaks && !atSpaces && last == '-' && c.isLetterOrDigit() && text.getOrNull(text.length - 2)?.isLetterOrDigit() == true) text.append(ZERO_WIDTH_SPACE)
            // After a closing quote too, where words may be broken (Unicode can't tell it from an opening one).
            if (officeBreaks && !keepWords && last == '"' && isCjk(c) && text.getOrNull(text.length - 2)?.isWhitespace() == false) text.append(ZERO_WIDTH_SPACE)
            text.append(c)
        }
    }

    /**
     * Whether Word may end a line between [a] and [b] where it breaks at spaces only: beside a
     * space and after a dash (measured). Between two Latin letters no line ends anyway: also true,
     * so that nothing is put between them.
     */
    private fun mayBreakBetween(a: Char, b: Char): Boolean =
        a.isWhitespace() || b.isWhitespace() || (a in DASHES && b !in DASHES && b !in NO_BREAK_BEFORE) || a == WORD_JOINER || a == ZERO_WIDTH_SPACE || a == '￼' ||
            (a.isLetterOrDigit() && b.isLetterOrDigit() && !isCjk(a) && !isCjk(b))

    /** Sets a letter apart from the one before it if they are of two scripts ([Paragraph.gapsLetters]). */
    private fun appendGap(text: SpannableStringBuilder, last: Char, next: Char, p: Paragraph) {
        if (!OfficeFonts.isScriptChange(last, next, p.gapsLetters, p.gapsDigits)) return
        val before = text.getSpans(text.length - 1, text.length, RunStyleSpan::class.java).firstOrNull() ?: return
        // A real space made that wide: a line that ends there leaves it out, as Word does. (A span
        // that replaces a letter would let the line end on both sides of it, joiners or not.)
        val start = text.length
        text.append(GAP_SPACE)
        val style = before.style.copy(letterSpacing = 0f)
        val fit = widthFit(text, start, style, before.line?.scriptGap(style.bold) ?: DEFAULT_SCRIPT_GAP)
        text.setSpan(RunStyleSpan(style, unit, fit, before.line), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (p.keepWords) text.append(WORD_JOINER)
    }

    /**
     * [letters] in [style], in pieces of one Word font each (Latin and Hangul may differ) and cut
     * at spaces, each piece spaced out or in to the width it has in Word. Lines then break where
     * Word breaks them though the system font draws them.
     */
    private fun appendInWordFonts(text: SpannableStringBuilder, letters: String, style: TextStyle, p: Paragraph, after: Char?) {
        val before = text.lastOrNull { it != WORD_JOINER && it != ZERO_WIDTH_SPACE }
        var i = 0
        while (i < letters.length) {
            val name = OfficeFonts.fontFor(letters[i], style)
            var j = i + 1
            if (letters[i] !in GAPS) while (
                j < letters.length && letters[j] !in GAPS && OfficeFonts.fontFor(letters[j], style) == name &&
                OfficeFonts.isEastAsian(letters[j - 1]) == OfficeFonts.isEastAsian(letters[j])
            ) j++
            (letters.getOrNull(i - 1) ?: before)?.let { if (text.isNotEmpty()) appendGap(text, it, letters[i], p) }
            val halfSpace = if (style.halfSpaces && letters[i] == ' ' && OfficeFonts.isHalfSpace(letters.getOrNull(i - 1) ?: before, letters.getOrNull(i + 1) ?: after)) {
                OfficeFonts.halfSpace(style)
            } else {
                null
            }
            val start = text.length
            appendLetters(text, letters.subSequence(i, j), p.keepWords, officeBreaks = true, atSpaces = p.breaksAtSpaces)
            val font = OfficeFonts.find(name)
            val pieceStyle = if (name != null) style.copy(font = fontKind(name)) else style
            val ems = halfSpace ?: font?.width(letters.substring(i, j), style.bold, style.kerning)
            // A Latin word is made wider or narrower rather than spaced where the spacing at a
            // line's ends doesn't count ([trimmedSpacing] can only guess how much that is).
            val scale = if (ems != null && TRIMS_SPACING && style.letterSpacing == 0f && letters[i].isLetterOrDigit() && !OfficeFonts.isEastAsian(letters[i])) {
                widthScale(text, start, pieceStyle, ems)
            } else {
                1f
            }
            val scaled = if (scale == 1f) pieceStyle else pieceStyle.copy(scaleX = pieceStyle.scaleX * scale)
            val fit = if (ems == null || scale != 1f) 0f else widthFit(text, start, pieceStyle, ems)
            text.setSpan(RunStyleSpan(scaled, unit, fit, font), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            i = j
        }
    }

    private val measurePaint = TextPaint()

    private fun paintFor(style: TextStyle) = measurePaint.apply {
        reset()
        flags = FLOW_PAINT_FLAGS
        RunStyleSpan(style, unit).updateMeasureState(this)
    }

    /** How much wider letters make text[start…] [ems] wide; 1 if they would look pressed or stretched. */
    private fun widthScale(text: CharSequence, start: Int, style: TextStyle, ems: Float): Float {
        val paint = paintFor(style)
        val natural = paint.getRunAdvance(text, start, text.length, start, text.length, false, text.length)
        return if (natural <= 0f) 1f else (ems * paint.textSize * style.scaleX / natural).takeIf { it in 0.88f..1.12f } ?: 1f
    }

    /** Letter spacing (ems) that makes text[start…] [ems] wide. */
    private fun widthFit(text: CharSequence, start: Int, style: TextStyle, ems: Float): Float {
        val paint = paintFor(style)
        // Advances as laid out (measureText rounds up, a lot at these sizes).
        fun width() = paint.getRunAdvance(text, start, text.length, start, text.length, false, text.length)
        paint.letterSpacing = 0f
        val natural = width()
        paint.letterSpacing = 0.1f
        // Measured, not computed: how the system spaces letters (joiners, clusters) is its own business.
        val perEm = (width() - natural) / 0.1f
        if (perEm <= 0f) return 0f
        return ((ems * paint.textSize * paint.textScaleX - natural) / perEm).coerceIn(-0.5f, 1f)
    }

    /** [layout]'s floating pictures, placed in its block: its text column is [width] wide and starts [left] before it. */
    private fun floating(layout: StaticLayout, width: Float, left: Float): List<FloatingPicture> {
        val pictures = (layout.text as? Spanned)?.let { t -> t.getSpans(0, t.length, FloatsSpan::class.java).firstOrNull()?.pictures }
        return pictures.orEmpty().map { picture ->
            val f = picture.floating!!
            val w = picture.width * unit
            val h = picture.height * unit
            // From the page's edge: the column is taken to start at the left margin.
            val frameLeft = if (f.fromPage) -pageLeft else 0f
            val frameWidth = if (f.fromPage && pageWidth > 0f) pageWidth else width
            val x = frameLeft + when (f.align) {
                Align.Center -> (frameWidth - w) / 2
                Align.Right -> frameWidth - w
                Align.Left, Align.Justify -> 0f
                null -> f.x * unit
            }
            FloatingPicture(PictureSpan(picture.bytes, w, h, picture.dark), RectF(x - left, f.y * unit, x - left + w, f.y * unit + h), f.behind)
        }
    }

    // ---- Tables ----

    /** A table; pages may end between rows that no merged cell spans. */
    private inner class TableBlock(table: Table, available: Float) : FlowBlock() {
        private val columnWidths: FloatArray
        private val columnLefts: FloatArray
        private val rowTops: FloatArray
        private val cells: List<Pair<TableCell, StackBlock>>
        val width: Float
        override val height: Float
        override val breaks: FloatArray
        override val repeatedTop: Float
        override val pageEnds: FloatArray
        private val bordersInRows = table.bordersInRows
        private val keepWhole = table.rows.map { it.keepWhole }

        init {
            val natural = if (table.columns.any { it <= 0f }) fittedColumns(table, available).toList() else table.columns.map { it * unit }
            val fit = if (natural.sum() > available) available / natural.sum() else 1f
            columnWidths = natural.map { it * fit }.toFloatArray()
            width = columnWidths.sum()
            columnLefts = FloatArray(columnWidths.size + 1).also { for (i in columnWidths.indices) it[i + 1] = it[i] + columnWidths[i] }

            fun spanWidth(c: TableCell): Float {
                val from = c.column.coerceIn(0, columnWidths.size)
                val to = (c.column + c.columnSpan).coerceIn(from, columnWidths.size)
                return columnLefts[to] - columnLefts[from]
            }
            cells = table.cells.map { c ->
                val inner = (spanWidth(c) - textLeft(c) - inset(c.padding.right, c.borders.right)).coerceAtLeast(unit)
                c to stack(c.blocks, inner)
            }
            val rowCount = max(table.rows.size, (table.cells.maxOfOrNull { it.row + it.rowSpan } ?: 0))
            val rowHeights = FloatArray(rowCount) { table.rows.getOrNull(it)?.minHeight?.times(unit) ?: 0f }
            val exact = BooleanArray(rowCount) { table.rows.getOrNull(it)?.exactHeight == true }
            fun need(c: TableCell, content: StackBlock) = content.height + (c.padding.top + c.padding.bottom) * unit
            for ((c, content) in cells) {
                if (c.rowSpan == 1 && c.row < rowCount && !exact[c.row]) {
                    rowHeights[c.row] = max(rowHeights[c.row], need(c, content))
                }
            }
            // A merged cell taller than its rows makes its last row taller.
            for ((c, content) in cells) {
                if (c.rowSpan > 1) {
                    val last = (c.row + c.rowSpan - 1).coerceAtMost(rowCount - 1)
                    val have = (c.row..last).sumOf { rowHeights[it].toDouble() }.toFloat()
                    val lack = need(c, content) - have
                    if (lack > 0f) rowHeights[last] += lack
                }
            }
            if (table.bordersInRows) {
                for (r in 0 until rowCount) {
                    if (exact[r]) continue
                    rowHeights[r] += (cells.maxOfOrNull { (c, _) -> if (c.row == r) c.borders.top?.width ?: 0f else 0f } ?: 0f) * unit
                    if (r == rowCount - 1) {
                        rowHeights[r] += (cells.maxOfOrNull { (c, _) -> if (c.row + c.rowSpan == rowCount) c.borders.bottom?.width ?: 0f else 0f } ?: 0f) * unit
                    }
                }
            }
            rowTops = FloatArray(rowCount + 1).also { for (i in 0 until rowCount) it[i + 1] = it[i] + rowHeights[i] }
            height = rowTops[rowCount]
            val headingRows = table.rows.takeWhile { it.repeats }.size.coerceAtMost(rowCount - 1)
            repeatedTop = rowTops[headingRows.coerceAtLeast(0)].takeIf { headingRows > 0 } ?: 0f
            breaks = splitPoints(tight = false)
            // A page Word ended before a cell's first line ended at the top of its row.
            pageEnds = cells.flatMap { (c, content) ->
                content.pageEnds.map { if (it <= 0.5f) rect(c).top else contentTop(c, content) + it }
            }.distinct().sorted().toFloatArray()
        }

        /**
         * How far from the middle of its side line a cell's text stays: Word keeps the margin, or
         * half the line where that is wider (measured).
         */
        private fun inset(margin: Float, border: Border?): Float =
            (if (bordersInRows) max(margin, (border?.width ?: 0f) / 2) else margin) * unit

        /** Where a cell's text starts across it. */
        private fun textLeft(c: TableCell): Float = inset(c.padding.left, c.borders.left)

        /** Where a cell's content starts (after padding and vertical alignment). */
        private fun contentTop(c: TableCell, content: StackBlock): Float {
            val r = rect(c)
            val innerHeight = r.height() - (c.padding.top + c.padding.bottom) * unit
            val offset = when (c.verticalAlign) {
                VerticalAlign.Top -> 0f
                VerticalAlign.Center -> (innerHeight - content.height) / 2
                VerticalAlign.Bottom -> innerHeight - content.height
            }.coerceAtLeast(0f)
            return r.top + c.padding.top * unit + offset
        }

        /**
         * Where a page may end: between rows, and inside a row (as both editors split a tall row
         * across pages) wherever no cell has a line of text cut in half.
         */
        private fun splitPoints(tight: Boolean): FloatArray {
            // Rows repeated on every page are not left alone at the foot of one (Word).
            val headingsAlone = if (bordersInRows && !tight) repeatedTop + 0.5f else 0f
            fun lineEnds(content: StackBlock) = if (tight) content.tightBreaks else content.breaks
            val candidates = (rowTops.toList() + cells.flatMap { (c, content) ->
                val top = contentTop(c, content)
                lineEnds(content).map { top + it } + listOf(top, top + content.height)
            }).filter { it > headingsAlone && it < height }.distinct().sorted()
            return candidates.filter { y ->
                val covering = cells.filter { (c, _) -> rect(c).let { y > it.top && y < it.bottom } }
                val noLineCut = covering.all { (c, content) ->
                    val top = contentTop(c, content)
                    y <= top + 0.5f || y >= top + content.height - 0.5f ||
                        lineEnds(content).any { abs(top + it - y) < 0.5f }
                }
                // Splitting a row before any of its text would leave just an empty strip of it behind.
                val textAbove = covering.isEmpty() || covering.any { (c, content) -> content.height > 0f && y > contentTop(c, content) + 0.5f }
                // Nor, in Word, after all of it: a row whose last line fits but not the margin under it goes to the next page.
                val textBelow = !bordersInRows || covering.isEmpty() || covering.any { (c, content) -> y < contentTop(c, content) + content.height - 0.5f }
                val whole = !tight && covering.any { (c, _) -> c.rowSpan == 1 && keepWhole.getOrElse(c.row) { false } }
                noLineCut && textAbove && textBelow && !whole
            }.toFloatArray()
        }

        override val tightBreaks: FloatArray by lazy { splitPoints(tight = true) }

        /** Word keeps the cells' margin and line under the last line it leaves on a page. */
        override fun roomBelow(y: Float): Float = if (!bordersInRows) 0f else {
            cells.maxOfOrNull { (c, _) -> if (rect(c).let { y > it.top + 0.5f && y < it.bottom - 0.5f }) (c.padding.bottom + (c.borders.bottom?.width ?: 0f)) * unit else 0f } ?: 0f
        }

        private fun rect(c: TableCell): RectF {
            val from = c.column.coerceIn(0, columnWidths.size)
            val to = (c.column + c.columnSpan).coerceIn(from, columnWidths.size)
            val top = rowTops[c.row.coerceIn(0, rowTops.size - 1)]
            val bottom = rowTops[(c.row + c.rowSpan).coerceIn(0, rowTops.size - 1)]
            return RectF(columnLefts[from], top, columnLefts[to], bottom)
        }

        override fun draw(canvas: Canvas) {
            for ((c, _) in cells) {
                val fill = DocLook.pick(c.fill, c.darkFill)
                if (fill != 0) canvas.drawRect(rect(c), fillPaint.apply { color = fill })
            }
            // Long tables span many pages; only the cells on this one are drawn.
            val clip = canvas.clipBounds
            for ((c, content) in cells) {
                val r = rect(c)
                if (r.bottom < clip.top || r.top > clip.bottom) continue
                val innerTop = r.top + c.padding.top * unit
                val innerHeight = r.height() - (c.padding.top + c.padding.bottom) * unit
                val offset = when (c.verticalAlign) {
                    VerticalAlign.Top -> 0f
                    VerticalAlign.Center -> (innerHeight - content.height) / 2
                    VerticalAlign.Bottom -> innerHeight - content.height
                }.coerceAtLeast(0f)
                canvas.save()
                canvas.clipRect(r)
                canvas.translate(r.left + textLeft(c), innerTop + offset)
                content.draw(canvas)
                canvas.restore()
            }
            for ((c, _) in cells) {
                val r = rect(c)
                c.borders.left?.let { line(canvas, it, r.left, r.top, r.left, r.bottom) }
                c.borders.right?.let { line(canvas, it, r.right, r.top, r.right, r.bottom) }
                c.borders.top?.let { line(canvas, it, r.left, r.top, r.right, r.top) }
                c.borders.bottom?.let { line(canvas, it, r.left, r.bottom, r.right, r.bottom) }
            }
        }

        override fun collectText(sink: TextSink) {
            for ((c, content) in cells) content.collectText(sink.offset(rect(c).left + textLeft(c), contentTop(c, content)))
        }

        override fun find(query: String): List<Found> = cells.flatMap { (c, content) ->
            content.find(query).map { it.offset(rect(c).left + textLeft(c), contentTop(c, content)) }
        }

        override fun linkAt(x: Float, y: Float): String? {
            for ((c, content) in cells) {
                val r = rect(c)
                if (r.contains(x, y)) return content.linkAt(x - r.left - textLeft(c), y - r.top - c.padding.top * unit)
            }
            return null
        }
    }

    // ---- Boxes ----

    /** A [Box] [width] wide: background, borders, and its blocks inside the padding. */
    private inner class BoxBlock(private val box: Box, private val width: Float) : FlowBlock() {
        private val left = (box.padding.left + (box.borders.left?.width ?: 0f)) * unit
        private val top = (box.padding.top + (box.borders.top?.width ?: 0f)) * unit
        private val content = stack(box.blocks, (width - left - (box.padding.right + (box.borders.right?.width ?: 0f)) * unit).coerceAtLeast(unit))
        override val height = top + content.height + (box.padding.bottom + (box.borders.bottom?.width ?: 0f)) * unit
        override val breaks: FloatArray = (listOf(top) + content.breaks.map { top + it } + listOf(top + content.height))
            .filter { it > 0f && it < height }.distinct().toFloatArray()
        override val pageEnds: FloatArray = content.pageEnds.map { top + it }.toFloatArray()

        override fun draw(canvas: Canvas) {
            val fill = DocLook.pick(box.fill, box.darkFill)
            if (fill != 0) canvas.drawRect(0f, 0f, width, height, fillPaint.apply { color = fill })
            canvas.save()
            canvas.translate(left, top)
            content.draw(canvas)
            canvas.restore()
            box.borders.left?.let { line(canvas, it, 0f, 0f, 0f, height) }
            box.borders.right?.let { line(canvas, it, width, 0f, width, height) }
            box.borders.top?.let { line(canvas, it, 0f, 0f, width, 0f) }
            box.borders.bottom?.let { line(canvas, it, 0f, height, width, height) }
        }

        override fun collectText(sink: TextSink) = content.collectText(sink.offset(left, top))

        override fun find(query: String): List<Found> = content.find(query).map { it.offset(left, top) }

        override fun linkAt(x: Float, y: Float): String? = content.linkAt(x - left, y - top)
    }

    private fun line(canvas: Canvas, border: Border, x0: Float, y0: Float, x1: Float, y1: Float) {
        linePaint.color = DocLook.pick(border.color, border.darkColor)
        // Hairlines (0.1 mm) would vanish at normal zoom; keep every border visible.
        linePaint.strokeWidth = max(border.width * unit, 0.9f)
        canvas.drawLine(x0, y0, x1, y1, linePaint)
    }

    private val fillPaint = Paint()
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.SQUARE }
}

/** What Word leaves between two scripts after a letter of an unknown font, in ems. */
private const val DEFAULT_SCRIPT_GAP = 0.25f

/** More dots than a tab ever takes: a broken file's font size could ask for any number. */
private const val MAX_LEADERS = 2000

/** Marks a tab whose room, [width] flow units, is filled with [letter]s. */
private class LeaderSpan(val letter: Char, val width: Float)

/**
 * The lines around a paragraph ([ParagraphFrame]); [top] and [bottom]: those ends of the frame are
 * this paragraph's, not a neighbour's. [above]: the space up to that neighbour, for the side lines.
 */
private class FrameLines(private val frame: ParagraphFrame, private val unit: Float, private val top: Boolean, private val bottom: Boolean, private val above: Float) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun height(side: Pair<Border, Float>?) = side?.let { (it.first.width + it.second) * unit } ?: 0f

    /** The room the bottom line takes under the text. */
    val bottomHeight = if (bottom) height(frame.bottom) else 0f

    /** The top line, as a block of its own over the text's; null if there is none. */
    fun topBlock(width: Float): FlowBlock? = frame.top?.takeIf { top }?.let { side ->
        object : FlowBlock() {
            override val height = height(side)
            override fun draw(canvas: Canvas) {
                across(canvas, side.first, 0f, width)
                sides(canvas, 0f, height, width)
            }
        }
    }

    fun draw(canvas: Canvas, width: Float, height: Float) {
        frame.bottom?.takeIf { bottom }?.let { across(canvas, it.first, height - it.first.width * unit, width) }
        sides(canvas, if (top) 0f else -above, height, width)
    }

    private fun across(canvas: Canvas, border: Border, y: Float, width: Float) =
        rect(canvas, border, -reach(frame.left), y, width + reach(frame.right), y + border.width * unit)

    private fun sides(canvas: Canvas, from: Float, to: Float, width: Float) {
        frame.left?.let { rect(canvas, it.first, -reach(it), from, -reach(it) + it.first.width * unit, to) }
        frame.right?.let { rect(canvas, it.first, width + reach(it) - it.first.width * unit, from, width + reach(it), to) }
    }

    /** How far outside the text's edge the frame goes on a side. */
    private fun reach(side: Pair<Border, Float>?) = (FRAME_MARGIN * unit) + height(side)

    private fun rect(canvas: Canvas, border: Border, left: Float, top: Float, right: Float, bottom: Float) {
        paint.color = DocLook.pick(border.color, border.darkColor)
        // As thin as other borders get ([OfficeLayout]'s), so that it stays visible.
        val least = 0.9f
        canvas.drawRect(left, top, max(right, left + least), max(bottom, top + least), paint)
    }
}

/** What Word leaves between a paragraph's text and its side borders besides the space they ask for, in points (measured). */
private const val FRAME_MARGIN = 1.5f

/** A paragraph; [trailingSpace] is the line spacing under its last line (Hangul puts it below the text). */
private class ParagraphBlock(
    layout: StaticLayout,
    val trailingSpace: Float,
    private val floating: List<FloatingPicture> = emptyList(),
    private val frame: FrameLines? = null,
    private val width: Float = 0f,
    private val keepsPairs: Boolean = false,
    private val keepsLines: Boolean = false,
) : TextBlock(layout) {
    override fun draw(canvas: Canvas) {
        for (f in floating) if (f.behind) f.picture.drawIn(canvas, f.rect)
        super.draw(canvas)
        drawLeaders(canvas)
        frame?.draw(canvas, width, height)
        for (f in floating) if (!f.behind) f.picture.drawIn(canvas, f.rect)
    }

    /** Fills tabs that ask for it, from the right as Word does, so that the dots of all lines stand under each other. */
    private fun drawLeaders(canvas: Canvas) {
        val text = layout.text as? Spanned ?: return
        for (leader in text.getSpans(0, text.length, LeaderSpan::class.java)) {
            val at = text.getSpanStart(leader)
            val paint = TextPaint(layout.paint)
            val style = text.getSpans(at, at + 1, RunStyleSpan::class.java).firstOrNull()
            style?.updateDrawState(paint)
            text.getSpans(at, at + 1, ForegroundColorSpan::class.java).firstOrNull()?.updateDrawState(paint)
            paint.letterSpacing = 0f
            val letter = leader.letter.toString()
            // (measureText rounds up.)
            val natural = paint.getRunAdvance(letter, 0, 1, 0, 1, false, 1)
            // As close as they stand in the Word font.
            val step = style?.line?.advance(leader.letter, style.style.bold)?.let { it * style.size } ?: natural
            paint.letterSpacing = (step - natural) / (paint.textSize * paint.textScaleX)
            val count = if (step > 0f) (leader.width / step).toInt().coerceAtMost(MAX_LEADERS) - 1 else 0
            if (count <= 0) continue
            val line = layout.getLineForOffset(at)
            val end = layout.getPrimaryHorizontal(at) + leader.width
            canvas.drawText(letter.repeat(count), end - count * step, layout.getLineBaseline(line).toFloat(), paint)
        }
    }

    private val lines = (layout.text as? Spanned)?.getSpans(0, layout.text.length, LineHeightRule::class.java)?.firstOrNull()

    /** The space line spacing leaves under a page's last line doesn't have to fit on it (measured in Word). */
    override fun roomBelow(y: Float): Float {
        if (lines == null || frame != null && y > layout.height - 0.5f) return 0f
        val line = (0 until layout.lineCount).minByOrNull { abs(layout.getLineBottom(it) - y) } ?: return 0f
        return -(lines.spaceUnder[layout.getLineBottom(line)] ?: 0f)
    }

    override val overhang: Float get() = lines?.spaceUnder?.values?.maxOrNull() ?: 0f

    /** The height before rounding the lines to whole units, which would add up over a page. */
    override val height: Float = (frame?.bottomHeight ?: 0f) + layout.height + (lines?.unrounded(layout.height) ?: 0f)

    /** Between the lines, before rounding: a line that misses the page's end by a hair goes to the next, as in Word. */
    override val tightBreaks: FloatArray =
        FloatArray((layout.lineCount - 1).coerceAtLeast(0)) { i -> layout.getLineTop(i + 1).let { lines?.exactBottoms?.get(it) ?: it.toFloat() } }

    override val breaks: FloatArray = when {
        keepsLines -> FloatArray(0)
        keepsPairs -> tightBreaks.drop(1).dropLast(1).toFloatArray()
        else -> tightBreaks
    }

    override val pageEnds: FloatArray = (layout.text as? Spanned)?.let { t ->
        t.getSpans(0, t.length, PageEndsSpan::class.java).firstOrNull()?.offsets?.map { layout.getLineTop(layout.getLineForOffset(it)).toFloat() }
    }?.distinct()?.toFloatArray() ?: FloatArray(0)
}

/** A paragraph's pictures that float over the text ([Floating]). */
private class FloatsSpan(val pictures: List<Run.Picture>)

/** A floating picture placed at [rect] in its paragraph's block, under the text when [behind]. */
private class FloatingPicture(val picture: PictureSpan, val rect: RectF, val behind: Boolean)

/** Text offsets of a paragraph where Word last ended a page ([Run.PageEnd]). */
private class PageEndsSpan(val offsets: IntArray)

/** Size, weight, slant, typeface, width and spacing of one run, in flow units. */
class RunStyleSpan internal constructor(
    val style: TextStyle,
    private val unit: Float,
    /** Extra letter spacing (ems) to take a Word font's width. */
    private val fit: Float = 0f,
    /** The Word font whose line height the text takes ([LineSpacing.Single]). */
    internal val line: OfficeFont? = null,
) : MetricAffectingSpan() {
    /** Made this much wider ([OfficeLayout]: for a layout as much wider than its lines should be). */
    var stretch = 1f

    val size get() = style.size * unit

    /** The letter spacing it is drawn with, in flow units. */
    val spacing get() = (style.letterSpacing + fit) * size

    override fun updateMeasureState(paint: TextPaint) = apply(paint)
    override fun updateDrawState(paint: TextPaint) = apply(paint)

    private fun apply(paint: TextPaint) {
        val family = when (style.font) {
            FontKind.Serif -> Typeface.SERIF
            FontKind.Mono -> Typeface.MONOSPACE
            FontKind.Sans -> Typeface.SANS_SERIF
        }
        val styleBits = (if (style.bold) Typeface.BOLD else 0) or (if (style.italic) Typeface.ITALIC else 0)
        paint.typeface = Typeface.create(family, styleBits)
        val small = style.superscript || style.subscript
        paint.textSize = size * if (small) SMALL_SCRIPT else 1f
        if (style.superscript) paint.baselineShift -= (size * 0.35f).roundToInt()
        if (style.subscript) paint.baselineShift += (size * 0.15f).roundToInt()
        paint.textScaleX = style.scaleX * stretch
        paint.letterSpacing = style.letterSpacing + fit
    }
}

/**
 * Line pitch as the document asks: a multiple of the line's largest text size, or a fixed height.
 * Lines holding a picture keep their natural height so the picture fits.
 */
private class LineHeightRule(
    private val spacing: LineSpacing,
    private val unit: Float,
    private val hasObjects: Boolean,
    /** The paragraph mark's style, for a line with no text. */
    private val mark: RunStyleSpan? = null,
    /** The page's line grid ([Paragraph.lineGrid]) in flow units, or 0. */
    private val grid: Float = 0f,
) : LineHeightSpan {
    /** Where the last line ends before rounding. */
    private var exactBottom = Float.NaN

    /** Where the lines end before rounding, by the rounded place. */
    val exactBottoms = HashMap<Int, Float>()

    /** How much of the line ending at a place is space under its letters, by the rounded place. */
    val spaceUnder = HashMap<Int, Float>()

    /** What the lines lost or gained to rounding, given the laid-out [height]; 0 unless known. */
    fun unrounded(height: Int): Float = (exactBottom - height).takeIf { abs(it) < 1f } ?: 0f

    override fun chooseHeight(text: CharSequence, start: Int, end: Int, spanstartv: Int, lineHeight: Int, fm: Paint.FontMetricsInt) {
        if (hasObjects && text is Spanned && text.getSpans(start, end, ReplacementSpan::class.java).isNotEmpty()) return
        val spans = (text as? Spanned)?.getSpans(start, end, RunStyleSpan::class.java)?.takeIf { it.isNotEmpty() }
            ?: mark?.let { arrayOf(it) } ?: return
        val size = spans.maxOf { it.size }
        val natural = fm.descent - fm.ascent
        // Single: as tall as the tallest font makes the line, its baseline below the highest ascent.
        val ascent = if (spacing is LineSpacing.Single) spans.maxOf { it.size * (it.line?.ascent ?: UNKNOWN_ASCENT) / 1000f } else 0f
        val single = if (spacing is LineSpacing.Single) ascent + spans.maxOf { it.size * (it.line?.descent ?: UNKNOWN_DESCENT) / 1000f } else 0f
        val target = when (spacing) {
            is LineSpacing.Multiple -> spacing.factor * size
            is LineSpacing.AtLeast -> max(spacing.points * unit, natural.toFloat())
            is LineSpacing.Exactly -> spacing.points * unit
            // On a grid, as many of its lines as the letters need; the factor counts from one (measured).
            is LineSpacing.Single -> if (grid > 0f) max(spacing.factor * grid, ceil(single / grid - GRID_SLACK) * grid) else spacing.factor * single + LINE_EXTRA * unit
        }
        val pitch = if (spacing is LineSpacing.Single || spacing is LineSpacing.Multiple) {
            // Rounded where the lines end, not each line: the error doesn't add up line by line.
            if (exactBottom.isNaN() || abs(exactBottom - lineHeight) >= 1f) exactBottom = lineHeight.toFloat()
            exactBottom += target
            exactBottoms[exactBottom.roundToInt()] = exactBottom
            // On a grid the letters are in the middle.
            if (spacing is LineSpacing.Single) spaceUnder[exactBottom.roundToInt()] = ((target - single) / if (grid > 0f) 2 else 1).coerceAtLeast(0f)
            (exactBottom.roundToInt() - lineHeight).coerceAtLeast(1)
        } else {
            target.roundToInt().coerceAtLeast(1)
        }
        // The text sits at the top of the line, the extra space below it.
        val baseline = when (spacing) {
            is LineSpacing.Multiple -> (spacing.baseline * size).roundToInt()
            // On a grid, in the middle of the lines it takes.
            is LineSpacing.Single -> (ascent + if (grid > 0f) (target - single) / 2 else 0f).roundToInt()
            else -> (pitch - size * 0.25f).roundToInt()
        }
        fm.ascent = -baseline.coerceIn(1, pitch)
        fm.descent = pitch + fm.ascent
        fm.top = fm.ascent
        fm.bottom = fm.descent
    }
}

/** A single line of a font the table doesn't know, in thousandths of an em: 1.2, as most Latin fonts. */
private const val UNKNOWN_ASCENT = 864
private const val UNKNOWN_DESCENT = 336

/** How much more than its font's height Word gives each line, in points (measured: 0.005 to 0.01). */
private const val LINE_EXTRA = 0.01f

/** Part of the line grid a line may be too tall by: only what rounding the font's numbers adds. */
private const val GRID_SLACK = 0.0005f

/**
 * An embedded picture, decoded no larger than it is drawn at a 3× zoom. Decoded when drawn and
 * kept in a cache shared by all documents, so a book with hundreds of pictures holds only the
 * ones being shown.
 */
private class PictureSpan(
    private val bytes: ByteArray?,
    private val width: Float,
    private val height: Float,
    private val dark: ByteArray? = null,
) : ReplacementSpan() {
    /** The two looks' pictures are cached apart. */
    private val darkKey = Any()

    private fun bitmap(): Bitmap? {
        val useDark = dark != null && DocLook.isDark
        val data = (if (useDark) dark else bytes)?.takeIf { FileFormats.isImage(it) || SvgPictures.isSvg(it) } ?: return null
        val key: Any = if (useDark) darkKey else this
        cache.get(key)?.let { return it }
        return try {
            val size = Pictures.size(data) ?: return null
            var sample = 1
            while (size.width / (sample * 2) >= width * 3 ||
                size.width.toLong() * size.height / (sample.toLong() * sample) > MAX_PIXELS) sample *= 2
            Pictures.decode(data, size, sample)?.also { cache.put(key, it) }
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }

    private companion object {
        const val MAX_PIXELS = 8_000_000L
        val cache = object : android.util.LruCache<Any, Bitmap>(48 * 1024 * 1024) {
            override fun sizeOf(key: Any, value: Bitmap) = value.byteCount
        }
    }

    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
        fm?.apply {
            ascent = -height.roundToInt()
            descent = 0
            top = ascent
            bottom = 0
        }
        return width.roundToInt()
    }

    override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) =
        drawIn(canvas, RectF(x, y - height, x + width, y.toFloat()))

    fun drawIn(canvas: Canvas, dst: RectF) {
        val b = bitmap()
        if (b != null) canvas.drawBitmap(b, null, dst, Paint(Paint.FILTER_BITMAP_FLAG))
        else EmptyBoxSpan.drawBox(canvas, dst)
    }
}

/** A bullet or number drawn in the hanging indent, so the text after it starts at the indent. */
private class LabelSpan(private val label: Run.Text, unit: Float, private val hanging: Float) : ReplacementSpan() {
    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).also {
        RunStyleSpan(label.style, unit).updateDrawState(it)
        it.color = label.style.color
    }

    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int =
        max(hanging, this.paint.measureText(label.text) + this.paint.textSize * 0.3f).roundToInt()

    override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        this.paint.color = DocLook.pick(label.style.color, label.style.darkColor)
        // Bullet dots and squares as shapes: the system font's are much smaller than Office fonts' ones.
        val shape = SHAPES[label.text]
        if (shape == null) {
            canvas.drawText(label.text, x, y.toFloat(), this.paint)
            return
        }
        val size = this.paint.textSize
        val (round, extent) = shape
        val half = size * extent / 2
        val cx = x + half + size * 0.05f
        val cy = y - size * 0.33f
        if (round) canvas.drawCircle(cx, cy, half, this.paint) else canvas.drawRect(cx - half, cy - half, cx + half, cy + half, this.paint)
    }

    private companion object {
        /** Bullet characters drawn as shapes: round or square, and size in ems. */
        val SHAPES = mapOf("•" to (true to 0.36f), "●" to (true to 0.6f), "▪" to (false to 0.34f), "■" to (false to 0.55f))
    }
}

/** Where something we can't draw sits: an empty dashed box of its size (기획서 5.7). */
internal class EmptyBoxSpan(private val width: Float, private val height: Float) : ReplacementSpan() {
    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
        fm?.apply {
            ascent = -height.roundToInt()
            descent = 0
            top = ascent
            bottom = 0
        }
        return width.roundToInt()
    }

    override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) =
        drawBox(canvas, RectF(x, y - height, x + width, y.toFloat()))

    companion object {
        private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0xFFB0B0B0.toInt()
            strokeWidth = 2f
            pathEffect = DashPathEffect(floatArrayOf(8f, 6f), 0f)
        }

        fun drawBox(canvas: Canvas, r: RectF) {
            canvas.drawRect(r, Paint().apply { color = 0xFFF4F4F4.toInt() })
            canvas.drawRect(r, boxPaint)
        }
    }
}
