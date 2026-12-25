package com.tabpdf

import androidx.test.platform.app.InstrumentationRegistry

/**
 * [ms] a test waits at most for something to happen, times the run's `patience` argument
 * (`am instrument -e patience 10`): an emulator without hardware acceleration, as in Claude's cloud
 * sessions, is many times slower than a device.
 */
fun patience(ms: Long): Long = ms * (InstrumentationRegistry.getArguments().getString("patience")?.toLongOrNull() ?: 1)

/** A clock for measuring how long something takes. (The JVM tests' SystemClock stands still: a limit measured with it always holds.) */
fun millis(): Long = System.nanoTime() / 1_000_000
