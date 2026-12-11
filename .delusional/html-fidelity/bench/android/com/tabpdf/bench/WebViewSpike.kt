package com.tabpdf.bench

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Picture
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Lever exploration: can a WebView that is not in any window lay out and draw (as a vector Picture)? */
@RunWith(AndroidJUnit4::class)
class WebViewSpike {
    @Test
    fun detachedPicture() {
        val ins = InstrumentationRegistry.getInstrumentation()
        val ctx = ins.targetContext
        val out = File(ctx.filesDir, "bench-out").apply { mkdirs() }
        val log = StringBuilder()
        ins.runOnMainSync { WebView.enableSlowWholeDocumentDraw() }
        val loaded = CountDownLatch(1)
        var web: WebView? = null
        val density = ctx.resources.displayMetrics.density
        val w = (480 * density).toInt()
        val t0 = System.nanoTime()
        ins.runOnMainSync {
            web = WebView(ctx).apply {
                settings.javaScriptEnabled = true
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String) = loaded.countDown()
                }
                measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec((1000 * density).toInt(), View.MeasureSpec.EXACTLY))
                layout(0, 0, w, (1000 * density).toInt())
                loadDataWithBaseURL("https://x.invalid/", "<p style='font-size:40px;color:red'>Hello <b>spike</b></p><div style='display:flex;gap:10px'><div style='background:blue;width:100px;height:100px'></div><div style='background:green;flex:1;height:100px'></div></div><p style='margin-top:1500px'>end</p>", "text/html", "utf-8", null)
            }
        }
        log.append("loaded=").append(loaded.await(20, TimeUnit.SECONDS)).append(" in ").append((System.nanoTime() - t0) / 1_000_000).append("ms\n")
        Thread.sleep(1000)
        ins.runOnMainSync {
            val v = web!!
            log.append("contentHeight=").append(v.contentHeight).append('\n')
            val h = (v.contentHeight * density).toInt().coerceAtLeast(1)
            val picture = Picture()
            val c = picture.beginRecording(w, h)
            v.draw(c)
            picture.endRecording()
            val bmp = Bitmap.createBitmap(w * 2, h * 2, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.drawColor(Color.WHITE)
            canvas.scale(2f, 2f)
            canvas.drawPicture(picture)
            var colored = 0
            for (y in 0 until bmp.height step 7) for (x in 0 until bmp.width step 7) if (bmp.getPixel(x, y) != Color.WHITE) colored++
            log.append("picture ").append(picture.width).append('x').append(picture.height).append(" colored samples=").append(colored).append('\n')
            File(out, "spike-picture.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val direct = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            v.draw(Canvas(direct))
            colored = 0
            for (y in 0 until direct.height step 7) for (x in 0 until direct.width step 7) if (direct.getPixel(x, y) != 0) colored++
            log.append("bitmap colored samples=").append(colored).append('\n')
            v.destroy()
        }
        File(out, "spike.txt").writeText(log.toString())
    }
}
