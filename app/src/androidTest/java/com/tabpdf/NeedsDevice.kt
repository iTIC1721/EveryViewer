package com.tabpdf

/**
 * Marks tests (JUnit's `@Category`) of what only a device or emulator has: WebView, the isolated
 * render process, touch and pen input, Android's own PDF reading, other apps' files, a phone's memory limit. The JVM tests
 * (`testDebugUnitTest`) leave them out; the instrumented run has them all.
 */
interface NeedsDevice
