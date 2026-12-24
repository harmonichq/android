package com.harmonichq.data

import android.os.Process
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicLong

/**
 * How much processor time the feed and the analysis have taken since the app started, for the log: Android's battery
 * page is too coarse to say what the analysis costs (docs/design/native-engine.md, section 7).
 */
internal object ProcessorTime {
    private val feed = AtomicLong()
    private val analysis = AtomicLong()

    /** [work] writes to the store. */
    fun <T> feeding(work: () -> T): T = counted(feed, {}, work)

    /** [work] reads kept answers, or works out one of Day's. It can run beside one of the engine's calculations, whose time is not its own. */
    fun <T> beside(work: () -> T): T = counted(analysis, {}, work)

    /** [work] is one of the engine's calculations, of which one runs at a time. [spent] is told what it took, in milliseconds. */
    fun <T> calculating(spent: (Long) -> Unit, work: () -> T): T = counted(analysis, spent, work)

    private fun <T> counted(to: AtomicLong, spent: (Long) -> Unit, work: () -> T): T {
        val before = SystemClock.currentThreadTimeMillis()
        try {
            return work()
        } finally {
            val ms = SystemClock.currentThreadTimeMillis() - before
            to.addAndGet(ms)
            spent(ms)
        }
    }

    override fun toString() = "feed ${feed.get()} ms, analysis ${analysis.get()} ms, the whole app ${Process.getElapsedCpuTime()} ms"
}
