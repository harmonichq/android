package com.harmonichq.ui.snapshots

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.connected
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.settings.BackupState
import com.harmonichq.ui.settings.BackupTrouble
import com.harmonichq.ui.settings.FakeBackup
import com.harmonichq.ui.shell.HarmonicApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant
import java.time.LocalDateTime

/** Backup (#452) as docs/design/backup.md draws it, and what its rows and buttons do. Every value is made up. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class BackupPictureTests {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val now = FakeNow(inRange())

    /** Five past two last night, by Now's clock. */
    private val night: LocalDateTime = Instant.ofEpochMilli(now.state.nowMs).atZone(now.state.zone).toLocalDate().atTime(2, 5)
    private val inUse = FakeBackup.inUse(night)

    @Test fun settings() { open(inUse); gear(); shot("settings") }
    @Test fun settingsFailed() { open(inUse.copy(last = night.minusDays(3), failed = true)); gear(); shot("settings-failed") }
    @Test fun first() { page(BackupState()); shot("first") }
    @Test fun inUse() { page(inUse); shot("in-use") }
    @Test fun ask() { page(inUse); restore(1); shot("ask", screen = true) }
    @Test fun noFolder() { page(inUse.copy(last = night.minusDays(3), failed = true, copies = null, trouble = BackupTrouble.NO_FOLDER)); shot("no-folder") }
    @Test fun failed() { page(inUse.copy(last = night.minusDays(3), failed = true, copies = inUse.copies!!.drop(3), trouble = BackupTrouble.NOT_BACKED_UP)); shot("failed") }
    @Test fun backingUp() { page(inUse.copy(backingUp = true)); shot("backing-up") }
    @Test fun backingUpFirst() { page(BackupState("Harmonic", everyDay = true, copies = emptyList(), backingUp = true)); shot("backing-up-first") }
    @Test fun restoring() { page(inUse.copy(restoring = true)); shot("restoring") }

    /** The app opens on Backup by itself at the start after a restore. */
    @Test
    fun restored() {
        open(inUse.copy(restored = night.minusDays(1)))
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(600)
        shot("restored")
    }

    @Test
    fun settingsSaysTheLastBackup() {
        val backup = open(BackupState())
        gear()
        fun says(words: String, state: BackupState) { rule.runOnIdle { backup.state = state }; rule.onNodeWithText(words).assertExists() }
        rule.onNodeWithText("Off").assertExists()
        says("2:05 AM", inUse)
        val day = java.time.format.DateTimeFormatter.ofPattern("MMM d", java.util.Locale.US).format(night.minusDays(2))
        says(day, inUse.copy(last = night.minusDays(2)))
        says("Last $day", inUse.copy(last = night.minusDays(2), failed = true))
        says("Not backed up", inUse.copy(last = null, failed = true))
        says("Off", inUse.copy(everyDay = false))
    }

    /** On Android 10 and earlier. */
    @Test
    fun withNoBackupThereIsNoRow() {
        rule.setContent { HarmonicApp(pump = FakePump(connected()), now = now) }
        gear()
        rule.onNodeWithText("Glossary").assertExists()
        assertEquals(0, rule.onAllNodesWithText("Backup").fetchSemanticsNodes().size)
    }

    @Test
    fun aCopyIsRestoredOnlyWhenHeSaysSoTwice() {
        val backup = page(inUse)
        restore(1)
        rule.onNodeWithText("Cancel").performClick()
        rule.waitForIdle()
        assertFalse(backup.asked.any { "restore" in it })
        restore(1)
        rule.onAllNodes(hasText("Restore") and hasClickAction()).onLast().performClick()
        rule.waitForIdle()
        assertEquals("restore 1", backup.asked.last())
    }

    @Test
    fun chooseFolderOpensAndroidsPicker() {
        val backup = page(BackupState())
        rule.onNodeWithText("Choose folder").performClick()
        rule.waitForIdle()
        val asked = shadowOf(rule.activity).nextStartedActivityForResult
        assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE, asked.intent.action)
        rule.runOnUiThread { shadowOf(rule.activity).receiveResult(asked.intent, Activity.RESULT_OK, Intent().setData(Uri.parse("content://made.up/tree/1"))) }
        rule.waitForIdle()
        assertEquals("content://made.up/tree/1", backup.asked.last())
    }

    @Test
    fun theButtonAndTheSwitchDoWhatTheySay() {
        val backup = page(inUse.copy(everyDay = false))
        rule.onNodeWithText("Back up now").performClick()
        assertEquals("back up", backup.asked.last())
        rule.onNodeWithText("Every day").performClick()
        rule.onNodeWithText("Every day").assertIsOn()
        rule.runOnIdle { backup.state = backup.state.copy(backingUp = true) }
        rule.onNodeWithText("Backing up").assertIsNotEnabled()
        assertEquals(0, rule.onAllNodes(hasText("Restore") and hasClickAction()).fetchSemanticsNodes().size)
    }

    private fun open(state: BackupState) = FakeBackup(state).also { rule.setContent { HarmonicApp(pump = FakePump(connected()), now = now, backup = it) } }
    private fun page(state: BackupState) = open(state).also { gear(); tap("Backup") }

    private fun gear() {
        rule.onNodeWithContentDescription("Settings").performClick()
        settle()
    }

    private fun restore(copy: Int) {
        rule.onAllNodes(hasText("Restore") and hasClickAction())[copy].performClick()
        settle()
    }

    private fun tap(words: String) {
        rule.onNodeWithText(words).performClick()
        settle()
    }

    private fun settle() {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(600)
    }

    private fun shot(name: String, screen: Boolean = false) {
        val path = "src/test/snapshots/roborazzi/BackupPictureTests/$name.png"
        File(path).parentFile?.mkdirs()
        rule.picture(path, screen = screen, asked = Locked)
    }

    private companion object {
        /** The sentences docs/design/backup.md allows. */
        val Locked = Regex("Restore this backup\\?|Every day, Harmonic saves your history .*|Passwords, keys and the pump's pairing are left out.*|The history and settings on this phone go back to .*|Harmonic then restarts and gets newer records .*|Restored .* AM\\.")
    }
}
