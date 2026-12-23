package com.harmonichq.android

import android.content.Context
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.jwoglom.controlx2.MainActivity
import com.jwoglom.controlx2.db.historylog.HistoryLogDatabase
import com.jwoglom.controlx2.db.historylog.HistoryLogTable
import java.io.File
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.robolectric.shadows.ShadowLooper

/** The file with why a round was spoiled under the name some reasons once had. */
internal fun File.asOnceWritten() = readText().let {
    check("\"spoiledBy\"" in it && "nightSpoiledBy" !in it)
    writeText(it.replace("\"spoiledBy\"", "\"nightSpoiledBy\""))
}

/** Does [then] with the pump's history not readable. */
internal fun withoutHistory(app: Context, then: () -> Unit) {
    val db = HistoryLogDatabase.getDatabase(app).openHelper.writableDatabase
    db.execSQL("alter table $HistoryLogTable rename to away")
    try { then() } finally { db.execSQL("alter table away rename to $HistoryLogTable") }
}

/** Ends the process's rounds, as its end does: one left behind goes on looking, and takes the next test's notification down. */
internal fun endRounds() = listOf(CarbRiseTest::class.java, OvernightBasalRound::class.java, CarbRatioRound::class.java, OvernightCorrectionRound::class.java).forEach { of ->
    val instance = of.getDeclaredField("instance").apply { isAccessible = true }
    instance.get(null)?.let { (of.getDeclaredField("scope").apply { isAccessible = true }.get(it) as CoroutineScope).cancel() }
    instance.set(null, null)
}

/** The process's one Tuning link. */
internal val tuningLink get() = TuningRoundsLink::class.java.getDeclaredField("instance").apply { isAccessible = true }

/** The app's screen, open while [what] runs. */
internal fun <T> openApp(what: (ActivityScenario<MainActivity>) -> T): T = endingTuning { ActivityScenario.launch(MainActivity::class.java).use(what) }

/**
 * Does [what], which opens the app's screen, and ends the Tuning link the screen follows. The app's own runs as
 * long as its process: left running, it put this test's pump clock back at a write of a later test (#265).
 */
internal fun <T> endingTuning(what: () -> T): T {
    val app = ApplicationProvider.getApplicationContext<Context>()
    val scope = MainScope()
    tuningLink.set(null, TuningRoundsLink(app, TuningRounds.of(app), scope, Dispatchers.IO, Instant::now))
    try {
        return what()
    } finally {
        tuningLink.set(null, null)
        scope.cancel()
        val end = System.nanoTime() + 10_000_000_000
        while (!scope.coroutineContext[Job]!!.isCompleted) {
            check(System.nanoTime() < end) { "the Tuning link did not end" }
            ShadowLooper.idleMainLooper()
            Thread.sleep(1)
        }
    }
}
