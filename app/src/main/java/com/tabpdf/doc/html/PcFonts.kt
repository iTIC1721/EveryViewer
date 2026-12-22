package com.tabpdf.doc.html

import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.text.TextRunShaper
import android.os.Build
import android.text.TextPaint
import androidx.annotation.RequiresApi
import com.tabpdf.doc.office.OfficeFont
import com.tabpdf.doc.office.OfficeFonts
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.util.Locale

/**
 * Windows' fonts for HTML pages that ask for them by name (기획서 5.7). The device has none of
 * them, and its own are narrower or wider, so lines would break elsewhere than on a PC. Each is
 * given to the page under its PC name as the device's font scaled to the PC font's widths and line
 * height (`size-adjust` and the like), apart for small and capital letters, digits, spaces, marks
 * and Hangul. No font file is added to the app. A WebView before 92 can't scale them and goes on
 * as before.
 */
internal object PcFonts {
    private enum class Kind(val family: String, val latin: String, val hangul: String) {
        Sans("sans-serif", "Roboto", "Noto Sans CJK KR"),
        Serif("serif", "Noto Serif", "Noto Serif CJK KR"),
        Mono("monospace", "Droid Sans Mono", "Noto Sans CJK KR"),
    }

    /**
     * A PC font: its [names] in pages, the name its letters' widths are kept under ([OfficeFonts]),
     * and a line's height as browsers on Windows make it, in thousandths of an em.
     */
    private class PcFont(val names: List<String>, val widths: String, val kind: Kind, val ascent: Int, val descent: Int, val gap: Int = 0)

    private val FONTS = listOf(
        PcFont(listOf("맑은 고딕", "Malgun Gothic"), "malgun gothic", Kind.Sans, 1088, 242),
        PcFont(listOf("굴림", "Gulim"), "gulim", Kind.Sans, 858, 142, 148),
        PcFont(listOf("돋움", "Dotum"), "dotum", Kind.Sans, 858, 142, 148),
        PcFont(listOf("바탕", "Batang"), "batang", Kind.Serif, 858, 142, 148),
        PcFont(listOf("궁서", "Gungsuh"), "gungsuh", Kind.Serif, 858, 142, 148),
        PcFont(listOf("Segoe UI"), "segoe ui", Kind.Sans, 1079, 251),
        // Windows shows Arial for Helvetica.
        PcFont(listOf("Arial", "Helvetica"), "arial", Kind.Sans, 905, 212, 33),
        PcFont(listOf("Verdana"), "verdana", Kind.Sans, 1005, 210),
        PcFont(listOf("Tahoma"), "tahoma", Kind.Sans, 1000, 207),
        PcFont(listOf("Trebuchet MS"), "trebuchet ms", Kind.Sans, 939, 222),
        PcFont(listOf("Calibri"), "calibri", Kind.Sans, 750, 250, 221),
        PcFont(listOf("Georgia"), "georgia", Kind.Serif, 917, 219),
        PcFont(listOf("Times New Roman", "Times"), "times new roman", Kind.Serif, 891, 216, 42),
        PcFont(listOf("Cambria"), "cambria", Kind.Serif, 950, 222),
        PcFont(listOf("Consolas"), "consolas", Kind.Mono, 743, 257, 171),
        PcFont(listOf("Courier New", "Courier"), "courier new", Kind.Mono, 833, 300),
    )

    /** Letters scaled together, and how often each comes in text (letters of one group differ a little from the PC's). */
    private class Group(val range: String, val letters: String, val weights: IntArray? = null)

    private val GROUPS = listOf(
        // Marks first: of the faces that have a letter, the one added last is used.
        Group("U+21-7E", ".,()-:;'\"/!?", intArrayOf(10, 10, 3, 3, 3, 2, 1, 2, 3, 1, 1, 1)),
        Group("U+61-7A", "etaoinshrdlucmwfgypbvk", intArrayOf(120, 90, 80, 75, 70, 70, 63, 60, 60, 42, 40, 28, 28, 24, 23, 22, 20, 20, 19, 15, 10, 8)),
        Group("U+41-5A", "ABCDEFGHIJKLMNOPQRSTUVWXYZ"),
        Group("U+30-39", "0123456789"),
        Group("U+20,U+A0", " "),
        Group("U+1100-11FF,U+3130-318F,U+AC00-D7A3", "가"),
    )

    /**
     * The script that gives a page these fonts, run before its own; empty if [html] (the start of
     * the page, where its style sheet is) names none of them, or brings its own by that name.
     */
    fun script(html: String): String {
        val own = OWN_FACE.findAll(html).joinToString("\n") { it.value }
        val faces = JSONArray()
        for (font in FONTS) {
            val names = font.names.filter { html.contains(it, ignoreCase = true) && !own.contains(it, ignoreCase = true) }
            if (names.isEmpty()) continue
            val widths = OfficeFonts.find(font.widths) ?: continue
            val groups = GROUPS.filter { it.letters != "가" || widths.hangul > 0 }
            // Bold letters come from the device's bold font where there is one for every group: a page
            // takes all of a word's letters from one weight. Else it thickens the regular ones itself.
            val weights = if (groups.all { hasBold(font.kind, it.letters == "가") }) listOf(false, true) else listOf(false)
            for (bold in weights) for (group in groups) {
                val face = face(font, widths, group, bold, alone = weights.size == 1) ?: continue
                for (name in names) faces.put(JSONArray(listOf(name, face.first, face.second)))
            }
        }
        if (faces.length() == 0) return ""
        return """
            (() => {
              if (!('sizeAdjust' in FontFace.prototype)) return;
              for (const [name, source, how] of $faces) {
                try { document.fonts.add(new FontFace(name, source, how)); } catch (e) {}
              }
            })();
        """.trimIndent()
    }

    private val OWN_FACE = Regex("""@font-face\s*\{[^}]*\}""", RegexOption.IGNORE_CASE)

    /** The source and descriptors of [font]'s [group], or null where the font has no such letters. */
    private fun face(font: PcFont, widths: OfficeFont, group: Group, bold: Boolean, alone: Boolean): Pair<String, JSONObject>? {
        val device = device(font.kind, hangul = group.letters == "가", bold) ?: return null
        var pc = 0f
        var here = 0f
        for ((i, c) in group.letters.withIndex()) {
            val weight = group.weights?.get(i) ?: 1
            pc += weight * (widths.advance(c, bold) ?: return null)
            here += weight * device.advance(c)
        }
        if (pc <= 0f || here <= 0f) return null
        val scale = pc / here
        if (scale !in 0.5f..2f) return null
        // Line heights are scaled along with the letters: taken back here.
        fun percent(thousandths: Int) = String.format(Locale.ROOT, "%.2f%%", thousandths / 10f / scale)
        val how = JSONObject()
            .put("weight", if (alone) "400" else if (bold) "600 900" else "100 500")
            .put("unicodeRange", group.range)
            .put("sizeAdjust", String.format(Locale.ROOT, "%.2f%%", scale * 100))
            .put("ascentOverride", percent(font.ascent))
            .put("descentOverride", percent(font.descent))
            .put("lineGapOverride", percent(font.gap))
        return device.names.joinToString(",") { "local(\"$it\")" } to how
    }

    // ---- The device's fonts ----

    /** The font the device draws a script in: the [names] a page can load it by, and its letters' widths. */
    private class DeviceFont(val names: List<String>, private val paint: TextPaint) {
        fun advance(c: Char): Float = paint.getRunAdvance(charArrayOf(c), 0, 1, 0, 1, false, 1) / paint.textSize
    }

    private val devices = HashMap<Triple<Kind, Boolean, Boolean>, DeviceFont?>()

    /** Whether the device has a bold font file of its own for these letters (known from Android 12 on). */
    private fun hasBold(kind: Kind, hangul: Boolean): Boolean {
        val bold = device(kind, hangul, bold = true)?.names ?: return false
        return bold != device(kind, hangul, bold = false)?.names
    }

    @Synchronized
    private fun device(kind: Kind, hangul: Boolean, bold: Boolean): DeviceFont? = devices.getOrPut(Triple(kind, hangul, bold)) {
        val paint = TextPaint().apply {
            textSize = 1000f
            typeface = Typeface.create(kind.family, if (bold) Typeface.BOLD else Typeface.NORMAL)
            textLocale = Locale.KOREAN
        }
        val letter = if (hangul) "가" else "a"
        val names = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { names(TextRunShaper.shapeTextRun(letter, 0, 1, 0, 1, 0f, 0f, false, paint).getFont(0)) }.getOrDefault(emptyList())
        } else {
            listOf(if (hangul) kind.hangul else kind.latin)
        }
        if (names.isEmpty()) null else DeviceFont(names, paint)
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun names(font: Font): List<String> = font.file?.let { FontNames.of(it, font.ttcIndex) }.orEmpty()
}

/** The full and PostScript names in a font file, those CSS's `local()` finds fonts by. */
internal object FontNames {
    fun of(file: File, index: Int): List<String> = RandomAccessFile(file, "r").use { f ->
        var start = 0L
        if (f.readInt() == TTC) {
            f.seek(12L + 4 * index)
            start = f.readInt().toLong() and 0xFFFFFFFFL
        }
        f.seek(start + 4)
        val tables = f.readUnsignedShort()
        var names = -1L
        for (i in 0 until tables) {
            f.seek(start + 12 + 16L * i)
            if (f.readInt() == NAME) {
                f.readInt()
                names = f.readInt().toLong() and 0xFFFFFFFFL
            }
        }
        if (names < 0) return emptyList()
        f.seek(names + 2)
        val count = f.readUnsignedShort()
        val strings = names + f.readUnsignedShort()
        val found = LinkedHashSet<String>()
        for (i in 0 until count) {
            f.seek(names + 6 + 12L * i)
            val platform = f.readUnsignedShort()
            f.readUnsignedShort()
            val language = f.readUnsignedShort()
            val id = f.readUnsignedShort()
            val length = f.readUnsignedShort()
            val offset = f.readUnsignedShort()
            // Windows' English names, in UTF-16.
            if (platform != 3 || language != 0x409 || (id != FULL_NAME && id != POSTSCRIPT_NAME)) continue
            f.seek(strings + offset)
            found += String(ByteArray(length).also(f::readFully), Charsets.UTF_16BE)
        }
        found.filter { name -> name.isNotEmpty() && name.none { it == '"' || it == '\\' } }
    }

    private const val TTC = 0x74746366 // "ttcf"
    private const val NAME = 0x6E616D65 // "name"
    private const val FULL_NAME = 4
    private const val POSTSCRIPT_NAME = 6
}
