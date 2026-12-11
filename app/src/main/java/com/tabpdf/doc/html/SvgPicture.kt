package com.tabpdf.doc.html

import android.util.Base64
import com.tabpdf.doc.FileFormats
import com.tabpdf.doc.SvgPictures
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

/**
 * An SVG drawn inside an HTML page (charts, diagrams) as a picture of its own ([SvgPictures]): its
 * elements with the page's CSS for them put in as `style` (classes, `var()`, the usual or dark
 * look), so the picture needs nothing from the page. Only SVG drawing elements are kept, links only
 * to places inside the picture and pictures only as `data:` images; scripts, `foreignObject` and
 * anything from outside are left out. Null if it is too large.
 */
internal class SvgPicture private constructor(
    private val resolver: StyleResolver,
    private val dark: Boolean,
) {
    private val out = StringBuilder()
    private var elements = 0

    private class TooLarge : Exception()

    companion object {
        /**
         * [svg] as a picture of [width] × [height] pixels (its size on the page, in CSS pixels, times
         * the detail it is drawn with). [style] is the SVG element's computed style: its colour,
         * custom properties and background.
         */
        fun build(svg: Element, style: Style, resolver: StyleResolver, dark: Boolean, width: Int, height: Int, viewBox: String): ByteArray? =
            try {
                SvgPicture(resolver, dark).root(svg, style, width, height, viewBox)
            } catch (_: TooLarge) {
                null
            }

        private const val MAX_ELEMENTS = 20_000
        private const val MAX_CHARS = 16 * 1024 * 1024
        private const val MAX_DEPTH = 64

        /** SVG elements kept, by their lower-case name (HTML parsing lowers them). */
        private val TAGS = listOf(
            "svg", "g", "defs", "symbol", "use", "path", "rect", "circle", "ellipse", "line", "polyline", "polygon",
            "text", "tspan", "textPath", "image", "marker", "linearGradient", "radialGradient", "stop", "clipPath",
            "mask", "pattern", "switch",
        ).associateBy { it.lowercase() } + mapOf("a" to "g")

        /** Attributes whose SVG names have capitals. */
        private val ATTRIBUTES = listOf(
            "viewBox", "preserveAspectRatio", "refX", "refY", "markerWidth", "markerHeight", "markerUnits",
            "gradientUnits", "gradientTransform", "patternUnits", "patternContentUnits", "patternTransform",
            "spreadMethod", "startOffset", "textLength", "lengthAdjust", "clipPathUnits", "maskUnits",
            "maskContentUnits", "pathLength",
        ).associateBy { it.lowercase() }

        /** CSS properties that mean something to SVG drawing. */
        private val PROPERTIES = setOf(
            "fill", "fill-opacity", "fill-rule", "stroke", "stroke-width", "stroke-opacity", "stroke-dasharray",
            "stroke-dashoffset", "stroke-linecap", "stroke-linejoin", "stroke-miterlimit", "opacity", "font",
            "font-size", "font-weight", "font-style", "font-family", "text-anchor", "text-decoration",
            "letter-spacing", "word-spacing", "display", "visibility", "marker", "marker-start", "marker-mid",
            "marker-end", "stop-color", "stop-opacity", "clip-path", "clip-rule", "mask", "color", "overflow",
            "vector-effect",
        )
        private val COLOR_PROPERTIES = setOf("fill", "stroke", "stop-color", "color")

        private val DATA_IMAGE = Regex("""^data:image/(png|jpeg|jpg|gif|webp);base64,""", RegexOption.IGNORE_CASE)

        private fun escape(text: String, out: StringBuilder) {
            for (c in text) when (c) {
                '&' -> out.append("&amp;")
                '<' -> out.append("&lt;")
                '>' -> out.append("&gt;")
                '"' -> out.append("&quot;")
                else -> if (c >= ' ' || c == '\n' || c == '\t') out.append(c)
            }
        }
    }

    private fun root(svg: Element, style: Style, width: Int, height: Int, viewBox: String): ByteArray {
        val vars = if (dark) style.darkVars else style.vars
        val color = if (dark) style.darkColor else style.color
        val (own, props) = resolver.svgDeclarations(svg, vars, dark)
        out.append(SvgPictures.START).append(" width=\"").append(width).append("\" height=\"").append(height).append('"')
        out.append(" viewBox=\"")
        escape(viewBox, out)
        out.append('"')
        attributes(svg, own, skip = setOf("width", "height", "viewbox", "x", "y"))
        out.append(" style=\"")
        // What the page around it gives: text colour (for currentColor), size and a plain font.
        out.append("color:").append(rgba(color)).append(";font-size:").append(style.fontSize).append("px;font-family:sans-serif;")
        styleOf(props, color)
        out.append("\">")
        val background = if (dark) style.darkBackground else style.background
        if (background != 0) out.append("<rect x=\"0\" y=\"0\" width=\"100%\" height=\"100%\" style=\"fill:").append(rgba(background)).append("\"/>")
        children(svg, own, color, 1)
        out.append("</svg>")
        return out.toString().toByteArray(Charsets.UTF_8)
    }

    private fun children(e: Element, vars: Map<String, String>, color: Int, depth: Int) {
        for (node in e.childNodes()) {
            when (node) {
                is TextNode -> escape(node.wholeText, out)
                is Element -> element(node, vars, color, depth)
            }
            if (out.length > MAX_CHARS) throw TooLarge()
        }
    }

    private fun element(e: Element, parentVars: Map<String, String>, parentColor: Int, depth: Int) {
        val tag = TAGS[e.normalName()] ?: return
        if (depth > MAX_DEPTH || ++elements > MAX_ELEMENTS) throw TooLarge()
        val (vars, props) = resolver.svgDeclarations(e, parentVars, dark)
        val color = props["color"]?.let { CssValues.color(it, parentColor) } ?: parentColor
        if (tag == "image" && imageData(e) == null) return
        out.append('<').append(tag)
        attributes(e, vars, skip = emptySet())
        if (tag == "image") {
            out.append(" xlink:href=\"")
            escape(imageData(e)!!, out)
            out.append('"')
        }
        if (props.keys.any { it in PROPERTIES }) {
            out.append(" style=\"")
            styleOf(props, color)
            out.append('"')
        }
        out.append('>')
        children(e, vars, color, depth + 1)
        out.append("</").append(tag).append('>')
    }

    /** A picture inside the SVG, kept only as a `data:` image of a format the app shows. */
    private fun imageData(e: Element): String? {
        val href = e.attr("href").ifBlank { e.attr("xlink:href") }.trim()
        if (!DATA_IMAGE.containsMatchIn(href)) return null
        val bytes = try {
            Base64.decode(href.substringAfter(";base64,").take(FileFormats.HEAD_SIZE * 2), Base64.DEFAULT)
        } catch (_: IllegalArgumentException) {
            return null
        }
        return href.takeIf { FileFormats.isImage(bytes) }
    }

    private fun attributes(e: Element, vars: Map<String, String>, skip: Set<String>) {
        for (a in e.attributes()) {
            val key = a.key.lowercase()
            if (key in skip || key == "style" || key == "class" || key.startsWith("on") || key.startsWith("xmlns")) continue
            if (key == "href" || key == "xlink:href") {
                // Only places inside the picture (markers, gradients, `use`); images are written apart.
                if (e.normalName() == "image" || !a.value.trim().startsWith("#")) continue
                out.append(" xlink:href=\"")
                escape(a.value.trim(), out)
                out.append('"')
                continue
            }
            if (!key.all { it.isLetterOrDigit() || it == '-' || it == ':' || it == '_' }) continue
            var value = resolver.substitute(a.value, vars)
            if (key in COLOR_PROPERTIES) value = colorValue(value, 0xFF000000.toInt())
            // AndroidSVG reads SVG 1.1 and gives up on the whole picture over a value it doesn't
            // know: SVG 2's `auto-start-reverse` (arrowheads at line ends) is drawn as `auto`.
            if (key == "orient" && value.trim().toFloatOrNull() == null) value = "auto"
            out.append(' ').append(ATTRIBUTES[key] ?: key).append("=\"")
            escape(value, out)
            out.append('"')
        }
    }

    private fun styleOf(props: Map<String, String>, color: Int) {
        for ((property, raw) in props) {
            if (property !in PROPERTIES) continue
            val value = if (property in COLOR_PROPERTIES) colorValue(raw, color) else raw.trim()
            if (value.isEmpty() || value.contains('"') || value.contains(';')) continue
            out.append(property).append(':')
            escape(value, out)
            out.append(';')
        }
    }

    /** A colour as AndroidSVG reads it: `rgba()` for any CSS colour this viewer reads (`transparent`, `color-mix()`). */
    private fun colorValue(value: String, current: Int): String {
        val v = value.trim()
        val lower = v.lowercase()
        if (lower == "none" || lower == "currentcolor" || lower.startsWith("url(") || lower == "inherit") return v
        return CssValues.color(v, current)?.let(::rgba) ?: v
    }

    private fun rgba(color: Int): String {
        val a = (color ushr 24) / 255f
        return "rgba(${(color shr 16) and 0xFF},${(color shr 8) and 0xFF},${color and 0xFF},${"%.3f".format(java.util.Locale.ROOT, a)})"
    }
}
