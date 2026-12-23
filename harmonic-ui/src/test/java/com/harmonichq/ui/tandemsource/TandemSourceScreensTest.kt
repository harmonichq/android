package com.harmonichq.ui.tandemsource

import com.harmonichq.ui.assertStaysAboveTheKeyboard
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.NowState
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.shell.HarmonicApp
import com.harmonichq.ui.theme.HarmonicTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId

/** Settings → Tandem Source, driven through the shell as he would use it, against a fake account. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class TandemSourceScreensTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val email = FakeTandemSource.EMAIL

    private fun open(tandemSource: FakeTandemSource, at: Instant = FakeTandemSource.today(14, 30)) {
        rule.setContent {
            HarmonicApp(pump = FakePump(), now = FakeNow(NowState(nowMs = at.toEpochMilli())), tandemSource = tandemSource)
        }
    }

    private fun settings(tandemSource: FakeTandemSource, at: Instant = FakeTandemSource.today(14, 30)) {
        open(tandemSource, at)
        rule.onNodeWithContentDescription("Settings").performClick()
    }

    private fun openPage(tandemSource: FakeTandemSource) {
        settings(tandemSource)
        rule.onNodeWithText("Tandem Source").performClick()
    }

    private fun signIn(tandemSource: FakeTandemSource, password: String = "made-up-1") {
        rule.onNodeWithContentDescription("Email").performTextInput(email)
        rule.onNodeWithContentDescription("Password").performTextInput(password)
        rule.onNodeWithText("Sign in").performClick()
    }

    private fun typed(field: String) = rule.onNodeWithContentDescription(field).fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    @Test
    fun thePasswordStaysAboveTheKeyboard() {
        openPage(FakeTandemSource())
        val password = rule.onNodeWithContentDescription("Password")
        password.performClick()
        rule.assertStaysAboveTheKeyboard(password)
    }

    @Test
    fun settingsShowsNotSignedIn() {
        settings(FakeTandemSource())
        rule.onNodeWithText("Not signed in").assertExists()
    }

    @Test
    fun settingsShowsWhenItLastSynced() {
        settings(FakeTandemSource(FakeTandemSource.synced()))
        rule.onNodeWithText("Synced 2:05 PM").assertExists()
    }

    @Test
    fun settingsShowsTheDayOfAnOlderSync() {
        val at = FakeTandemSource.today(14, 5)
        val yesterday = at.minusSeconds(24 * 3600)
        settings(FakeTandemSource(FakeTandemSource.synced().copy(lastUpload = yesterday)), at)
        val day = java.time.format.DateTimeFormatter.ofPattern("MMM d", java.util.Locale.US).format(yesterday.atZone(ZoneId.systemDefault()))
        rule.onNodeWithText("Synced $day").assertExists()
    }

    @Test
    fun settingsShowsNotSyncedWhenTheNewestUploadFailed() {
        settings(FakeTandemSource(FakeTandemSource.synced(UploadFailure.CantReach)))
        rule.onNodeWithText("Not synced").assertExists()
    }

    @Test
    fun settingsShowsOff() {
        settings(FakeTandemSource(FakeTandemSource.synced().copy(uploads = false)))
        rule.onNodeWithText("Off").assertExists()
    }

    @Test
    fun settingsShowsNoUploadYet() {
        settings(FakeTandemSource(TandemSourceAccount.SignedIn(email, uploads = true)))
        rule.onNodeWithText("No upload yet").assertExists()
    }

    @Test
    fun settingsShowsAWrongPassword() {
        settings(FakeTandemSource(TandemSourceAccount.WrongPassword(email)))
        rule.onNodeWithText("Wrong password").assertExists()
    }

    @Test
    fun settingsHidesTandemSourceWhenItIsNotWiredUp() {
        rule.setContent { HarmonicApp(pump = FakePump()) }
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.onNodeWithText("Tandem Source").assertDoesNotExist()
    }

    @Test
    fun signInSendsTheEmailAndPassword() {
        val tandemSource = FakeTandemSource()
        openPage(tandemSource)
        signIn(tandemSource)
        assertEquals(listOf(email to "made-up-1"), tandemSource.signIns)
        // While Tandem Source answers, a second tap sends nothing.
        rule.onNodeWithText("Sign in").assertIsNotEnabled()
    }

    @Test
    fun signedInShowsTheAccountUploadsAndLastUpload() {
        val tandemSource = FakeTandemSource()
        openPage(tandemSource)
        signIn(tandemSource)
        tandemSource.answer(FakeTandemSource.synced())
        rule.onNodeWithText(email).assertExists()
        rule.onNodeWithText("Uploads").assertIsOn()
        rule.onNodeWithText("Last upload").assertExists()
        rule.onNodeWithText("2:05 PM").assertExists()
        rule.onNodeWithContentDescription("Password").assertDoesNotExist()
    }

    @Test
    fun noUploadYetSaysNoneYet() {
        openPage(FakeTandemSource(TandemSourceAccount.SignedIn(email, uploads = true)))
        rule.onNodeWithText("None yet").assertExists()
    }

    @Test
    fun theSwitchTurnsUploadsOffAndOn() {
        val tandemSource = FakeTandemSource(FakeTandemSource.synced())
        openPage(tandemSource)
        rule.onNodeWithText("Uploads").performClick()
        rule.onNodeWithText("Uploads").assertIsOff()
        rule.onNodeWithText("Uploads").performClick()
        assertEquals(listOf(false, true), tandemSource.switched)
    }

    @Test
    fun aFailedUploadSaysWhyAndKeepsTheLastGoodOne() {
        openPage(FakeTandemSource(FakeTandemSource.synced(UploadFailure.CantReach)))
        rule.onNodeWithText("Can't reach Tandem Source").assertExists()
        rule.onNodeWithText("2:05 PM").assertExists()
    }

    @Test
    fun aWrongPasswordKeepsTheEmailAndEmptiesThePassword() {
        val tandemSource = FakeTandemSource()
        openPage(tandemSource)
        signIn(tandemSource)
        tandemSource.answer(TandemSourceAccount.WrongPassword(email))
        rule.onNodeWithText("Wrong password").assertExists()
        assertEquals(email, typed("Email"))
        assertEquals("", typed("Password"))
    }

    @Test
    fun noAnswerToTheSignInSaysSo() {
        val tandemSource = FakeTandemSource()
        openPage(tandemSource)
        signIn(tandemSource)
        tandemSource.answer(TandemSourceAccount.CantReach(email))
        rule.onNodeWithText("Can't reach Tandem Source").assertExists()
        assertEquals(email, typed("Email"))
    }

    @Test
    fun signOutReturnsToTheSignInBoxes() {
        val tandemSource = FakeTandemSource(FakeTandemSource.synced())
        openPage(tandemSource)
        rule.onNodeWithText("Sign out").performClick()
        assertEquals(1, tandemSource.signOuts)
        rule.onNodeWithContentDescription("Email").assertExists()
    }

    @Test
    fun aTypedEmailAndPasswordAreNotKeptInSavedState() {
        val restore = StateRestorationTester(rule)
        restore.setContent { HarmonicTheme { TandemSourcePage(FakeTandemSource(), Instant.now(), onBack = {}) } }
        rule.onNodeWithContentDescription("Email").performTextInput(email)
        rule.onNodeWithContentDescription("Password").performTextInput("made-up-1")
        restore.emulateSavedInstanceStateRestore()
        assertEquals("", typed("Email"))
        assertEquals("", typed("Password"))
    }

    @Test
    fun backReturnsToSettings() {
        openPage(FakeTandemSource())
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithText("Glossary").assertExists()
    }
}
