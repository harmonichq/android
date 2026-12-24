package com.harmonichq.data

import android.os.Process
import android.os.SystemClock
import com.chaquo.python.Python
import java.util.concurrent.atomic.AtomicLong

/**
 * How much processor time the feed and the analysis have taken since the app started, for the log: Android's battery
 * page is too coarse to say what the analysis costs (docs/design/native-engine.md, section 7).
 */
internal object ProcessorTime {
    private val feed = AtomicLong()
    private val analysis = AtomicLong()

    /** [work] writes to the store. */
    fun <T> feeding(work: () -> T): T = counted(feed, { 0 }, {}, work)

    /** [work] reads kept answers, or works out one of Day's. It can run beside one of the engine's calculations, whose time is not its own. */
    fun <T> beside(work: () -> T): T = counted(analysis, { 0 }, {}, work)

    /** [work] is one of the engine's calculations, of which one runs at a time. [spent] is told what it took, in milliseconds. */
    fun <T> calculating(spent: (Long) -> Unit, work: () -> T): T = counted(analysis, ::calculated, spent, work)

    private fun <T> counted(to: AtomicLong, elsewhere: () -> Long, spent: (Long) -> Unit, work: () -> T): T {
        val before = SystemClock.currentThreadTimeMillis() + elsewhere()
        try {
            return work()
        } finally {
            val ms = SystemClock.currentThreadTimeMillis() + elsewhere() - before
            to.addAndGet(ms)
            spent(ms)
        }
    }

    /** Python calculates on threads of its own (`harmonic_data/stopping.py`), and says what they have taken. */
    private fun calculated(): Long =
        if (Python.isStarted()) Python.getInstance().getModule("harmonic_data.stopping").callAttr("spent_ms").toLong() else 0

    override fun toString() = "feed ${feed.get()} ms, analysis ${analysis.get()} ms, the whole app ${Process.getElapsedCpuTime()} ms"
}
