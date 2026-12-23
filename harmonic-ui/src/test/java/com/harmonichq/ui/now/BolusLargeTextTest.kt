package com.harmonichq.ui.now

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.ui.raiseKeyboard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Bolus panel at large text (#292), above a keyboard: the dose and Next are in sight, and every name, column head,
 * amount and unit is whole. The small lines go only while there is no room for them. Every value is made up.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class BolusLargeTextTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private var case by mutableStateOf<LargeText?>(null)
    /** Now, behind it, has some of the same words. */
    private val panel = SemanticsMatcher("the panel") { n -> n.config.getOrNull(SemanticsActions.CustomActions).orEmpty().any { it.label == "Close" } }
    private val dp get() = rule.density.density

    private fun open(case: LargeText) {
        if (this.case == null) {
            RuntimeEnvironment.setFontScale(case.scale)
            this.case = case
            rule.setContent { this.case?.let { key(it) { it.Content() } } }
        } else {
            // The keyboard is down as the next one opens.
            keyboard(780)
            this.case = case
        }
        rule.waitForIdle()
        case.enter(rule)
    }

    private fun keyboard(top: Int) = rule.raiseKeyboard(((780 - top) * dp).toInt(), (STATUS_BAR * dp).toInt())
    private fun dose(case: LargeText) = rule.onNode(hasSetTextAction() and hasText(case.kind.word, substring = true))

    private fun SemanticsNode.layout(): TextLayoutResult =
        mutableListOf<TextLayoutResult>().also { config[SemanticsActions.GetTextLayoutResult].action!!(it) }.single()

    /** Each of [words] stands on one line with nothing cut off, below the status bar and above [keyboardTop]. */
    private fun assertWhole(case: LargeText, keyboardTop: Int, vararg words: String) {
        for (w in words) {
            val nodes = rule.onAllNodes(hasText(w) and hasAnyAncestor(panel), useUnmergedTree = true).fetchSemanticsNodes()
                .filter { SemanticsActions.GetTextLayoutResult in it.config && SemanticsProperties.EditableText !in it.config }
            assertTrue("$case at $keyboardTop: no \"$w\"", nodes.isNotEmpty())
            for (n in nodes) {
                val text = n.layout()
                assertEquals("$case at $keyboardTop: \"$w\" breaks", 1, text.lineCount)
                assertTrue("$case at $keyboardTop: \"$w\" is cut", !text.didOverflowHeight && text.getLineRight(0) - text.getLineLeft(0) <= text.size.width + 1 && n.boundsInRoot.width >= n.size.width - 1)
                assertTrue("$case at $keyboardTop: \"$w\" is out of sight", n.boundsInRoot.height >= n.size.height - 1 && n.boundsInRoot.bottom <= keyboardTop * dp + 1 && n.positionInRoot.y >= STATUS_BAR * dp - 1)
            }
        }
    }

    /** Harmonic's error may take two lines, all of them in sight. */
    private fun assertErrorWhole(case: LargeText, keyboardTop: Int) {
        val n = rule.onNodeWithText(LONG_ERROR).fetchSemanticsNode()
        assertTrue("$case at $keyboardTop: the error is cut", !n.layout().didOverflowHeight && n.boundsInRoot.height >= n.size.height - 1)
        assertTrue("$case at $keyboardTop: the error is out of sight", n.boundsInRoot.bottom <= keyboardTop * dp + 1)
    }

    private fun assertDoseAndNextInSight(case: LargeText, keyboardTop: Int) {
        for (node in listOf(dose(case).fetchSemanticsNode(), rule.onNodeWithText("Next").fetchSemanticsNode())) {
            assertTrue("$case at $keyboardTop: cut off", node.boundsInRoot.height >= node.size.height - 1 && node.size.height >= 56 * dp - 1)
            assertTrue("$case at $keyboardTop: under the keyboard", node.boundsInRoot.bottom <= keyboardTop * dp + 1)
        }
    }

    private fun words(case: LargeText) = when (case.kind) {
        Kind.Bolus -> arrayOf("Bolus", "Carbs", "45 g", "4.50 U", "Correction", "+ 2.20 U", "Insulin", "6.70 U")
        Kind.PreBolus -> arrayOf("Pre-bolus", "Correction", "+ 3.08 U", "Insulin", "3.08 U")
        Kind.Finish -> arrayOf("Finish", "Carbs", "45 g", "4.50 U", "Correction", "0.00 U", "Pre-bolus", "− 0.88 U", "Insulin", "3.62 U")
    } + arrayOf("Pump", "Harmonic") + when {
        case.harmonics != Harmonics.ANSWER -> emptyArray()
        case.kind == Kind.Bolus -> arrayOf("+ 1.06 U", "5.56 U")
        case.kind == Kind.PreBolus -> arrayOf("+ 0.59 U", "0.59 U")
        else -> arrayOf("− 2.37 U", "2.13 U")
    }

    // Android's own large sizes, and one between them.
    @Test fun allIsInSightAndWholeAt115() = assertAllInSightAndWhole(1.15f)
    @Test fun allIsInSightAndWholeAt130() = assertAllInSightAndWhole(1.3f)
    @Test fun allIsInSightAndWholeAt160() = assertAllInSightAndWhole(1.6f)
    @Test fun allIsInSightAndWholeAt200() = assertAllInSightAndWhole(2f)

    /** Above Google's keyboard, and ones 40 and 80 dp taller. */
    private fun assertAllInSightAndWhole(scale: Float) {
        for (kind in Kind.entries) for (harmonics in Harmonics.entries) {
            val case = LargeText(kind, scale, harmonics)
            open(case)
            for (top in listOf(KEYBOARD_TOP, KEYBOARD_TOP - 40, KEYBOARD_TOP - 80)) {
                keyboard(top)
                if (top == KEYBOARD_TOP) case.next(rule)
                assertDoseAndNextInSight(case, top)
                assertWhole(case, top, *words(case))
                if (harmonics == Harmonics.ERROR) assertErrorWhole(case, top)
            }
        }
    }

    @Test
    fun theSmallLinesComeBackWhenTheKeyboardCloses() {
        val case = LargeText(Kind.Finish, 2f)
        open(case)
        keyboard(KEYBOARD_TOP)
        case.next(rule)
        val small = listOf("target 110", "142 now", "less 0.94 on board", "128 at lowest", "less 2.90 acting", "below target")
        for (line in small) rule.onNodeWithText(line).assertDoesNotExist()
        dose(case).assertIsFocused()
        keyboard(780)
        for (line in small) rule.onNodeWithText(line).assertIsDisplayed()
        assertWhole(case, 780, *words(case))
        keyboard(KEYBOARD_TOP)
        for (line in small) rule.onNodeWithText(line).assertDoesNotExist()
        dose(case).assertIsFocused()
    }

    /** At 1.3 a bolus has the room, so nothing goes; a Finish above a taller keyboard has not. */
    @Test
    fun theSmallLinesStayWhereTheyFit() {
        val bolus = LargeText(Kind.Bolus, 1.3f)
        open(bolus)
        keyboard(KEYBOARD_TOP)
        bolus.next(rule)
        for (line in listOf("target 110", "212 now", "168 at lowest")) rule.onNodeWithText(line).assertIsDisplayed()
        val finish = LargeText(Kind.Finish, 1.3f)
        open(finish)
        keyboard(KEYBOARD_TOP - 40)
        finish.next(rule)
        rule.onNodeWithText("128 at lowest").assertDoesNotExist()
    }

    /** At normal text a panel with no room stays as it is: nothing changes there. */
    @Test
    fun atNormalTextNoLineGoes() {
        val case = LargeText(Kind.Finish, 1f)
        open(case)
        keyboard(KEYBOARD_TOP)
        case.next(rule)
        for (line in listOf("target 110", "142 now", "128 at lowest", "below target")) rule.onNodeWithText(line).assertIsDisplayed()
        assertDoseAndNextInSight(case, KEYBOARD_TOP)
    }

    @Test
    fun correctionOffIsStillSaid() {
        val case = LargeText(Kind.Bolus, 2f)
        open(case)
        rule.onNode(isToggleable() and hasText("Correction")).performClick()
        keyboard(KEYBOARD_TOP)
        case.next(rule)
        rule.onAllNodesWithText("off").assertCountEquals(1)
        assertWhole(case, KEYBOARD_TOP, "off", "Correction", "0.00 U")
    }

    /** Below 70 with Correction off is the first step's tallest: Next keeps its height, and the red line is whole. */
    @Test
    fun theFirstStepFitsBelow70WithCorrectionOff() {
        val case = LargeText(Kind.Bolus, 2f)
        open(case)
        rule.onNode(hasSetTextAction() and hasText("Blood sugar")).performTextReplacement("62")
        rule.onNode(isToggleable() and hasText("Correction")).performClick()
        rule.mainClock.advanceTimeBy(300)
        rule.waitForIdle()
        for (top in listOf(KEYBOARD_TOP, KEYBOARD_TOP - 40)) {
            keyboard(top)
            assertWhole(case, top, "Pre-bolus", "Carbs", "Blood sugar", "Correction", "Below 70, 2.22 U not taken off", "Next")
            val next = rule.onNodeWithText("Next").fetchSemanticsNode()
            assertEquals("Next at $top", 56 * dp, next.boundsInRoot.height, 1f)
        }
    }

    /** Target takes the place of Carbs. */
    @Test
    fun bloodSugarStaysInPlaceAsPreBolusIsTurnedOn() {
        open(LargeText(Kind.Bolus, 1f))
        val bloodSugar = rule.onNode(hasSetTextAction() and hasText("Blood sugar"))
        val before = bloodSugar.fetchSemanticsNode().positionInRoot
        val carbs = rule.onNode(hasSetTextAction() and hasText("Carbs")).fetchSemanticsNode().positionInRoot
        assertTrue(carbs.y < before.y)
        rule.onNode(isToggleable() and hasText("Pre-bolus")).performClick()
        rule.waitForIdle()
        val target = rule.onNode(hasSetTextAction() and hasText("Target")).fetchSemanticsNode().positionInRoot
        val after = bloodSugar.fetchSemanticsNode().positionInRoot
        assertEquals("Target stands where Carbs did, above Blood sugar", before.y - carbs.y, after.y - target.y, 1f)
    }

    @Test
    fun theFirstStepsNamesAreWhole() {
        val case = LargeText(Kind.Bolus, 2f)
        open(case)
        keyboard(KEYBOARD_TOP)
        assertWhole(case, KEYBOARD_TOP, "Pre-bolus", "Correction", "+ 2.20 U", "Next")
    }
}
