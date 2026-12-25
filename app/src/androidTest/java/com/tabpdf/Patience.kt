package com.tabpdf

import androidx.test.platform.app.InstrumentationRegistry

/**
 * [ms] a test waits at most for something to happen, times the run's `patience` argument
 * (`am instrument -e patience 10`): an emulator without hardware acceleration, as in Claude's cloud
 * sessions, is many times slower than a device.
 */
fun patience(ms: Long): Long = ms * (InstrumentationRegistry.getArguments().getString("patience")?.toLongOrNull() ?: 1)
