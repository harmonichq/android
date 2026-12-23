package com.harmonichq.ui.snapshots

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.ui.components.BackTopBar
import com.harmonichq.ui.components.Badge
import com.harmonichq.ui.components.BottomBar
import com.harmonichq.ui.components.ButtonKind
import com.harmonichq.ui.components.CardRow
import com.harmonichq.ui.components.HarmonicButton
import com.harmonichq.ui.components.HarmonicCard
import com.harmonichq.ui.components.HarmonicPanel
import com.harmonichq.ui.components.Tab
import com.harmonichq.ui.components.TopBar
import com.harmonichq.ui.dexcom.DexcomAccount
import com.harmonichq.ui.dexcom.DexcomPage
import com.harmonichq.ui.dexcom.FakeDexcom
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.NowState
import com.harmonichq.ui.pump.BeforeYouPairPage
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.pump.Made
import com.harmonichq.ui.pump.PairPumpPage
import com.harmonichq.ui.pump.Pairing
import com.harmonichq.ui.pump.PumpStatus
import com.harmonichq.ui.settings.GlossaryPage
import com.harmonichq.ui.settings.ServiceState
import com.harmonichq.ui.settings.SettingsStatus
import com.harmonichq.ui.settings.SuggestionSettings
import com.harmonichq.ui.settings.SuggestionsLink
import com.harmonichq.ui.settings.FakePreBolusTarget
import com.harmonichq.ui.settings.FakeSuggestions
import com.harmonichq.ui.settings.PreBolusTargetPage
import com.harmonichq.ui.shell.HarmonicApp
import com.harmonichq.ui.tandemsource.FakeTandemSource
import com.harmonichq.ui.tandemsource.TandemSourceAccount
import com.harmonichq.ui.tandemsource.TandemSourcePage
import com.harmonichq.ui.tandemsource.UploadFailure
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicIcons
import com.harmonichq.ui.theme.HarmonicTheme
import com.harmonichq.ui.theme.HarmonicType
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant
import com.harmonichq.glucose.NewestReadings
import com.harmonichq.glucose.sensor.PairResult
import com.harmonichq.glucose.sensor.Pairing as SensorPairing
import com.harmonichq.glucose.sensor.PairingStage
import com.harmonichq.glucose.sensor.SensorState
import com.harmonichq.ui.glucose.FakeGlucose
import com.harmonichq.ui.glucose.PairSensorPage
import com.harmonichq.ui.now.NOW_MS

/**
 * Pictures of the shell and each shared part, at the design's 360 x 780 dp, dark.
 * xhdpi makes each picture 720 x 1560, the same size as one phone in `mockups/now/`.
 * Every number in them is made up.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class HarmonicPictureTests {
    private companion object {
        const val MIN = 60_000L
    }

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val badges = mapOf(Tab.Day to Badge.Count(1), Tab.Devices to Badge.Alert)

    // The shell: each tab, and Settings.
    @Test fun shell_now() = shell()
    @Test fun shell_day() = shell("Day, 1 waiting")
    @Test fun shell_insights() = shell("Insights")
    @Test fun shell_overview() = shell("Overview")
    @Test fun shell_devices() = shell("Devices, needs attention")
    @Test fun shell_settings() = shell("Settings")
    /** A wide window, such as the phone turned sideways: the tabs move to a rail. */
    @Config(qualifiers = "w800dp-h360dp-land-night-xhdpi")
    @Test fun shell_wide() = shell("Day, 1 waiting")
    @Test fun shell_noBadges() = picture {
        HarmonicApp(pump = FakePump(Made.connected))
    }

    // Devices, as dv2-sensor-first, dv2-states and dv2-more draw it, at Now's made-up 2:30.
    @Test fun devices_usual() = devices(Made.at(NOW_MS).connected, pumpFeeding(SensorState.PAIRED, lastAgo = 18))
    @Test fun devices_scrolledToEnd() = devices(Made.at(NOW_MS).connected, pumpFeeding(SensorState.PAIRED, lastAgo = 18)) {
        rule.onNode(hasScrollAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 10_000f) }
    }
    @Test fun devices_pumpNotConnected() =
        devices(Made.at(NOW_MS).notConnected, FakeGlucose(NewestReadings(ago(12), null, ago(2)), SensorState.PAIRED, ago(2).timeMs))
    /** Never paired, neither device: nothing reported yet. */
    @Test fun devices_firstRun() = devices(PumpStatus(), FakeGlucose(sensor = SensorState.OFF))
    @Test fun devices_alert() = devices(Made.at(NOW_MS).lowInsulin, pumpFeeding(SensorState.PAIRED, lastAgo = 18))
    @Test fun devices_sensorEnded() = devices(
        Made.at(NOW_MS).connected.copy(sensorEnds = Instant.ofEpochMilli(NOW_MS - 2 * 60 * MIN)),
        pumpFeeding(SensorState.ENDED),
    )
    @Test fun devices_couldNotConnectShareFeeding() = minuteAgoShare().let { share ->
        devices(Made.at(NOW_MS).notConnected, FakeGlucose(FakeGlucose.newest(share), SensorState.COULD_NOT_CONNECT))
    }
    @Test fun devices_noSensor() = devices(Made.at(NOW_MS).connected, pumpFeeding(SensorState.OFF))
    @Test fun devices_noKeys() = devices(Made.at(NOW_MS).connected, pumpFeeding(SensorState.NO_KEYS))
    @Test fun devices_forgetDialog() = devices(Made.at(NOW_MS).connected, pumpFeeding(SensorState.PAIRED, lastAgo = 18), screen = true) {
        rule.onNodeWithText("Forget sensor").performClick()
    }
    // No frame: the lock's Connection words; the nearest frames are dv2-states' Sensor ended and dv2-sensor-first's Usual.
    @Test fun devices_sensorNotFound() = devices(Made.at(NOW_MS).connected, pumpFeeding(SensorState.NOT_FOUND))
    @Test fun devices_bluetoothOff() = devices(Made.at(NOW_MS).connected, pumpFeeding(SensorState.BLUETOOTH_OFF))
    @Test fun devices_bluetoothNotAllowed() = devices(Made.at(NOW_MS).connected, pumpFeeding(SensorState.NO_PERMISSION))
    @Test fun devices_warmingUp() = devices(Made.at(NOW_MS).connected, pumpFeeding(SensorState.WARMING_UP))
    @Test fun devices_noneYet() = devices(Made.at(NOW_MS).connected, pumpFeeding(SensorState.PAIRED, lastAgo = null))

    // Before you pair and Pair pump, as m3-before.png and m2-pair.png draw them, and the settled states.
    @Test fun pair_before() = page { BeforeYouPairPage(onBack = {}, onNext = {}) }
    @Test fun pair_code() = pair(Pairing.Ready, "417")
    @Test fun pair_codeDidNotWork() = pair(Pairing.CodeDidNotWork)
    @Test fun pair_connecting() = pair(Pairing.Connecting)
    @Test fun pair_couldNotConnect() = pair(Pairing.CouldNotConnect)
    @Test fun pair_longCode() = pair(Pairing.Ready, "A1B2C3D4E5", long = true)

    // Settings, as s1-settings.png and dv2-settings draw it with Dexcom Share first, when one stops, and as
    // the app shows it today: Watch hidden until A6 wires it up.
    @Test fun settings_working() = settings(SettingsStatus(ServiceState.Working("Connected")), FakeDexcom.signedIn(minutesAgo = 8), FakeTandemSource.synced())
    @Test fun settings_stopped() = settings(SettingsStatus(ServiceState.Working("Connected")), FakeDexcom.signedIn(minutesAgo = 8), FakeTandemSource.synced(UploadFailure.CantReach))
    @Test fun settings_today() = settings(SettingsStatus(), DexcomAccount.SignedOut())
    // dv2-settings: Settings afterwards, and Dexcom Share refused.
    @Test fun settings_dexcomShare() = settings(SettingsStatus(ServiceState.Working("Connected")), FakeDexcom.signedIn(minutesAgo = 8), FakeTandemSource.synced(), FakeSuggestions(SuggestionSettings(boluses = true, carbs = true)))
    @Test fun settings_dexcomShareWrongPassword() = settings(SettingsStatus(ServiceState.Working("Connected")), DexcomAccount.WrongPassword(FakeDexcom.USERNAME), FakeTandemSource.synced())
    // No frame: the lock's row words; the nearest is dv2-settings' Dexcom Share refused.
    @Test fun settings_dexcomShareAccountLocked() = settings(SettingsStatus(ServiceState.Working("Connected")), DexcomAccount.AccountLocked(FakeDexcom.USERNAME), FakeTandemSource.synced())
    @Test fun settings_dexcomShareSignInRefused() = settings(SettingsStatus(ServiceState.Working("Connected")), DexcomAccount.SignInRefused(FakeDexcom.USERNAME), FakeTandemSource.synced())
    @Test fun settings_dexcomShareReadingsStopped() =
        settings(SettingsStatus(ServiceState.Working("Connected")), FakeDexcom.signedIn(minutesAgo = 20).copy(readingsStopped = true), FakeTandemSource.synced())
    @Test fun settings_dexcomShareNoneYet() =
        settings(SettingsStatus(ServiceState.Working("Connected")), DexcomAccount.SignedIn(FakeDexcom.USERNAME, lastReading = null), FakeTandemSource.synced())

    // Pair sensor, as gs2-pair-1 to -3 draw it, with the made-up code 4172.
    @Test fun pairSensor_entry() = pairSensor(FakeGlucose(), typed = "41")
    @Test fun pairSensor_entryNoDexcomApp() = pairSensor(FakeGlucose(dexcomAppInstalled = false))
    @Test fun pairSensor_looking() = pairSensor(FakeGlucose(pairing = SensorPairing(NOW_MS - 2 * MIN, PairingStage.LOOKING, null)))
    @Test fun pairSensor_waitingForApproval() = pairSensor(FakeGlucose(pairing = SensorPairing(NOW_MS - 4 * MIN, PairingStage.WAITING_FOR_APPROVAL, null)))
    @Test fun pairSensor_checkingCode() = pairSensor(FakeGlucose(pairing = SensorPairing(NOW_MS - 4 * MIN, PairingStage.CHECKING_CODE, null)))
    @Test fun pairSensor_codeDidNotWork() = pairSensor(ended(PairResult.WRONG_CODE), typed = FakeGlucose.CODE)
    @Test fun pairSensor_notFound() = pairSensor(ended(PairResult.NOT_FOUND), typed = FakeGlucose.CODE)
    @Test fun pairSensor_couldNotPair() = pairSensor(ended(PairResult.COULD_NOT_PAIR), typed = FakeGlucose.CODE)
    @Test fun pairSensor_bluetoothOff() = pairSensor(ended(PairResult.BLUETOOTH_OFF), typed = FakeGlucose.CODE)
    @Test fun pairSensor_bluetoothNotAllowed() = pairSensor(ended(PairResult.NO_PERMISSION), typed = FakeGlucose.CODE)

    // Dexcom Share, as dx1-dexcom.png and gs2-share draw it: signed out, signed in, and a refused password.
    @Test fun dexcom_signedOut() = dexcom(FakeDexcom()) {
        rule.onNodeWithContentDescription("Username").performTextInput(FakeDexcom.USERNAME)
        rule.onNodeWithContentDescription("Password").performTextInput("made-up-1")
        // Leave no box focused, as the picture draws them.
        rule.runOnIdle { focus.clearFocus() }
    }
    @Test fun dexcom_signedIn() = dexcom(FakeDexcom(FakeDexcom.signedIn()))
    @Test fun dexcom_wrongPassword() = dexcom(FakeDexcom(DexcomAccount.WrongPassword(FakeDexcom.USERNAME)))
    /** Readings stopped coming: the last one's age in amber, on the page and on the Settings row. */
    @Test fun dexcom_readingsStopped() = dexcom(FakeDexcom(FakeDexcom.signedIn(minutesAgo = 20).copy(readingsStopped = true)))
    // The two other refusals, in the place of "Wrong password".
    @Test fun dexcom_accountLocked() = dexcom(FakeDexcom(DexcomAccount.AccountLocked(FakeDexcom.USERNAME)))
    @Test fun dexcom_signInRefused() = dexcom(FakeDexcom(DexcomAccount.SignInRefused(FakeDexcom.USERNAME)))

    // Tandem Source, built as the Dexcom page is: signed out, signed in, a failed upload, a refused password.
    @Test fun tandemSource_signedOut() = tandemSource(FakeTandemSource()) {
        rule.onNodeWithContentDescription("Email").performTextInput(FakeTandemSource.EMAIL)
        rule.onNodeWithContentDescription("Password").performTextInput("made-up-1")
        rule.runOnIdle { focus.clearFocus() }
    }
    @Test fun tandemSource_signedIn() = tandemSource(FakeTandemSource(FakeTandemSource.synced()))
    @Test fun tandemSource_uploadsOff() = tandemSource(FakeTandemSource(FakeTandemSource.synced().copy(uploads = false)))
    @Test fun tandemSource_uploadFailed() = tandemSource(FakeTandemSource(FakeTandemSource.synced(UploadFailure.CantReach)))
    @Test fun tandemSource_wrongPassword() = tandemSource(FakeTandemSource(TandemSourceAccount.WrongPassword(FakeTandemSource.EMAIL)))
    @Test fun settings_tandemSourceOff() = settings(SettingsStatus(), FakeDexcom.signedIn(minutesAgo = 8), FakeTandemSource.synced().copy(uploads = false))
    @Test fun settings_glossary() = page { GlossaryPage(onBack = {}) }

    // The shared parts, each on a 360 x 780 dark screen where it sits.
    @Test fun part_topBars() = part {
        TopBar("Now", onSettings = {})
        BackTopBar("Settings", onBack = {})
    }

    @Test fun part_bottomBar() = part {
        Spacer(Modifier.weight(1f))
        BottomBar(selected = Tab.Now, onSelect = {})
        Spacer(Modifier.height(24.dp))
        BottomBar(selected = Tab.Day, onSelect = {}, badges = mapOf(Tab.Day to Badge.Count(1), Tab.Devices to Badge.Alert))
        Spacer(Modifier.height(24.dp))
        BottomBar(selected = Tab.Devices, onSelect = {}, badges = mapOf(Tab.Insights to Badge.Count(12), Tab.Devices to Badge.Alert))
    }

    @Test fun part_buttons() = part {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                HarmonicButton("Bolus", onClick = {}, icon = HarmonicIcons.Drop, modifier = Modifier.weight(1f))
                HarmonicButton("Log carbs", onClick = {}, kind = ButtonKind.Secondary, icon = HarmonicIcons.Carbs, iconTint = HarmonicColors.Meal, modifier = Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                HarmonicButton("Bolus", onClick = {}, icon = HarmonicIcons.Drop, enabled = false, modifier = Modifier.weight(1f))
                HarmonicButton("Log carbs", onClick = {}, kind = ButtonKind.Secondary, icon = HarmonicIcons.Carbs, iconTint = HarmonicColors.Meal, modifier = Modifier.weight(1f))
            }
            HarmonicButton("Cancel bolus", onClick = {}, kind = ButtonKind.Stop, icon = HarmonicIcons.Close, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                HarmonicButton("Next", onClick = {}, modifier = Modifier.weight(1f))
                HarmonicButton("Log", onClick = {}, kind = ButtonKind.Meal, modifier = Modifier.weight(1f))
            }
        }
    }

    @Test fun part_cards() = part {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 60.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            HarmonicCard {
                CardRow("Dexcom", onClick = {}, value = "3 min ago")
                CardRow("Watch", onClick = {}, value = "Connected", divider = true)
                CardRow("Tandem Source", onClick = {}, value = "Not synced", valueColor = HarmonicColors.Amber, divider = true)
            }
            HarmonicCard {
                CardRow("Glossary", onClick = {})
                CardRow("Send a problem report", onClick = {}, divider = true)
            }
        }
    }

    @Test fun part_panel() = picture {
        HarmonicTheme {
            Box(Modifier.fillMaxSize().background(HarmonicColors.Canvas)) {
                Column {
                    TopBar("Now", onSettings = {})
                    Text("142", style = HarmonicType.Title.copy(fontSize = 76.sp), modifier = Modifier.padding(horizontal = 20.dp))
                }
                HarmonicPanel(visible = true, title = "Log carbs", onClose = {}) {
                    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f).background(HarmonicColors.Rail, RoundedCornerShape(16.dp))) {
                            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                                Text("Carbs", style = HarmonicType.Secondary)
                                Text("20 g", style = HarmonicType.Title.copy(fontSize = 34.sp))
                            }
                        }
                        HarmonicButton("Log", onClick = {}, kind = ButtonKind.Meal)
                    }
                }
            }
        }
    }

    @Test fun part_badges() = part {
        Row(Modifier.padding(20.dp).padding(top = 60.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            com.harmonichq.ui.components.BadgeDot(Badge.Count(1))
            com.harmonichq.ui.components.BadgeDot(Badge.Count(12))
            com.harmonichq.ui.components.BadgeDot(Badge.Alert)
        }
    }

    private fun pair(pairing: Pairing, typed: String = "", long: Boolean = false) {
        rule.setContent {
            HarmonicTheme {
                Box(Modifier.fillMaxSize().background(HarmonicColors.Canvas)) {
                    PairPumpPage(pairing, onBack = {}, onCode = { _, _ -> }, onTryAgain = {})
                }
            }
        }
        if (long) rule.onNodeWithText("16-character code").performClick()
        if (typed.isNotEmpty()) rule.onNodeWithContentDescription("Code").performTextInput(typed)
        save()
    }

    /** Settings with its Suggestions row. */
    @Test fun settings_suggestions() = settings(SettingsStatus(ServiceState.Working("Connected")), FakeDexcom.signedIn(minutesAgo = 8), FakeTandemSource.synced(), FakeSuggestions(SuggestionSettings(boluses = true, carbs = true)))
    /** Settings → Pre-bolus target: its one row, 80 mg/dL as it starts. */
    @Test fun settings_preBolusTarget() = page { PreBolusTargetPage(FakePreBolusTarget(), onBack = {}) }

    /** 20 typed, which is not kept: the range in amber (#310). */
    @Test fun settings_preBolusTargetOutside() {
        rule.setContent { HarmonicTheme { Box(Modifier.fillMaxSize().background(HarmonicColors.Canvas)) { PreBolusTargetPage(FakePreBolusTarget(), onBack = {}) } } }
        rule.onNodeWithContentDescription("Pre-bolus target").performTextClearance()
        rule.onNodeWithContentDescription("Pre-bolus target").performTextInput("20")
        save()
    }

    /** Settings, with Dexcom Share's account [dexcom] at Now's clock. */
    private fun settings(status: SettingsStatus, dexcom: DexcomAccount, tandemSource: TandemSourceAccount? = null, suggestions: SuggestionsLink? = null) {
        val nowMs = Instant.now().toEpochMilli()
        rule.setContent {
            HarmonicApp(
                pump = FakePump(Made.connected),
                now = FakeNow(NowState(nowMs = nowMs)),
                dexcom = FakeDexcom(dexcom),
                tandemSource = tandemSource?.let { FakeTandemSource(it) },
                suggestions = suggestions,
                preBolusTarget = FakePreBolusTarget(),
                settings = { status },
            )
        }
        rule.onNodeWithContentDescription("Settings").performClick()
        save()
    }

    private lateinit var focus: androidx.compose.ui.focus.FocusManager

    /** A made-up reading [minutesAgo] before Now's made-up 2:30. */
    private fun ago(minutesAgo: Long) = FakeGlucose.reading(NOW_MS, minutesAgo)

    /** The pump feeding, its reading 3 min old, and the Sensor row in [sensor], its last reading [lastAgo] minutes old. */
    private fun pumpFeeding(sensor: SensorState, lastAgo: Long? = 18) =
        FakeGlucose(NewestReadings(ago(3), null, ago(3)), sensor, lastAgo?.let { ago(it).timeMs })

    private fun minuteAgoShare() = DexcomAccount.SignedIn(FakeDexcom.USERNAME, Instant.ofEpochMilli(ago(1).timeMs))

    private fun ended(result: PairResult) = FakeGlucose(pairing = SensorPairing(NOW_MS - 11 * MIN, null, result))

    /**
     * The shell at Now's made-up 2:30 with a Day badge, the pump reporting [status] and glucose from
     * [glucose], on the Devices tab; [then] acts before the picture.
     */
    private fun devices(status: PumpStatus, glucose: FakeGlucose, screen: Boolean = false, then: () -> Unit = {}) {
        rule.setContent {
            HarmonicApp(
                badges = mapOf(Tab.Day to Badge.Count(1)),
                pump = FakePump(status),
                glucose = glucose,
                now = FakeNow(NowState(nowMs = NOW_MS)),
            )
        }
        rule.onNode(hasContentDescription("Devices") or hasContentDescription("Devices, needs attention")).performClick()
        then()
        save(screen)
    }

    /** Pair sensor at Now's made-up 2:30, with [typed] typed into the boxes. */
    private fun pairSensor(glucose: FakeGlucose, typed: String = "") {
        rule.setContent {
            HarmonicTheme {
                Box(Modifier.fillMaxSize().background(HarmonicColors.Canvas)) { PairSensorPage(glucose, NOW_MS, onBack = {}) }
            }
        }
        if (typed.isNotEmpty()) rule.onNodeWithContentDescription("Applicator code").performTextInput(typed)
        save()
    }

    private fun dexcom(dexcom: FakeDexcom, then: () -> Unit = {}) {
        rule.setContent {
            focus = androidx.compose.ui.platform.LocalFocusManager.current
            HarmonicTheme {
                Box(Modifier.fillMaxSize().background(HarmonicColors.Canvas)) { DexcomPage(dexcom, java.time.Instant.now(), onBack = {}) }
            }
        }
        then()
        save()
    }

    private fun tandemSource(tandemSource: FakeTandemSource, then: () -> Unit = {}) {
        rule.setContent {
            focus = androidx.compose.ui.platform.LocalFocusManager.current
            HarmonicTheme {
                Box(Modifier.fillMaxSize().background(HarmonicColors.Canvas)) {
                    TandemSourcePage(tandemSource, FakeTandemSource.today(14, 30), onBack = {})
                }
            }
        }
        then()
        save()
    }

    private fun page(content: @Composable () -> Unit) = picture {
        HarmonicTheme {
            Box(Modifier.fillMaxSize().background(HarmonicColors.Canvas)) { content() }
        }
    }

    /** Opens the shell, taps one tab or the gear, and takes its picture. */
    private fun shell(tap: String? = null) {
        rule.setContent { HarmonicApp(badges = badges) }
        if (tap != null) rule.onNodeWithContentDescription(tap).performClick()
        save()
    }

    private fun part(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) = picture {
        HarmonicTheme {
            Column(Modifier.fillMaxSize().background(HarmonicColors.Canvas), content = content)
        }
    }

    private fun picture(content: @Composable () -> Unit) {
        rule.setContent(content)
        save()
    }

    private val Prefixes = listOf("shell_", "part_", "devices_", "pair_", "settings_", "dexcom_", "tandemSource_", "pairSensor_")

    private fun save(screen: Boolean = false) {
        rule.waitForIdle()
        val name = Throwable().stackTrace.first { it.className == javaClass.name && Prefixes.any(it.methodName::startsWith) }.methodName
        val path = "src/test/snapshots/roborazzi/HarmonicPictureTests/$name.png"
        File(path).parentFile?.mkdirs()
        rule.picture(path, definitions = name == "settings_glossary", screen = screen)
    }
}
