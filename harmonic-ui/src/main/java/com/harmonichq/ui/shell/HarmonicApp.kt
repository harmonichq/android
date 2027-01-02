package com.harmonichq.ui.shell

import com.harmonichq.ui.food.FoodScreen
import com.harmonichq.ui.food.FoodPicker
import com.harmonichq.ui.food.FoodPage
import com.harmonichq.ui.food.FoodPanelHost
import com.harmonichq.ui.settings.ServiceState
import com.harmonichq.ui.meals.OneCandyPage
import com.harmonichq.ui.meals.AddCandyPage
import com.harmonichq.ui.meals.CandyPage
import com.harmonichq.ui.meals.MealAccount
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.harmonichq.ui.components.Badge
import com.harmonichq.ui.components.BottomBar
import com.harmonichq.ui.components.LocalGearBadge
import com.harmonichq.ui.components.NavRail
import com.harmonichq.ui.components.Tab
import com.harmonichq.ui.day.DayChartPage
import com.harmonichq.ui.day.DayHost
import com.harmonichq.ui.day.DayLink
import com.harmonichq.ui.day.DayPage
import com.harmonichq.ui.day.DayScreen
import com.harmonichq.ui.dexcom.DexcomLink
import com.harmonichq.ui.dexcom.DexcomPage
import com.harmonichq.ui.dexcom.settingsState
import com.harmonichq.ui.devices.DevicesPage
import com.harmonichq.glucose.sensor.PairResult
import com.harmonichq.ui.glucose.GlucoseLink
import com.harmonichq.ui.glucose.PairSensorPage
import com.harmonichq.ui.insights.BedtimeSwitch
import com.harmonichq.ui.insights.InsightsLink
import com.harmonichq.ui.insights.InsightsModel
import com.harmonichq.ui.insights.basalHeld
import com.harmonichq.ui.insights.InsightsPage
import com.harmonichq.ui.insights.InsightsTab
import com.harmonichq.ui.insights.PatternPage
import com.harmonichq.ui.insights.RoundStart
import com.harmonichq.ui.insights.Setting
import com.harmonichq.ui.insights.SettingPage
import com.harmonichq.ui.insights.SnoozedPage
import com.harmonichq.ui.insights.SourcePage
import com.harmonichq.ui.insights.BasalHeld
import com.harmonichq.ui.insights.ChangePage
import com.harmonichq.ui.insights.FactorReadingsPage
import com.harmonichq.ui.insights.LowsPage
import com.harmonichq.ui.insights.ReadingsPage
import com.harmonichq.ui.insights.Test
import com.harmonichq.ui.insights.TestControl
import com.harmonichq.ui.insights.TestPage
import com.harmonichq.ui.insights.TuningPages
import com.harmonichq.ui.tuning.SlotRound
import com.harmonichq.ui.insights.TuningLink
import com.harmonichq.ui.now.KeepNowCurrent
import com.harmonichq.ui.now.ForecastPage
import com.harmonichq.ui.now.NowLink
import com.harmonichq.ui.now.NowPage
import com.harmonichq.ui.now.NowState
import com.harmonichq.ui.now.NowPanelHost
import com.harmonichq.ui.now.NowPanels
import com.harmonichq.ui.overview.OverviewLink
import com.harmonichq.ui.overview.OverviewPage
import com.harmonichq.ui.pump.BeforeYouPairPage
import com.harmonichq.ui.pump.PairPumpPage
import com.harmonichq.ui.pump.Pairing
import com.harmonichq.ui.pump.PumpLink
import com.harmonichq.ui.settings.BackupLink
import com.harmonichq.ui.settings.BackupPage
import com.harmonichq.ui.settings.GlossaryPage
import com.harmonichq.ui.settings.SettingsPage
import com.harmonichq.ui.settings.PreBolusTargetLink
import com.harmonichq.ui.settings.RecordsLink
import com.harmonichq.ui.settings.RecordsPage
import com.harmonichq.ui.settings.SuggestionsPage
import com.harmonichq.ui.settings.MutePage
import com.harmonichq.ui.settings.SuggestionsLink
import com.harmonichq.ui.settings.SettingsStatus
import com.harmonichq.ui.meals.BarcodeScanner
import com.harmonichq.ui.meals.ClaudeLink
import com.harmonichq.ui.meals.ClaudePage
import com.harmonichq.ui.meals.LocalBarcodeScanner
import com.harmonichq.ui.meals.MealLink
import com.harmonichq.ui.meals.SparkyFitnessPage
import com.harmonichq.ui.settings.settingsState as backupState
import com.harmonichq.ui.settings.settingsState as recordsState
import com.harmonichq.ui.meals.settingsState
import com.harmonichq.ui.tandemsource.TandemSourceLink
import com.harmonichq.ui.tandemsource.TandemSourcePage
import com.harmonichq.ui.tandemsource.settingsState as tandemSourceState
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicTheme
import com.harmonichq.ui.tuning.CarbRatioLink
import com.harmonichq.ui.tuning.CarbRatioPanelHost
import com.harmonichq.ui.tuning.CarbRatioPanels
import com.harmonichq.ui.tuning.CorrectionLink
import com.harmonichq.ui.tuning.CorrectionPanelHost
import com.harmonichq.ui.tuning.CorrectionPanels
import com.harmonichq.ui.tuning.OvernightLink
import com.harmonichq.ui.tuning.OvernightPanelHost
import com.harmonichq.ui.tuning.OvernightPanels
import com.harmonichq.ui.tuning.RoundLink
import com.harmonichq.ui.tuning.bedtimeSwitch
import com.harmonichq.ui.tuning.RoundPanelHost
import com.harmonichq.ui.tuning.RoundPanels
import java.time.Instant

private val NowState.day get() = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()

private const val SETTINGS = "settings"
private const val DEVICES = "devices"
private const val BEFORE_YOU_PAIR = "before-you-pair"
private const val PAIR_PUMP = "pair-pump"
private const val GLOSSARY = "glossary"
private const val BACKUP = "backup"
private const val DEXCOM = "dexcom"
private const val PAIR_SENSOR = "pair-sensor"
private const val DAY_CHART = "day-chart"
private const val SETTING = "tuning-setting/{setting}"
private const val TEST = "tuning-test/{test}"
private const val READINGS = "tuning-readings/{setting}/{minute}"
private const val LOWS = "tuning-lows/{minute}"
private const val FACTOR_READINGS = "tuning-factor-readings"
private const val SOURCE = "tuning-source/{source}"
private const val CHANGE = "tuning-change/{trial}"
private const val SNOOZED = "insights-snoozed"
private const val PATTERN = "insights-pattern/{subject}/{cause}"
/** A pattern's page with no cause chosen. */
private const val ALL = "all"
private const val EVENT_DAY = "insights-day"
private const val EVENT_CHART = "insights-day-chart"
private const val TANDEM_SOURCE = "tandem-source"
private const val SPARKY_FITNESS = "sparky-fitness"
private const val CANDY = "candy"
private const val ADD_CANDY = "candy-add"
private const val ONE_CANDY = "candy/{id}"
private const val CLAUDE = "claude"
private const val RECORDS = "records"
private const val SUGGESTIONS = "suggestions"
private const val MUTE = "suggestions-mute"
private const val FORECAST = "forecast"

/**
 * Harmonic's phone app: its tabs, Home first, and Settings behind the gear. Food is a tab only while [meals] is connected (#431).
 *
 * The tabs sit on a bottom bar, or on a rail from 600 dp wide. Each tab keeps its place
 * when he switches away and back. Back from another tab returns to Home, and Back from Home
 * leaves the app. Settings opens over any tab and Back returns to that tab.
 *
 * [pump] and [glucose] feed Devices, a page opened from Settings and from Home; the gear's "!" follows [pump] only (an
 * alert, or not connected), never the sensor. The Pump section's Connection opens Before you pair, then Pair pump,
 * which returns to Devices once paired. Leaving Pair pump, by Back or by pairing, tells [pump] so.
 * [openPairing] opens Pair pump directly, for a pairing that restarted the app part way. The Sensor
 * section's Connection opens Pair sensor, which returns to Devices once paired and stops the pairing
 * when left by Back. Devices tells every age by Now's clock.
 *
 * [now] feeds Now with [pump], and its panels, which slide up over the tabs too.
 * Now's reading and its "Pump not connected" each open Devices, so Back returns to Now.
 * Its Forecast row, and the suggestion's and Carbs needed's cards, open the Forecast page.
 *
 * [day] feeds Day, its opened chart, its date picker and its Lows and Rises panel; the Day tab
 * counts the questions still to answer.
 * [insights] feeds Insights; its Snoozed opens its page, with Back. A pattern opens its own, and each of its events its day in
 * [day], which leaves the Day tab on the day it shows. So does each setting on its Tuning tab, and that
 * its tests, its readings and its changes.
 * [tuning] feeds them with [insights], and [carbRiseTest] is Start on the carb-rise test, not there without it.
 *
 * [rounds] feeds the carb-rise test (#221): its place in Now's slot, the 1 on Now's tab while it waits for him, and its
 * start panel and report, which [roundPanels] opens over everything.
 *
 * [overnight] feeds the overnight basal round (#223) and its bedtime offer the same way, with its panels in [overnightPanels]; one round runs at a time, so each darkens
 * the others' Start. Its switch is on Basal's page with [askAtBedtime]. It is off until he turns it on, and until then no round is offered.
 *
 * [carbRatio] feeds the carb ratio round (#224) the same way, with its panels in [carbRatioPanels]. Start is on Carb ratio's page
 * once [startsCarbRatio]: without it nothing starts one.
 *
 * [correction] feeds the overnight correction round (#225) and its bedtime offer the same way, with its panels in [correctionPanels]. Its switch is on Correction factor's page with
 * [askAtBedtime] too, off until he turns it on, and dark until two overnight tests say that the overnight basal holds. Of two offers the overnight basal's stands.
 * From any round's last step until the pump says Control-IQ is on, Bolus says what it is.
 *
 * [overview] feeds Overview with the engine's answers for each window.
 *
 * Settings reads [settings] when it opens and each time the app comes back to it. Its Dexcom Share
 * row, shown with [dexcom], reads Share's newest reading's age or the account's state and
 * opens the Dexcom Share page. Its Tandem Source
 * row follows [tandemSource] the same way, its SparkyFitness row [meals], which Bolus and Log carbs put a meal together through, with [scanner] for its barcodes, its Claude row [claude], which finds past meals in his words there and shows only while SparkyFitness is connected, its Records server row [records] (#438), its Suggestions row [suggestions], and its Pre-bolus target row [preBolusTarget]. All tell time by Now's clock. Its Backup row, shown with [backup], opens his backups (#452), which open by themselves at the start after a restore. Its Glossary opens the glossary; Send a problem report calls
 * [onProblemReport]. [onTab] hears which tab is on screen (the Day chart counts as Day; a page of
 * no tab, such as Settings, is null).
 *
 * Opening a page slides it in from the right over the page it opens from, and Back slides it out
 * the same way, following his finger on predictive back. Switching tabs fades one into the other.
 */
@Composable
fun HarmonicApp(
    openPairing: Boolean = false,
    badges: Map<Tab, Badge> = emptyMap(),
    pump: PumpLink = PumpLink.None,
    now: NowLink = NowLink.None,
    day: DayLink = DayLink.None,
    overview: OverviewLink = OverviewLink.None,
    insights: InsightsLink = InsightsLink.None,
    tuning: TuningLink = TuningLink.None,
    carbRiseTest: RoundStart? = null,
    dexcom: DexcomLink? = null,
    glucose: GlucoseLink = GlucoseLink.None,
    tandemSource: TandemSourceLink? = null,
    meals: MealLink? = null,
    claude: ClaudeLink? = null,
    records: RecordsLink? = null,
    scanner: BarcodeScanner = LocalBarcodeScanner.current,
    suggestions: SuggestionsLink? = null,
    preBolusTarget: PreBolusTargetLink? = null,
    backup: BackupLink? = null,
    rounds: RoundLink = RoundLink.None,
    roundPanels: RoundPanels = remember(rounds) { RoundPanels.of(rounds) },
    overnight: OvernightLink = OvernightLink.None,
    overnightPanels: OvernightPanels = remember(overnight) { OvernightPanels.of(overnight) },
    askAtBedtime: Boolean = false,
    carbRatio: CarbRatioLink = CarbRatioLink.None,
    carbRatioPanels: CarbRatioPanels = remember(carbRatio) { CarbRatioPanels.of(carbRatio) },
    startsCarbRatio: Boolean = false,
    correction: CorrectionLink = CorrectionLink.None,
    correctionPanels: CorrectionPanels = remember(correction) { CorrectionPanels.of(correction) },
    settings: () -> SettingsStatus = { SettingsStatus() },
    onProblemReport: () -> Unit = {},
    onTab: (Tab?) -> Unit = {},
    navController: NavHostController = rememberNavController(),
) {
    val activity = LocalContext.current as? ComponentActivity
    // Draw edge to edge behind see-through system bars, with light icons on the dark canvas.
    DisposableEffect(activity) {
        activity?.enableEdgeToEdge(statusBarStyle = DarkBars, navigationBarStyle = DarkBars)
        onDispose {}
    }
    LaunchedEffect(openPairing) {
        if (openPairing && navController.currentDestination?.route != PAIR_PUMP) {
            navController.navigate(DEVICES)
            navController.navigate(PAIR_PUMP)
        }
    }
    LaunchedEffect(backup) {
        if (backup?.state?.restored != null && navController.currentDestination?.route != BACKUP) {
            navController.navigate(SETTINGS)
            navController.navigate(BACKUP)
        }
    }

    HarmonicTheme {
        val entry by navController.currentBackStackEntryAsState()
        val route = entry?.destination?.route
        // A setting, all it opens, Snoozed, a pattern and its event's day sit inside Insights, under its tab bar (u2-open, u3-more).
        val tab = Tab.entries.firstOrNull { it.name == route } ?: Tab.Insights.takeIf { route in InTuning || route in listOf(SNOOZED, PATTERN, EVENT_DAY) }
        // The tab on screen, the Day chart and an event's day counting as Day, for the engine to compute for first.
        val shownTab = if (route in listOf(DAY_CHART, EVENT_DAY, EVENT_CHART)) Tab.Day else tab
        LaunchedEffect(shownTab) { onTab(shownTab) }
        val wide = LocalConfiguration.current.screenWidthDp >= 600
        val questions = day.state.prompts.count { it.answer == null }
        val dayShown = if (questions > 0) badges + (Tab.Day to Badge.Count(questions)) else badges
        val shown = if (rounds.state.waiting || overnight.state.waiting || carbRatio.state.waiting || correction.state.waiting) dayShown + (Tab.Now to Badge.Count(1)) else dayShown
        val dayScreen = remember(day) { DayScreen() }
        val foodScreen = remember(meals) { FoodScreen() }
        val onSelect: (Tab) -> Unit = {
            if (it == Tab.Food) foodScreen.toToday()
            navController.selectTab(it)
        }
        val foodOn = meals?.account is MealAccount.Connected
        var eventDay by rememberSaveable(stateSaver = DayScreen.Saver) { mutableStateOf(DayScreen()) }
        // Kept while the app runs, also once Back has left Insights.
        var insightsTab by rememberSaveable { mutableStateOf(InsightsTab.Patterns) }
        var startedInTuning by rememberSaveable { mutableStateOf(false) }
        val panels = remember(now, pump, roundPanels, overnightPanels, carbRatioPanels, correctionPanels, meals, claude) { NowPanels.of(now, pump, listOf(roundPanels, overnightPanels, carbRatioPanels, correctionPanels), meals ?: MealLink.None, claude ?: ClaudeLink.None) }
        // Disconnected while the app ran, or while an earlier process of it did. A saved login still being read at the start is not that.
        var foodGone by rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(panels, foodOn) {
            panels.food.follow(foodOn)
            foodGone = !foodOn && (foodGone || panels.food.gone)
        }
        Box(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxSize().background(HarmonicColors.Canvas)) {
                if (tab != null && wide) NavRail(selected = tab, badges = shown, onSelect = onSelect, food = foodOn)
                Column(Modifier.weight(1f)) {
                    CompositionLocalProvider(LocalGearBadge provides Badge.Alert.takeIf { pump.status.needs != null }) { Box(Modifier.weight(1f)) {
                        val motion = MaterialTheme.motionScheme
                        NavHost(
                            navController,
                            startDestination = Tab.Now.name,
                            enterTransition = { enter(motion) },
                            exitTransition = { exit(motion) },
                            popEnterTransition = { enter(motion) },
                            popExitTransition = { exit(motion) },
                        ) {
                            val onSettings = { navController.navigate(SETTINGS) }
                            val onDevices = { navController.navigate(DEVICES) { launchSingleTop = true } }
                            Tab.entries.forEach { t ->
                                page(t.name) {
                                    when (t) {
                                        Tab.Now -> NowPage(
                                            now, pump, panels, onSettings, onDevices = onDevices,
                                            onForecast = { navController.navigate(FORECAST) },
                                        )
                                        Tab.Day -> DayPage(day, dayScreen, onSettings, onChart = { navController.navigate(DAY_CHART) })
                                        Tab.Food -> {
                                            FoodPage(foodScreen, now, meals ?: MealLink.None, foodOn, panels, onSettings)
                                            LaunchedEffect(foodGone) { if (foodGone) navController.popBackStack(Tab.Now.name, inclusive = false) }
                                        }
                                        Tab.Overview -> OverviewPage(overview, onSettings)
                                        Tab.Insights -> InsightsPage(
                                            insights, tuning, insightsTab, onTab = { insightsTab = it },
                                            onSettings, onSetting = { navController.navigate("tuning-setting/${it.name}") }, onSnoozed = { navController.navigate(SNOOZED) },
                                            onPattern = { subject, cause -> navController.navigate("insights-pattern/${Uri.encode(subject)}/${cause ?: ALL}") },
                                        )
                                    }
                                }
                            }
                            page(FORECAST) { ForecastPage(now, panels, onBack = { navController.popBackStack() }) }
                            page(DEVICES) {
                                KeepNowCurrent(now)
                                DevicesPage(
                                    pump, glucose, Instant.ofEpochMilli(now.state.nowMs), onBack = { navController.popBackStack() },
                                    onPairPump = { navController.navigate(BEFORE_YOU_PAIR) },
                                    onPairSensor = { navController.navigate(PAIR_SENSOR) },
                                )
                            }
                            page(BEFORE_YOU_PAIR) {
                                BeforeYouPairPage(onBack = { navController.popBackStack() }, onNext = { navController.navigate(PAIR_PUMP) })
                            }
                            page(PAIR_PUMP) {
                                val pairing = pump.pairing
                                val leave = { pump.leave(); navController.popBackStack() }
                                BackHandler { leave() }
                                // Return to Devices when pairing succeeds while this page is open, not when it opens on an
                                // earlier success.
                                var was by remember { mutableStateOf(pairing) }
                                LaunchedEffect(pairing) {
                                    if (pairing == Pairing.Paired && was != Pairing.Paired) {
                                        pump.leave()
                                        navController.popBackStack(DEVICES, inclusive = false)
                                    }
                                    was = pairing
                                }
                                PairPumpPage(
                                    pairing = pairing,
                                    onBack = { leave() },
                                    onCode = pump::pair,
                                    onTryAgain = pump::tryAgain,
                                )
                            }
                            page(SETTINGS) {
                                var status by remember { mutableStateOf(settings()) }
                                LifecycleResumeEffect(Unit) {
                                    status = settings()
                                    onPauseOrDispose {}
                                }
                                KeepNowCurrent(now)
                                // Candy and Claude only serve SparkyFitness, so their rows come and go with it.
                                val food = meals?.takeIf { it.account is MealAccount.Connected }
                                SettingsPage(
                                    status = status,
                                    onBack = { navController.popBackStack() },
                                    devices = pump.status.needs?.let(ServiceState::Stopped),
                                    onDevices = onDevices,
                                    dexcomShare = dexcom?.account?.settingsState(Instant.ofEpochMilli(now.state.nowMs)),
                                    onDexcomShare = { navController.navigate(DEXCOM) },
                                    tandemSource = tandemSource?.account?.tandemSourceState(Instant.ofEpochMilli(now.state.nowMs)),
                                    onTandemSource = { navController.navigate(TANDEM_SOURCE) },
                                    sparkyFitness = meals?.settingsState,
                                    onSparkyFitness = { navController.navigate(SPARKY_FITNESS) },
                                    candy = food?.let { ServiceState.Working(it.candies.firstOrNull()?.name.orEmpty()) },
                                    onCandy = { navController.navigate(CANDY) },
                                    claude = claude?.takeIf { food != null }?.account?.settingsState,
                                    onClaude = { navController.navigate(CLAUDE) },
                                    records = records?.state?.recordsState(now.state.day),
                                    onRecords = { navController.navigate(RECORDS) },
                                    suggestions = suggestions?.settings,
                                    onSuggestions = { navController.navigate(SUGGESTIONS) },
                                    preBolusTarget = preBolusTarget,
                                    backup = backup?.state?.backupState(now.state.day),
                                    onBackup = { navController.navigate(BACKUP) },
                                    onGlossary = { navController.navigate(GLOSSARY) },
                                    onProblemReport = onProblemReport,
                                )
                            }
                            page(PAIR_SENSOR) {
                                val leave = { glucose.stopPairing(); navController.popBackStack() }
                                BackHandler { leave() }
                                // Return to Devices when pairing succeeds while this page is open, not when it opens on an
                                // earlier success.
                                val result = glucose.pairing?.result
                                var was by remember { mutableStateOf(result) }
                                LaunchedEffect(result) {
                                    if (result == PairResult.PAIRED && was != PairResult.PAIRED) navController.popBackStack(DEVICES, inclusive = false)
                                    was = result
                                }
                                KeepNowCurrent(now)
                                PairSensorPage(glucose, now.state.nowMs, onBack = { leave() })
                            }
                            if (dexcom != null) {
                                page(DEXCOM) {
                                    KeepNowCurrent(now)
                                    DexcomPage(dexcom, Instant.ofEpochMilli(now.state.nowMs), onBack = { navController.popBackStack() })
                                }
                            }
                            if (tandemSource != null) {
                                page(TANDEM_SOURCE) {
                                    KeepNowCurrent(now)
                                    TandemSourcePage(tandemSource, Instant.ofEpochMilli(now.state.nowMs), onBack = { navController.popBackStack() })
                                }
                            }
                            if (meals != null) page(SPARKY_FITNESS) { SparkyFitnessPage(meals, onBack = { navController.popBackStack() }) }
                            if (meals != null) {
                                val back = { navController.popBackStack(); Unit }
                                page(CANDY) { CandyPage(meals, onCandy = { navController.navigate("candy/${it.id}") }, onAdd = { navController.navigate(ADD_CANDY) }, onBack = back) }
                                page(ADD_CANDY) { AddCandyPage(meals, onAdded = back, onBack = back) }
                                page(ONE_CANDY) { OneCandyPage(meals, it.named("id"), back) }
                            }
                            if (claude != null) page(CLAUDE) { ClaudePage(claude, onBack = { navController.popBackStack() }) }
                            if (records != null) {
                                page(RECORDS) {
                                    KeepNowCurrent(now)
                                    RecordsPage(records, now.state.day, onBack = { navController.popBackStack() })
                                }
                            }
                            if (suggestions != null) {
                                page(SUGGESTIONS) {
                                    SuggestionsPage(suggestions, onMute = { navController.navigate(MUTE) }, onBack = { navController.popBackStack() })
                                }
                                page(MUTE) {
                                    MutePage(suggestions, onBack = { navController.popBackStack() })
                                }
                            }
                            page(DAY_CHART) {
                                DayChartPage(day, dayScreen, onClose = { navController.popBackStack() })
                            }
                            val back = { navController.popBackStack(); Unit }
                            fun tests() = tests(
                                tuning, basalHeld = { basalHeld(insights.answers?.let(InsightsModel::of), tuning.state) }, carbRiseTest, rounds, roundPanels, overnight, askAtBedtime,
                                carbRatio, carbRatioPanels.takeIf { startsCarbRatio }, correction, onNow = { navController.selectTab(Tab.Now) },
                            )
                            page(SETTING) { entry ->
                                SettingPage(
                                    Setting.valueOf(entry.named("setting")), insights, tuning, tests(),
                                    TuningPages(
                                        test = { navController.navigate("tuning-test/${it.name}") }, readings = { setting, minute -> navController.navigate("tuning-readings/${setting.name}/$minute") },
                                        lows = { navController.navigate("tuning-lows/$it") }, factorReadings = { navController.navigate(FACTOR_READINGS) },
                                        change = { navController.navigate("tuning-change/${Uri.encode(it)}") },
                                    ),
                                    back,
                                )
                            }
                            page(TEST) { entry -> Test.valueOf(entry.named("test")).let { TestPage(it, tuning, tests()[it], back) } }
                            page(READINGS) { entry -> ReadingsPage(Setting.valueOf(entry.named("setting")), entry.named("minute").toInt(), insights, tuning, back) }
                            page(LOWS) { entry -> LowsPage(entry.named("minute").toInt(), insights, tuning, back) }
                            page(FACTOR_READINGS) {
                                FactorReadingsPage(
                                    tuning, onTest = { navController.navigate("tuning-test/${it.name}") }, onSource = { navController.navigate("tuning-source/${Uri.encode(it)}") }, back,
                                )
                            }
                            page(SOURCE) { entry -> SourcePage(entry.named("source"), tuning, back) }
                            page(CHANGE) { entry -> ChangePage(entry.named("trial"), insights, back, onEnd = insights::endTrial) }
                            page(PATTERN) { entry ->
                                PatternPage(entry.named("subject"), entry.named("cause").takeIf { it != ALL }, insights, back, onEvent = { eventDay = DayScreen.on(it); navController.navigate(EVENT_DAY) })
                            }
                            page(EVENT_DAY) { DayPage(day, eventDay, onSettings, onChart = { navController.navigate(EVENT_CHART) }, onBack = back) }
                            page(EVENT_CHART) { DayChartPage(day, eventDay, onClose = back) }
                            page(SNOOZED) { SnoozedPage(insights, tuning, onBack = back) }
                            if (backup != null) {
                                page(BACKUP) {
                                    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { if (it != null) backup.choose(it.toString()) }
                                    KeepNowCurrent(now)
                                    BackupPage(backup, now.state.day, onFolder = { picker.launch(null) }, onBack = { navController.popBackStack() })
                                }
                            }
                            page(GLOSSARY) {
                                GlossaryPage(onBack = { navController.popBackStack() })
                            }
                        }
                    } }
                    if (tab != null && !wide) BottomBar(selected = tab, badges = shown, onSelect = onSelect, food = foodOn)
                }
            }
            CompositionLocalProvider(LocalBarcodeScanner provides scanner) { NowPanelHost(panels, now, onForecast = { navController.navigate(FORECAST) }) }
            FoodPanelHost(panels, now, day)
            // A test started from Tuning goes back there once its report is answered.
            val onStarted = {
                startedInTuning = tab == Tab.Insights
                // A page of no tab, such as Devices, is left behind: switching tabs would keep it, and open it again.
                if (tab == null) navController.popBackStack(Tab.Now.name, inclusive = false) else navController.selectTab(Tab.Now)
                Unit
            }
            val onOver = { if (startedInTuning && tab == Tab.Now) navController.selectTab(Tab.Insights); startedInTuning = false }
            RoundPanelHost(roundPanels, now, pump, tuning, onStarted, onOver)
            OvernightPanelHost(overnightPanels, insights, tuning, now, pump, onStarted, onOver)
            CarbRatioPanelHost(carbRatioPanels, insights, tuning, now, pump, onStarted, onOver)
            CorrectionPanelHost(correctionPanels, tuning, now, pump, onStarted, onOver)
            DayHost(dayScreen, day)
            DayHost(eventDay, day)
            FoodPicker(foodScreen, now, panels.food)
        }
    }
}

private val DarkBars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)

/** Switches tab, saving the one he leaves and restoring the one he opens. */
private fun NavHostController.selectTab(tab: Tab) = navigate(tab.name) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

/** A destination, drawn on the canvas so a page sliding over another hides it. */
private fun NavGraphBuilder.page(route: String, content: @Composable (NavBackStackEntry) -> Unit) = composable(route) {
    Box(Modifier.fillMaxSize().background(HarmonicColors.Canvas)) { content(it) }
}

/** What a page's route says of it. */
private fun NavBackStackEntry.named(argument: String) = arguments?.getString(argument)!!

/** Each test with what starts it or asks for it, and the way to Now while it runs. Each start panel opens on the grams he keeps for it. */
private fun tests(
    tuning: TuningLink, basalHeld: () -> BasalHeld, carbRiseTest: RoundStart?, rounds: RoundLink, roundPanels: RoundPanels, overnight: OvernightLink, askAtBedtime: Boolean,
    carbRatio: CarbRatioLink, carbRatioPanels: CarbRatioPanels?, correction: CorrectionLink, onNow: () -> Unit,
): Map<Test, TestControl> {
    val others = overnight.state.startable && carbRatio.state.startable && correction.state.startable
    fun now(round: SlotRound?) = onNow.takeIf { round != null }
    return listOfNotNull(
        carbRiseTest?.let {
            Test.CarbRise to TestControl(RoundStart(it.enabled && others) { it.open(); roundPanels.grams = tuning.state.fastCarbs }, onNow = now(rounds.state.round))
        },
        carbRatioPanels?.let { panels -> Test.Ratio to TestControl(RoundStart(rounds.state.startable && others) { panels.openStart(tuning.state.ratioCarbs) }, onNow = now(carbRatio.state.round)) },
        if (askAtBedtime) Test.Night to TestControl(switch = BedtimeSwitch(overnight.state.asksAtBedtime, overnight::askAtBedtime), onNow = now(overnight.state.round)) else null,
        if (askAtBedtime) Test.NightCorrection to TestControl(switch = correction.bedtimeSwitch(basalHeld()), onNow = now(correction.state.round)) else null,
    ).toMap()
}

/** A setting's page, those it opens, and those one of these does. */
private val InTuning = mapOf(SETTING to 1, TEST to 3, READINGS to 2, LOWS to 2, FACTOR_READINGS to 2, SOURCE to 3, CHANGE to 2)

/** Where a page sits: the tab it belongs to (null for one of no tab, such as Settings) and how deep it is. */
private class Place(val tab: Tab?, val depth: Int)

private fun place(route: String?): Place = Tab.entries.firstOrNull { it.name == route }?.let { Place(it, 0) } ?: when (route) {
    in InTuning -> Place(Tab.Insights, InTuning.getValue(route!!))
    SNOOZED, PATTERN -> Place(Tab.Insights, 1)
    EVENT_DAY -> Place(Tab.Insights, 2)
    EVENT_CHART -> Place(Tab.Insights, 3)
    DAY_CHART -> Place(Tab.Day, 1)
    FORECAST -> Place(Tab.Now, 1)
    SETTINGS -> Place(null, 1)
    BEFORE_YOU_PAIR, PAIR_SENSOR -> Place(null, 3)
    PAIR_PUMP -> Place(null, 4)
    else -> Place(null, 2) // Settings' own pages, Devices among them
}

private enum class Move { Sibling, Deeper, Back }

/**
 * Read from the two pages, not from push or pop: switching tabs pops to Now, and is still a switch.
 * Two different tabs are siblings; otherwise the move drills in, or back out to a shallower page.
 */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.move(): Move {
    val from = place(initialState.destination.route)
    val to = place(targetState.destination.route)
    return when {
        from.tab != null && to.tab != null && from.tab != to.tab -> Move.Sibling
        to.depth < from.depth -> Move.Back
        else -> Move.Deeper
    }
}

private fun AnimatedContentTransitionScope<NavBackStackEntry>.enter(motion: MotionScheme): EnterTransition = when (move()) {
    Move.Sibling -> fadeIn(motion.defaultEffectsSpec()) + scaleIn(motion.defaultSpatialSpec(), initialScale = 0.96f)
    Move.Deeper -> slideInHorizontally(motion.defaultSpatialSpec()) { it }
    Move.Back -> slideInHorizontally(motion.defaultSpatialSpec()) { -it / 4 }
}

private fun AnimatedContentTransitionScope<NavBackStackEntry>.exit(motion: MotionScheme): ExitTransition = when (move()) {
    Move.Sibling -> fadeOut(motion.fastEffectsSpec())
    Move.Deeper -> slideOutHorizontally(motion.defaultSpatialSpec()) { -it / 4 }
    Move.Back -> slideOutHorizontally(motion.defaultSpatialSpec()) { it }
}
