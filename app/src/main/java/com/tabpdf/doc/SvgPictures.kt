package com.tabpdf.doc

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.util.Size
import com.caverock.androidsvg.SVG

/**
 * SVG pictures the app made itself from an SVG drawn inside an HTML page ([com.tabpdf.doc.html.SvgPicture]):
 * the page's CSS already put in, nothing outside the picture referred to. Decoded like other
 * pictures ([Pictures]), in the isolated render process, with AndroidSVG.
 */
object SvgPictures {
    /** How such a picture starts, followed by its `width` and `height` in pixels. */
    const val START = "<svg xmlns=\"http://www.w3.org/2000/svg\" xmlns:xlink=\"http://www.w3.org/1999/xlink\""
    private val startBytes = START.toByteArray(Charsets.US_ASCII)
    private val sizeAttributes = Regex("""^ width="(\d+)" height="(\d+)"""")

    fun isSvg(head: ByteArray): Boolean =
        head.size > startBytes.size && (startBytes.indices).all { head[it] == startBytes[it] }

    /** The size the picture says it is, read from its start. */
    fun size(bytes: ByteArray): Size? {
        if (!isSvg(bytes)) return null
        val after = String(bytes, startBytes.size, minOf(64, bytes.size - startBytes.size), Charsets.US_ASCII)
        val m = sizeAttributes.find(after) ?: return null
        val w = m.groupValues[1].toIntOrNull() ?: return null
        val h = m.groupValues[2].toIntOrNull() ?: return null
        return if (w > 0 && h > 0) Size(w, h) else null
    }

    /** The picture drawn at 1/[sample] of its [size]; null if it can't be. */
    fun render(bytes: ByteArray, sample: Int): Bitmap? {
        val size = size(bytes) ?: return null
        val width = (size.width / sample.coerceAtLeast(1)).coerceAtLeast(1)
        val height = (size.height / sample.coerceAtLeast(1)).coerceAtLeast(1)
        if (width.toLong() * height > MAX_PIXELS) return null
        val svg = try {
            SVG.getFromString(String(bytes, Charsets.UTF_8))
        } catch (_: Exception) {
            return null
        }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        return try {
            svg.renderToCanvas(Canvas(bitmap), RectF(0f, 0f, width.toFloat(), height.toFloat()))
            bitmap
        } catch (_: Exception) {
            bitmap.recycle()
            null
        }
    }

    private const val MAX_PIXELS = 16_000_000L
}
