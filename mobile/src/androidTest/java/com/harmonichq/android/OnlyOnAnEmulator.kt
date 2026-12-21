package com.harmonichq.android

import android.os.Build
import org.junit.Assume.assumeTrue
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/**
 * Skips a test on any device but an emulator. A test that deletes Harmonic's store or changes the
 * phone's settings puts this outermost, so a real phone is skipped before anything is granted,
 * deleted or toggled (#144). An emulator's kernel reports its hardware as "ranchu" (API 37's
 * Google Play image: ro.hardware=ranchu), or "goldfish" on old images.
 */
class OnlyOnAnEmulator : TestRule {
    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            assumeTrue("Runs only on an emulator, not on ${Build.HARDWARE}", Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish")
            base.evaluate()
        }
    }
}
