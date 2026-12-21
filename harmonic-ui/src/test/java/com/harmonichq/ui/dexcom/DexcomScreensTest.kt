package com.harmonichq.ui.dexcom

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.harmonichq.ui.glucose.FakeGlucose
import com.harmonichq.ui.notAutofilled
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.NowState
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.shell.HarmonicApp
import com.harmonichq.ui.theme.HarmonicTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Instant

/** Settings → Glucose → Dexcom Share, driven through the shell as he would use it, against a fake account. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class DexcomScreensTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    /** Now's clock, which the Dexcom Share page and Glucose tell an age by: set when the shell opens. */
    private lateinit var now: FakeNow

    private fun open(dexcom: FakeDexcom) {
        now = FakeNow(NowState(nowMs = Instant.now().toEpochMilli()))
        val glucose = FakeGlucose(FakeGlucose.newest(dexcom.account))
        rule.setContent { HarmonicApp(pump = FakePump(), now = now, dexcom = dexcom, glucose = glucose) }
    }

    /** Settings, then Glucose. */
    private fun openGlucose(dexcom: FakeDexcom) {
        open(dexcom)
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.onNodeWithText("Glucose").performClick()
    }

    private fun openDexcom(dexcom: FakeDexcom) {
        openGlucose(dexcom)
        rule.onNode(dexcomShareRow).performClick()
    }

    /** Glucose's Dexcom Share row, not Current source's "Dexcom Share". */
    private val dexcomShareRow = hasText("Dexcom Share") and hasClickAction()

    private fun typed(field: String) = rule.onNodeWithContentDescription(field).fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    @Test
    fun glucoseShowsNotSignedIn() {
        openGlucose(FakeDexcom())
        rule.onNodeWithText("Not signed in").assertExists()
    }

    @Test
    fun glucoseShowsTheLastReadingsAge() {
        openGlucose(FakeDexcom(FakeDexcom.signedIn(minutesAgo = 3)))
        rule.onNodeWithText("3 min ago").assertExists()
    }

    @Test
    fun glucoseShowsAWrongPassword() {
        openGlucose(FakeDexcom(DexcomAccount.WrongPassword(FakeDexcom.USERNAME)))
        rule.onNodeWithText("Wrong password").assertExists()
    }

    @Test
    fun settingsHidesGlucoseWhenItIsNotWiredUp() {
        rule.setContent { HarmonicApp(pump = FakePump()) }
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.onNodeWithText("Glucose").assertDoesNotExist()
        rule.onNodeWithText("Dexcom").assertDoesNotExist()
    }

    @Test
    fun theSignInFieldsStayAutofillable() {
        openDexcom(FakeDexcom())
        rule.onNodeWithContentDescription("Username").assert(!notAutofilled)
        rule.onNodeWithContentDescription("Password").assert(!notAutofilled)
    }

    @Test
    fun signInSendsTheUsernameAndPassword() {
        val dexcom = FakeDexcom()
        openDexcom(dexcom)
        rule.onNodeWithContentDescription("Username").performTextInput(FakeDexcom.USERNAME)
        rule.onNodeWithContentDescription("Password").performTextInput("made-up-1")
        rule.onNodeWithText("Sign in").performClick()
        assertEquals(listOf(FakeDexcom.USERNAME to "made-up-1"), dexcom.signIns)
        // While Dexcom answers, a second tap sends nothing.
        rule.onNodeWithText("Sign in").assertIsNotEnabled()
    }

    @Test
    fun signInWithAnEmptyBoxSendsNothing() {
        val dexcom = FakeDexcom()
        openDexcom(dexcom)
        rule.onNodeWithContentDescription("Username").performTextInput(FakeDexcom.USERNAME)
        rule.onNodeWithText("Sign in").performClick()
        assertEquals(emptyList<Pair<String, String>>(), dexcom.signIns)
    }

    @Test
    fun signedInShowsTheAccountAndLastReading() {
        val dexcom = FakeDexcom()
        val answer = FakeDexcom.signedIn(minutesAgo = 3) // timed before Now's clock is read
        openDexcom(dexcom)
        rule.onNodeWithContentDescription("Username").performTextInput(FakeDexcom.USERNAME)
        rule.onNodeWithContentDescription("Password").performTextInput("made-up-1")
        rule.onNodeWithText("Sign in").performClick()
        dexcom.answer(answer)
        rule.onNodeWithText("Account").assertExists()
        rule.onNodeWithText(FakeDexcom.USERNAME).assertExists()
        rule.onNodeWithText("Last reading").assertExists()
        rule.onNodeWithText("3 min ago").assertExists()
        rule.onNodeWithContentDescription("Password").assertDoesNotExist()
    }

    @Test
    fun signedInWithNoReadingYetSaysNoReading() {
        openDexcom(FakeDexcom(DexcomAccount.SignedIn(FakeDexcom.USERNAME, lastReading = null)))
        rule.onNodeWithText("No reading").assertExists()
    }

    @Test
    fun aWrongPasswordKeepsTheUsernameAndEmptiesThePassword() {
        val dexcom = FakeDexcom()
        openDexcom(dexcom)
        rule.onNodeWithText("Wrong password").assertDoesNotExist()
        rule.onNodeWithContentDescription("Username").performTextInput(FakeDexcom.USERNAME)
        rule.onNodeWithContentDescription("Password").performTextInput("made-up-1")
        rule.onNodeWithText("Sign in").performClick()
        dexcom.answer(DexcomAccount.WrongPassword(FakeDexcom.USERNAME))
        rule.onNodeWithText("Wrong password").assertExists()
        assertEquals(FakeDexcom.USERNAME, typed("Username"))
        assertEquals("", typed("Password"))
        rule.onNodeWithContentDescription("Password").assertIsFocused()

        // A second wrong password empties the box again, though the answer is the same.
        rule.onNodeWithContentDescription("Password").performTextInput("made-up-2")
        rule.onNodeWithText("Sign in").performClick()
        dexcom.answer(DexcomAccount.WrongPassword(FakeDexcom.USERNAME))
        assertEquals("", typed("Password"))
        assertEquals(2, dexcom.signIns.size)
    }

    @Test
    fun aLockedAccountSaysSoOnThePageAndOnGlucose() = refusal(DexcomAccount.AccountLocked(FakeDexcom.USERNAME), "Account locked")

    @Test
    fun anotherRefusalSaysSignInRefused() = refusal(DexcomAccount.SignInRefused(FakeDexcom.USERNAME), "Sign-in refused")

    /** Dexcom refuses the sign-in: its words on Glucose and over the boxes, the username kept, the password emptied. */
    private fun refusal(answer: DexcomAccount, words: String) {
        val dexcom = FakeDexcom()
        openDexcom(dexcom)
        rule.onNodeWithContentDescription("Username").performTextInput(FakeDexcom.USERNAME)
        rule.onNodeWithContentDescription("Password").performTextInput("made-up-1")
        rule.onNodeWithText("Sign in").performClick()
        dexcom.answer(answer)
        rule.onNodeWithText(words).assertExists()
        rule.onNodeWithText("Wrong password").assertDoesNotExist()
        assertEquals(FakeDexcom.USERNAME, typed("Username"))
        assertEquals("", typed("Password"))
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithText("Current source").assertExists()
        rule.onNodeWithText(words).assertExists()
    }

    @Test
    fun aRefusalFoundLaterOpensWithTheUsernameFilledIn() {
        openDexcom(FakeDexcom(DexcomAccount.WrongPassword(FakeDexcom.USERNAME)))
        rule.onNodeWithText("Wrong password").assertExists()
        assertEquals(FakeDexcom.USERNAME, typed("Username"))
    }

    @Test
    fun signOutReturnsToTheSignInBoxes() {
        val dexcom = FakeDexcom(FakeDexcom.signedIn())
        openDexcom(dexcom)
        rule.onNodeWithText("Sign out").performClick()
        assertEquals(1, dexcom.signOuts)
        rule.onNodeWithContentDescription("Username").assertExists()
        rule.onNodeWithText("Sign in").assertExists()
    }

    @Test
    fun aTypedUsernameIsNotKeptInSavedState() {
        val restore = StateRestorationTester(rule)
        restore.setContent { HarmonicTheme { DexcomPage(FakeDexcom(), Instant.now(), onBack = {}) } }
        rule.onNodeWithContentDescription("Username").performTextInput(FakeDexcom.USERNAME)
        rule.onNodeWithContentDescription("Password").performTextInput("made-up-1")
        restore.emulateSavedInstanceStateRestore()
        assertEquals("", typed("Username"))
        assertEquals("", typed("Password"))
    }

    @Test
    fun aStoppedFeedStillShowsTheOldReadingsAge() {
        val dexcom = FakeDexcom(FakeDexcom.signedIn(minutesAgo = 20).copy(readingsStopped = true))
        openGlucose(dexcom)
        rule.onNodeWithText("20 min ago").assertExists()
        rule.onNode(dexcomShareRow).performClick()
        rule.onNodeWithText("20 min ago").assertExists()
    }

    @Test
    fun theDexcomSharePageAndGlucoseKeepNowsClockMoving() {
        openGlucose(FakeDexcom(FakeDexcom.signedIn()))
        rule.waitForIdle()
        val onGlucose = now.refreshes
        rule.mainClock.advanceTimeBy(2_000)
        assertTrue(now.refreshes > onGlucose)
        rule.onNode(dexcomShareRow).performClick()
        rule.waitForIdle()
        val onDexcomShare = now.refreshes
        rule.mainClock.advanceTimeBy(2_000)
        assertTrue(now.refreshes > onDexcomShare)
    }

    @Test
    fun backReturnsToGlucose() {
        openDexcom(FakeDexcom())
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithText("Current source").assertExists()
    }
}
