package com.harmonichq.ui.snapshots

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.connected
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.settings.FakeRecords
import com.harmonichq.ui.settings.RecordsState
import com.harmonichq.ui.shell.HarmonicApp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant
import java.time.LocalDateTime

/** Records server (#438) as docs/design/records-page.md draws it, and what its row and buttons do. Every value is made up. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class RecordsPictureTests {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val now = FakeNow(inRange())
    private val night: LocalDateTime = Instant.ofEpochMilli(now.state.nowMs).atZone(now.state.zone).toLocalDate().atTime(2, 5)
    private val connected = RecordsState("records.example.com", last = night)

    @Test fun settings() { open(connected); gear(); shot("settings") }
    @Test fun settingsLate() { open(connected.copy(last = night.minusDays(3), late = true)); gear(); shot("settings-late") }
    @Test fun first() { page(RecordsState()); shot("first") }
    @Test fun notFound() { page(RecordsState(trouble = "Can't reach the server")); shot("not-found") }
    @Test fun inUse() { page(connected); shot("in-use") }
    @Test fun late() { page(connected.copy(last = night.minusDays(3), late = true, trouble = "Can't reach the server")); shot("late") }
    @Test fun ended() { page(connected.copy(ended = true, trouble = "Not connected. Scan a new code.")); shot("ended") }

    @Test
    fun settingsSaysWhetherTheCopyIsKept() {
        val records = open(RecordsState())
        gear()
        fun says(words: String, state: RecordsState) { rule.runOnIdle { records.state = state }; rule.onNodeWithText(words).assertExists() }
        says("Not set up", RecordsState())
        says("Connected", connected.copy(last = null))
        says("2:05 AM", connected)
        says("Not connected", connected.copy(ended = true))
        says("Nothing sent", connected.copy(last = null, late = true))
        says("Last ${java.time.format.DateTimeFormatter.ofPattern("MMM d", java.util.Locale.US).format(night.minusDays(3))}", connected.copy(last = night.minusDays(3), late = true))
    }

    @Test
    fun theButtonsDoWhatTheySay() {
        val records = page(RecordsState())
        tap("Scan code")
        rule.runOnIdle { records.state = RecordsState(connecting = true) }
        rule.onNodeWithText("Connecting").assertIsNotEnabled()
        rule.runOnIdle { records.state = connected }
        tap("Sync now")
        rule.runOnIdle { records.state = connected.copy(syncing = true) }
        rule.onNodeWithText("Syncing").assertIsNotEnabled()
        tap("Disconnect")
        assertEquals(listOf("scan", "sync", "disconnect"), records.asked)
    }

    private fun open(state: RecordsState) = FakeRecords(state).also { rule.setContent { HarmonicApp(pump = FakePump(connected()), now = now, records = it) } }
    private fun page(state: RecordsState) = open(state).also { gear(); tap("Records server") }

    private fun gear() {
        rule.onNodeWithContentDescription("Settings").performClick()
        settle()
    }

    private fun tap(words: String) {
        rule.onNodeWithText(words).performScrollTo().performClick()
        settle()
    }

    private fun settle() {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(600)
    }

    private fun shot(name: String) {
        val path = "src/test/snapshots/roborazzi/RecordsPictureTests/$name.png"
        File(path).parentFile?.mkdirs()
        rule.picture(path, asked = Allowed)
    }

    private companion object {
        /** The sentences docs/design/records-page.md allows. */
        val Allowed = Regex("Keeps an up-to-date copy of your history.*|Run \"records pair\" on the server, then scan the code\\.|Not connected\\. Scan a new code\\.")
    }
}
