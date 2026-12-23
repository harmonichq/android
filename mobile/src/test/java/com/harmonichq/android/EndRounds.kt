package com.harmonichq.android

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel

/** Ends the process's rounds, as its end does: one left behind goes on looking, and takes the next test's notification down. */
internal fun endRounds() = listOf(CarbRiseTest::class.java, OvernightBasalRound::class.java, CarbRatioRound::class.java, OvernightCorrectionRound::class.java).forEach { of ->
    val instance = of.getDeclaredField("instance").apply { isAccessible = true }
    instance.get(null)?.let { (of.getDeclaredField("scope").apply { isAccessible = true }.get(it) as CoroutineScope).cancel() }
    instance.set(null, null)
}
