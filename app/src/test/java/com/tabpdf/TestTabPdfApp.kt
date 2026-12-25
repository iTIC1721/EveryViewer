package com.tabpdf

import android.content.res.AssetManager
import com.tabpdf.pdf.RenderProcess
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * The app in the JVM tests; Robolectric finds it by its name. There is no isolated process to bind
 * there, so PDFs and pictures are read in the app, as on Android 8.0. App and tests are one package
 * there, so the tests' assets are added to the app's.
 */
class TestTabPdfApp : TabPdfApp() {
    override fun onCreate() {
        RenderProcess.enabled = false
        AssetManager::class.java.getMethod("addAssetPath", String::class.java).invoke(assets, testAssets.path)
        super.onCreate()
    }

    private companion object {
        /** src/androidTest/assets as Android reads assets: packed as in an APK. */
        val testAssets: File by lazy {
            val root = File("src/androidTest/assets")
            File.createTempFile("test-assets", ".apk").apply {
                deleteOnExit()
                ZipOutputStream(outputStream()).use { zip ->
                    root.walk().filter { it.isFile }.forEach { file ->
                        zip.putNextEntry(ZipEntry("assets/" + file.relativeTo(root).invariantSeparatorsPath))
                        file.inputStream().use { it.copyTo(zip) }
                    }
                }
            }
        }
    }
}
