package com.harmonichq.ui.shell

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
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
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.harmonichq.ui.components.Badge
import com.harmonichq.ui.components.BottomBar
import com.harmonichq.ui.components.NavRail
import com.harmonichq.ui.components.Tab
import com.harmonichq.ui.components.TopBar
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
import com.harmonichq.ui.insights.PreviousPage
import com.harmonichq.ui.insights.RoundStart
import com.harmonichq.ui.insights.Setting
import com.harmonichq.ui.insights.SettingPage
import com.harmonichq.ui.insights.SettingSuggestion
import com.harmonichq.ui.insights.SnoozedPage
import com.harmonichq.ui.insights.Source
import com.harmonichq.ui.insights.SourcePage
import com.harmonichq.ui.insights.TuningLink
import com.harmonichq.ui.insights.WatchedChangePage
import com.harmonichq.ui.now.KeepNowCurrent
import com.harmonichq.ui.now.ForecastPage
import com.harmonichq.ui.now.NowLink
import com.harmonichq.ui.now.NowPage
import com.harmonichq.ui.now.NowPanelHost
import com.harmonichq.ui.now.NowPanels
import com.harmonichq.ui.overview.OverviewLink
import com.harmonichq.ui.overview.OverviewPage
import com.harmonichq.ui.pump.BeforeYouPairPage
import com.harmonichq.ui.pump.PairPumpPage
import com.harmonichq.ui.pump.Pairing
import com.harmonichq.ui.pump.PumpLink
import com.harmonichq.ui.settings.GlossaryPage
import com.harmonichq.ui.settings.SettingsPage
import com.harmonichq.ui.settings.PreBolusTargetLink
import com.harmonichq.ui.settings.PreBolusTargetPage
import com.harmonichq.ui.settings.SuggestionsPage
import com.harmonichq.ui.settings.SuggestionsLink
import com.harmonichq.ui.settings.SettingsStatus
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

private const val SETTINGS = "settings"
private const val BEFORE_YOU_PAIR = "before-you-pair"
private const val PAIR_PUMP = "pair-pump"
private const val GLOSSARY = "glossary"
private const val DEXCOM = "dexcom"
private const val PAIR_SENSOR = "pair-sensor"
private const val DAY_CHART = "day-chart"
private const val WATCHED = "watched-change"
private const val SETTING = "tuning-setting/{setting}?chosen={chosen}"
private const val SOURCE = "tuning-source/{setting}/{source}?chosen={chosen}"
private const val PREVIOUS = "insights-previous"
private const val SNOOZED = "insights-snoozed"
private const val TANDEM_SOURCE = "tandem-source"
private const val SUGGESTIONS = "suggestions"
private const val FORECAST = "forecast"
private const val PRE_BOLUS_TARGET = "pre-bolus-target"

/**
 * Harmonic's phone app: five tabs with Now first, and Settings behind the gear.
 *
 * The tabs sit on a bottom bar, or on a rail from 600 dp wide. Each tab keeps its place
 * when he switches away and back. Back from another tab returns to Now, and Back from Now
 * leaves the app. Settings opens over any tab and Back returns to that tab.
 *
 * [pump] and [glucose] feed the Devices tab; its "!" badge follows [pump] only (an alert, or not
 * connected), never the sensor. The Pump section's Connection opens Before you pair, then Pair pump,
 * which returns to Devices once paired. Leaving Pair pump, by Back or by pairing, tells [pump] so.
 * [openPairing] opens Pair pump directly, for a pairing that restarted the app part way. The Sensor
 * section's Connection opens Pair sensor, which returns to Devices once paired and stops the pairing
 * when left by Back. Devices tells every age by Now's clock.
 *
 * [now] feeds Now with [pump], and its panels, which slide up over the tabs too.
 * Now's reading and its "Pump not connected" each switch to the Devices tab, so Back returns to Now.
 * Its Forecast row, and the suggestion's and Carbs needed's cards, open the Forecast page.
 *
 * [day] feeds Day, its opened chart, its date picker and its Lows and Rises panel; the Day tab
 * counts the questions still to answer.
 * [insights] feeds Insights; its watched card, Previous and Snoozed each open their page, with Back. So does each
 * setting on its Tuning tab, and that a page for each source of its readings.
 * [tuning] feeds them with [insights], and [carbRiseTest] is Start test on the correction factor, not there without it.
 *
 * [rounds] feeds the carb-rise test (#221): its place in Now's slot, the 1 on Now's tab while it waits for him, and its
 * start panel and report, which [roundPanels] opens over everything.
 *
 * [overnight] feeds the overnight basal round (#223) and its bedtime offer the same way, with its panels in [overnightPanels]; one round runs at a time, so each darkens
 * the others' Start. Its switch, Ask to test at bedtime, is on Overnight basal's page with [askAtBedtime]. It is off until he turns it on, and until then no round is offered.
 *
 * [carbRatio] feeds the carb ratio round (#224) the same way, with its panels in [carbRatioPanels]. Start test is on Carb ratio's page
 * once [startsCarbRatio]: without it nothing starts one.
 *
 * [correction] feeds the overnight correction round (#225) and its bedtime offer the same way, with its panels in [correctionPanels]. Its switch is on Correction factor's page with
 * [askAtBedtime] too, off until he turns it on, and dark until two Test nights say that the overnight basal holds. Of two offers the overnight basal's stands.
 * From any round's last step until the pump says Control-IQ is on, Bolus says what it is.
 *
 * [overview] feeds Overview with the engine's answers for each window.
 *
 * Settings reads [settings] when it opens and each time the app comes back to it. Its Dexcom Share
 * row, first and shown with [dexcom], reads Share's newest reading's age or the account's state and
 * opens the Dexcom Share page. Its Tandem Source
 * row follows [tandemSource] the same way, its Suggestions row [suggestions], and its Pre-bolus target row [preBolusTarget]. All tell time by Now's clock. Its Glossary opens the glossary; Send a problem report calls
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
    suggestions: SuggestionsLink? = null,
    preBolusTarget: PreBolusTargetLink? = null,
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
            navController.selectTab(Tab.Devices)
            navController.navigate(PAIR_PUMP)
        }
    }

    HarmonicTheme {
        val entry by navController.currentBackStackEntryAsState()
        val route = entry?.destination?.route
        // The watched change, a setting, Previous and Snoozed sit inside Insights, under its tab bar (u2-open, u3-more).
        val tab = Tab.entries.firstOrNull { it.name == route } ?: Tab.Insights.takeIf { route in listOf(WATCHED, SETTING, SOURCE, PREVIOUS, SNOOZED) }
        // The tab on screen, the Day chart counting as Day, for the engine to compute for first.
        val shownTab = tab ?: Tab.Day.takeIf { route == DAY_CHART }
        LaunchedEffect(shownTab) { onTab(shownTab) }
        val wide = LocalConfiguration.current.screenWidthDp >= 600
        val onSelect: (Tab) -> Unit = { navController.selectTab(it) }
        val pumpShown = if (pump.status.needsAttention) badges + (Tab.Devices to Badge.Alert) else badges - Tab.Devices
        val questions = day.state.prompts.count { it.answer == null }
        val dayShown = if (questions > 0) pumpShown + (Tab.Day to Badge.Count(questions)) else pumpShown
        val shown = if (rounds.state.waiting || overnight.state.waiting || carbRatio.state.waiting || correction.state.waiting) dayShown + (Tab.Now to Badge.Count(1)) else dayShown
        val dayScreen = remember(day) { DayScreen() }
        // Kept while the app runs, also once Back has left Insights.
        var insightsTab by rememberSaveable { mutableStateOf(InsightsTab.Patterns) }
        val panels = remember(now, pump, roundPanels, overnightPanels, carbRatioPanels, correctionPanels) { NowPanels.of(now, pump, listOf(roundPanels, overnightPanels, carbRatioPanels, correctionPanels)) }
        Box(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxSize().background(HarmonicColors.Canvas)) {
                if (tab != null && wide) NavRail(selected = tab, badges = shown, onSelect = onSelect)
                Column(Modifier.weight(1f)) {
                    Box(Modifier.weight(1f)) {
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
                            Tab.entries.forEach { t ->
                                page(t.name) {
                                    when (t) {
                                        Tab.Now -> NowPage(
                                            now, pump, panels, onSettings, onDevices = { navController.selectTab(Tab.Devices) },
                                            onForecast = { navController.navigate(FORECAST) },
                                        )
                                        Tab.Day -> DayPage(day, dayScreen, onSettings, onChart = { navController.navigate(DAY_CHART) })
                                        Tab.Overview -> OverviewPage(overview, onSettings)
                                        Tab.Devices -> {
                                            KeepNowCurrent(now)
                                            DevicesPage(
                                                pump, glucose, Instant.ofEpochMilli(now.state.nowMs), onSettings,
                                                onPairPump = { navController.navigate(BEFORE_YOU_PAIR) },
                                                onPairSensor = { navController.navigate(PAIR_SENSOR) },
                                            )
                                        }
                                        Tab.Insights -> InsightsPage(
                                            insights, tuning, insightsTab, onTab = { insightsTab = it },
                                            reports = listOf(rounds.state.report, overnight.state.report, carbRatio.state.report).count { it?.answered == false },
                                            onSettings, onWatched = { navController.navigate(WATCHED) },
                                            onSetting = { setting, suggestion -> navController.navigate(settingRoute(setting, suggestion)) },
                                            onPrevious = { navController.navigate(PREVIOUS) }, onSnoozed = { navController.navigate(SNOOZED) },
                                        )
                                        else -> TabPage(t, onSettings)
                                    }
                                }
                            }
                            page(FORECAST) { ForecastPage(now, pump, onBack = { navController.popBackStack() }) }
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
                                        navController.popBackStack(Tab.Devices.name, inclusive = false)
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
                                SettingsPage(
                                    status = status,
                                    onBack = { navController.popBackStack() },
                                    dexcomShare = dexcom?.account?.settingsState(Instant.ofEpochMilli(now.state.nowMs)),
                                    onDexcomShare = { navController.navigate(DEXCOM) },
                                    tandemSource = tandemSource?.account?.tandemSourceState(Instant.ofEpochMilli(now.state.nowMs)),
                                    onTandemSource = { navController.navigate(TANDEM_SOURCE) },
                                    suggestions = suggestions?.settings,
                                    onSuggestions = { navController.navigate(SUGGESTIONS) },
                                    preBolusTarget = preBolusTarget?.target,
                                    onPreBolusTarget = { navController.navigate(PRE_BOLUS_TARGET) },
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
                                    if (result == PairResult.PAIRED && was != PairResult.PAIRED) navController.popBackStack(Tab.Devices.name, inclusive = false)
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
                            if (suggestions != null) {
                                page(SUGGESTIONS) {
                                    SuggestionsPage(suggestions, onBack = { navController.popBackStack() })
                                }
                            }
                            if (preBolusTarget != null) {
                                page(PRE_BOLUS_TARGET) {
                                    PreBolusTargetPage(preBolusTarget, onBack = { navController.popBackStack() })
                                }
                            }
                            page(DAY_CHART) {
                                DayChartPage(day, dayScreen, onClose = { navController.popBackStack() })
                            }
                            page(WATCHED) {
                                WatchedChangePage(insights, onBack = { navController.popBackStack() }, onEnd = insights::endTrial)
                            }
                            // Each test's start panel opens on the grams he keeps for it.
                            fun starts() = listOfNotNull(
                                carbRiseTest?.let {
                                    Setting.CorrectionFactor to RoundStart(it.enabled && overnight.state.startable && carbRatio.state.startable && correction.state.startable) { it.open(); roundPanels.grams = tuning.state.fastCarbs }
                                },
                                if (!startsCarbRatio) null
                                else Setting.CarbRatio to RoundStart(rounds.state.startable && overnight.state.startable && carbRatio.state.startable && correction.state.startable) { carbRatioPanels.openStart(tuning.state.ratioCarbs) },
                            ).toMap()
                            page(SETTING, chosen) { entry ->
                                val setting = entry.setting
                                SettingPage(
                                    setting, entry.arguments?.getString("chosen"), insights, tuning, starts(),
                                    BedtimeSwitch(overnight.state.asksAtBedtime, overnight::askAtBedtime).takeIf { askAtBedtime },
                                    onSource = { source, suggestion -> navController.navigate(sourceRoute(setting, source, suggestion)) },
                                    onBack = { navController.popBackStack() },
                                    correction = if (askAtBedtime) correction.bedtimeSwitch(basalHeld(insights.answers?.let(InsightsModel::of), tuning.state)) else null,
                                )
                            }
                            page(SOURCE, chosen) { entry ->
                                val name = entry.arguments?.getString("source").orEmpty()
                                SourcePage(entry.setting, name, entry.arguments?.getString("chosen"), insights, tuning, onBack = { navController.popBackStack() })
                            }
                            page(PREVIOUS) { PreviousPage(insights, onBack = { navController.popBackStack() }) }
                            page(SNOOZED) { SnoozedPage(insights, tuning, insightsTab, onBack = { navController.popBackStack() }) }
                            page(GLOSSARY) {
                                GlossaryPage(onBack = { navController.popBackStack() })
                            }
                        }
                    }
                    if (tab != null && !wide) BottomBar(selected = tab, badges = shown, onSelect = onSelect)
                }
            }
            NowPanelHost(panels, now, onForecast = { navController.navigate(FORECAST) })
            RoundPanelHost(roundPanels, now, pump, tuning.state.programmed.map(Setting.CorrectionFactor.programmed), onStarted = { navController.selectTab(Tab.Now) })
            OvernightPanelHost(overnightPanels, insights, tuning, now, pump, onStarted = { navController.selectTab(Tab.Now) })
            CarbRatioPanelHost(carbRatioPanels, insights, tuning, now, pump, onStarted = { navController.selectTab(Tab.Now) })
            CorrectionPanelHost(correctionPanels, tuning, now, pump, onStarted = { navController.selectTab(Tab.Now) })
            DayHost(dayScreen, day)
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
private fun NavGraphBuilder.page(route: String, arguments: List<NamedNavArgument> = emptyList(), content: @Composable (NavBackStackEntry) -> Unit) = composable(route, arguments) {
    Box(Modifier.fillMaxSize().background(HarmonicColors.Canvas)) { content(it) }
}

/** The suggestion a setting's page opens on, or a source's readings are for; none is the first there is. */
private val chosen = listOf(navArgument("chosen") { nullable = true })

private fun asked(s: SettingSuggestion?) = if (s == null) "" else "?chosen=${Uri.encode(s.subject)}"
private fun settingRoute(setting: Setting, suggestion: SettingSuggestion?) = "tuning-setting/${setting.name}${asked(suggestion)}"
private fun sourceRoute(setting: Setting, source: Source, suggestion: SettingSuggestion?) = "tuning-source/${setting.name}/${Uri.encode(source.name)}${asked(suggestion)}"
private val NavBackStackEntry.setting get() = Setting.valueOf(arguments?.getString("setting")!!)

/** Where a page sits: the tab it belongs to (null for one of no tab, such as Settings) and how deep it is. */
private class Place(val tab: Tab?, val depth: Int)

private fun place(route: String?): Place = Tab.entries.firstOrNull { it.name == route }?.let { Place(it, 0) } ?: when (route) {
    WATCHED, SETTING, PREVIOUS, SNOOZED -> Place(Tab.Insights, 1)
    SOURCE -> Place(Tab.Insights, 2)
    DAY_CHART -> Place(Tab.Day, 1)
    FORECAST -> Place(Tab.Now, 1)
    BEFORE_YOU_PAIR -> Place(Tab.Devices, 1)
    PAIR_PUMP -> Place(Tab.Devices, 2)
    PAIR_SENSOR -> Place(Tab.Devices, 1)
    SETTINGS -> Place(null, 1)
    else -> Place(null, 2) // Settings' own pages, Dexcom Share among them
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

/** A tab not built yet: its title and the gear, nothing else. */
@Composable
private fun TabPage(tab: Tab, onSettings: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        TopBar(tab.title, onSettings)
    }
}
