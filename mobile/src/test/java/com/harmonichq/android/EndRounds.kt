package com.harmonichq.android

import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel

/** The file with why a round was spoiled under the name some reasons once had. */
internal fun File.asOnceWritten() = readText().let {
    check("\"spoiledBy\"" in it && "nightSpoiledBy" !in it)
    writeText(it.replace("\"spoiledBy\"", "\"nightSpoiledBy\""))
}

/** Ends the process's rounds, as its end does: one left behind goes on looking, and takes the next test's notification down. */
internal fun endRounds() = listOf(CarbRiseTest::class.java, OvernightBasalRound::class.java, CarbRatioRound::class.java, OvernightCorrectionRound::class.java).forEach { of ->
    val instance = of.getDeclaredField("instance").apply { isAccessible = true }
    instance.get(null)?.let { (of.getDeclaredField("scope").apply { isAccessible = true }.get(it) as CoroutineScope).cancel() }
    instance.set(null, null)
}
