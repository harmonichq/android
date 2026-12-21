package com.harmonichq.ui.snapshots.design

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.bolus.Quote
import com.harmonichq.glucose.Trend
import com.harmonichq.ui.components.HarmonicPanel
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.Oref0Answer
import com.harmonichq.ui.now.connected
import com.harmonichq.ui.now.day
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.shell.HarmonicApp
import com.harmonichq.ui.snapshots.picture
import com.harmonichq.ui.theme.HarmonicTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * DESIGN ONLY, issue #165: the pictures docs/design/bolus-correction.md is locked against. Made-up
 * numbers from [FakeNow]: 1 U per 10 g, target 110, 1 U per 34, 0.80 U on board. No behaviour of
 * the app is tested here. Delete with [CorrectionDrawing] when #165 is built.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class BolusCorrectionDesignPictures {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    // Step one, entry.
    @Test fun entry_aboveTarget_on() = entry(212, on = true)
    @Test fun entry_aboveTarget_off() = entry(212, on = false)
    @Test fun entry_belowTarget_on() = entry(96, on = true)
    @Test fun entry_belowTarget_off() = entry(96, on = false)
    @Test fun entry_below70_on() = entry(62, on = true)
    @Test fun entry_below70_off() = entry(62, on = false)
    /** 0.58 U of correction, all of it covered by the 0.80 U on board. */
    @Test fun entry_onBoardCovers() = entry(130, on = true)
    @Test fun entry_noBloodSugar() = entry(null, on = true)
    @Test fun entry_preBolus() = panel("Pre-bolus", 212) { PreBolusEntryDrawing() }
    @Test fun entry_finish_off() = panel("Finish", 142) { EntryDrawing(finish(on = false)) }

    // Step two, the comparison with oref0.
    @Test fun compare_aboveTarget_off() = compare(212, on = false)
    @Test fun compare_belowTarget_on() = compare(96, on = true)
    @Test fun compare_below70_off() = compare(62, on = false)
    @Test fun compare_finish_off() = panel("Finish", 142, back = true) { CompareDrawing(finish(on = false)) }
    @Test fun compare_typed_off() = compare(212, on = false, typed = 400)

    // Step three, the recap.
    @Test fun recap_aboveTarget_off() = recap(212, on = false)
    @Test fun recap_belowTarget_on() = recap(96, on = true)
    @Test fun recap_belowTarget_off() = recap(96, on = false)
    @Test fun recap_below70_off() = recap(62, on = false)
    @Test fun recap_noBloodSugar() = recap(null, on = true)
    @Test fun recap_typed_off() = recap(212, on = false, typed = 400)
    @Test fun recap_typed_below70_off() = recap(62, on = false, typed = 400)
    @Test fun recap_finish_off() = panel("Finish", 142, back = true) { RecapDrawing(finish(on = false)) }

    private fun entry(bg: Int?, on: Boolean) = panel("Bolus", bg) { EntryDrawing(drawing(bg, on)) }
    private fun compare(bg: Int, on: Boolean, typed: Int? = null) = panel("Bolus", bg, back = true) { CompareDrawing(drawing(bg, on, typed)) }
    private fun recap(bg: Int?, on: Boolean, typed: Int? = null) = panel("Bolus", bg, back = true) { RecapDrawing(drawing(bg, on, typed)) }

    private fun quote(bg: Int?, onBoard: Double = 0.8): Quote = runBlocking { FakeNow(inRange()).also { it.onBoard = onBoard }.quote(45, bg) }

    private fun drawing(bg: Int?, on: Boolean, typed: Int? = null): CorrectionDrawing {
        val q = quote(bg)
        // What the design leans on: the carbs' part is the same whatever the blood sugar, and is the carbs-only dose.
        assertEquals(quote(null).hundredths, q.forCarbs)
        return CorrectionDrawing(q, on, typed = typed, oref0 = oref0(bg))
    }

    /** Made up: 12 g earlier plus the 45 g entered, and nothing required while low. */
    private fun oref0(bg: Int?) = Oref0Answer("o1", bg = bg, headingTo = bg?.plus(66), onBoard = 112, carbsOnBoard = 57, required = when { bg == null || bg < 70 -> 0; bg < 110 -> 80; else -> 410 })

    /** The design's pre-bolus pending, 3.40 U on board: 0.88 U of it below target. */
    private fun finish(on: Boolean) = CorrectionDrawing(quote(142, onBoard = 3.4), on, pumpOnBoard = 340, preBolusLine = 88, oref0 = oref0(142))

    /** The panel over the real Now, as the app draws them. */
    private fun panel(title: String, bg: Int?, back: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
        val readings = if (bg == null) day(212, lastAgoMin = 52) else day(bg, if (bg < 110) Trend.FORTY_FIVE_DOWN else Trend.FORTY_FIVE_UP)
        val now = FakeNow(inRange().copy(readings = readings))
        rule.setContent {
            HarmonicTheme {
                Box(Modifier.fillMaxSize()) {
                    HarmonicApp(pump = FakePump(connected(onBoard = 0.8)), now = now)
                    HarmonicPanel(visible = true, title = title, onClose = {}, onBack = if (back) ({}) else null, content = content)
                }
            }
        }
        rule.waitForIdle()
        val name = Throwable().stackTrace.first { it.className == javaClass.name && it.methodName.contains('_') }.methodName
        val path = "src/test/snapshots/roborazzi/BolusCorrectionDesign/$name.png"
        File(path).parentFile?.mkdirs()
        rule.picture(path)
    }
}
