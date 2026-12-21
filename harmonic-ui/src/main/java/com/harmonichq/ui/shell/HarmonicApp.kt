package com.harmonichq.ui.shell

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
import com.harmonichq.glucose.sensor.PairResult
import com.harmonichq.ui.glucose.GlucoseLink
import com.harmonichq.ui.glucose.GlucosePage
import com.harmonichq.ui.glucose.PairSensorPage
import com.harmonichq.ui.glucose.currentSource
import com.harmonichq.ui.insights.InsightsLink
import com.harmonichq.ui.insights.InsightsPage
import com.harmonichq.ui.insights.PreviousPage
import com.harmonichq.ui.insights.SnoozedPage
import com.harmonichq.ui.insights.WatchedChangePage
import com.harmonichq.ui.now.KeepNowCurrent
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
import com.harmonichq.ui.pump.PumpPage
import com.harmonichq.ui.settings.GlossaryPage
import com.harmonichq.ui.settings.SettingsPage
import com.harmonichq.ui.settings.PreBolusTargetLink
import com.harmonichq.ui.settings.PreBolusTargetPage
import com.harmonichq.ui.settings.SuggestedBolusesPage
import com.harmonichq.ui.settings.SuggestionsLink
import com.harmonichq.ui.settings.SettingsStatus
import com.harmonichq.ui.tandemsource.TandemSourceLink
import com.harmonichq.ui.tandemsource.TandemSourcePage
import com.harmonichq.ui.tandemsource.settingsState as tandemSourceState
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicTheme
import java.time.Instant

private const val SETTINGS = "settings"
private const val BEFORE_YOU_PAIR = "before-you-pair"
private const val PAIR_PUMP = "pair-pump"
private const val GLOSSARY = "glossary"
private const val DEXCOM = "dexcom"
private const val GLUCOSE = "glucose"
private const val PAIR_SENSOR = "pair-sensor"
private const val DAY_CHART = "day-chart"
private const val WATCHED = "watched-change"
private const val PREVIOUS = "insights-previous"
private const val SNOOZED = "insights-snoozed"
private const val TANDEM_SOURCE = "tandem-source"
private const val SUGGESTED_BOLUSES = "suggested-boluses"
private const val PRE_BOLUS_TARGET = "pre-bolus-target"

/**
 * Harmonic's phone app: five tabs with Now first, and Settings behind the gear.
 *
 * The tabs sit on a bottom bar, or on a rail from 600 dp wide. Each tab keeps its place
 * when he switches away and back. Back from another tab returns to Now, and Back from Now
 * leaves the app. Settings opens over any tab and Back returns to that tab.
 *
 * [pump] feeds the Pump tab and pairing; the Pump tab's "!" badge follows it. Pump's
 * Connection opens Before you pair, then Pair pump, which returns to Pump once paired.
 * Leaving Pair pump, by Back or by pairing, tells [pump] so. [openPairing] opens Pair pump
 * directly, for a pairing that restarted the app part way.
 *
 * [now] feeds Now with [pump], and its Bolus and Log carbs panels, which slide up over the tabs too.
 * With [glucose], Now's reading opens Glucose.
 *
 * [day] feeds Day, its opened chart, its date picker and its Lows and Rises panel; the Day tab
 * counts the questions still to answer.
 * [insights] feeds Insights; its watched card, Previous and Snoozed each open their page, with Back.
 *
 * [overview] feeds Overview with the engine's answers for each window.
 *
 * Settings reads [settings] when it opens and each time the app comes back to it. Its Glucose row
 * follows [glucose] and opens Glucose; with no [glucose] the row is hidden. Glucose's Pump row switches to
 * the Pump tab as "Pump not connected" does, leaving nothing of Settings or Glucose to come back to; its
 * Dexcom Share row, shown with [dexcom], opens the Dexcom Share page; Pair sensor opens Pair sensor,
 * which returns to Glucose once paired and stops the pairing when left by Back. Its Tandem Source
 * row follows [tandemSource] the same way, its Suggested boluses row [suggestions], and its Pre-bolus target row [preBolusTarget]. All tell time by Now's clock. Its Glossary opens the glossary; Send a problem report calls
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
    dexcom: DexcomLink? = null,
    glucose: GlucoseLink? = null,
    tandemSource: TandemSourceLink? = null,
    suggestions: SuggestionsLink? = null,
    preBolusTarget: PreBolusTargetLink? = null,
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
        // The watched change, Previous and Snoozed sit inside Insights, under its tab bar (u2-open, u3-more).
        val tab = Tab.entries.firstOrNull { it.name == route } ?: Tab.Insights.takeIf { route in listOf(WATCHED, PREVIOUS, SNOOZED) }
        // The tab on screen, the Day chart counting as Day, for the engine to compute for first.
        val shownTab = tab ?: Tab.Day.takeIf { route == DAY_CHART }
        LaunchedEffect(shownTab) { onTab(shownTab) }
        val wide = LocalConfiguration.current.screenWidthDp >= 600
        val onSelect: (Tab) -> Unit = { navController.selectTab(it) }
        val pumpShown = if (pump.status.needsAttention) badges + (Tab.Devices to Badge.Alert) else badges - Tab.Devices
        val questions = day.state.prompts.count { it.answer == null }
        val shown = if (questions > 0) pumpShown + (Tab.Day to Badge.Count(questions)) else pumpShown
        val dayScreen = remember(day) { DayScreen() }
        val panels = remember(now, pump) { NowPanels.of(now, pump) }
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
                                            now, pump, panels, onSettings, onPump = { navController.selectTab(Tab.Devices) },
                                            onGlucose = glucose?.let { { navController.navigate(GLUCOSE) } },
                                        )
                                        Tab.Day -> DayPage(day, dayScreen, onSettings, onChart = { navController.navigate(DAY_CHART) })
                                        Tab.Overview -> OverviewPage(overview, onSettings)
                                        Tab.Devices -> PumpPage(pump, onSettings, onPair = { navController.navigate(BEFORE_YOU_PAIR) })
                                        Tab.Insights -> InsightsPage(
                                            insights, onSettings, onWatched = { navController.navigate(WATCHED) },
                                            onPrevious = { navController.navigate(PREVIOUS) }, onSnoozed = { navController.navigate(SNOOZED) },
                                        )
                                        else -> TabPage(t, onSettings)
                                    }
                                }
                            }
                            page(BEFORE_YOU_PAIR) {
                                BeforeYouPairPage(onBack = { navController.popBackStack() }, onNext = { navController.navigate(PAIR_PUMP) })
                            }
                            page(PAIR_PUMP) {
                                val pairing = pump.pairing
                                val leave = { pump.leave(); navController.popBackStack() }
                                BackHandler { leave() }
                                // Return to Pump when pairing succeeds while this page is open, not when it opens on an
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
                                    glucose = glucose?.newest?.currentSource(now.state.nowMs),
                                    onGlucose = { navController.navigate(GLUCOSE) },
                                    tandemSource = tandemSource?.account?.tandemSourceState(Instant.ofEpochMilli(now.state.nowMs)),
                                    onTandemSource = { navController.navigate(TANDEM_SOURCE) },
                                    suggestions = suggestions?.settings,
                                    onSuggestions = { navController.navigate(SUGGESTED_BOLUSES) },
                                    preBolusTarget = preBolusTarget?.target,
                                    onPreBolusTarget = { navController.navigate(PRE_BOLUS_TARGET) },
                                    onGlossary = { navController.navigate(GLOSSARY) },
                                    onProblemReport = onProblemReport,
                                )
                            }
                            if (glucose != null) {
                                page(GLUCOSE) {
                                    KeepNowCurrent(now)
                                    GlucosePage(
                                        glucose, dexcom, pump, Instant.ofEpochMilli(now.state.nowMs),
                                        onBack = { navController.popBackStack() },
                                        onPump = {
                                            // As "Pump not connected" on Now: nothing of Settings or Glucose is kept to come back to.
                                            if (!navController.popBackStack(SETTINGS, inclusive = true)) navController.popBackStack(GLUCOSE, inclusive = true)
                                            navController.selectTab(Tab.Devices)
                                        },
                                        onDexcomShare = { navController.navigate(DEXCOM) },
                                        onPairSensor = { navController.navigate(PAIR_SENSOR) },
                                    )
                                }
                                page(PAIR_SENSOR) {
                                    val leave = { glucose.stopPairing(); navController.popBackStack() }
                                    BackHandler { leave() }
                                    // Return to Glucose when pairing succeeds while this page is open, not when it opens on an
                                    // earlier success.
                                    val result = glucose.pairing?.result
                                    var was by remember { mutableStateOf(result) }
                                    LaunchedEffect(result) {
                                        if (result == PairResult.PAIRED && was != PairResult.PAIRED) navController.popBackStack(GLUCOSE, inclusive = false)
                                        was = result
                                    }
                                    KeepNowCurrent(now)
                                    PairSensorPage(glucose, now.state.nowMs, onBack = { leave() })
                                }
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
                                page(SUGGESTED_BOLUSES) {
                                    SuggestedBolusesPage(suggestions, onBack = { navController.popBackStack() })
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
                            page(PREVIOUS) { PreviousPage(insights, onBack = { navController.popBackStack() }) }
                            page(SNOOZED) { SnoozedPage(insights, onBack = { navController.popBackStack() }) }
                            page(GLOSSARY) {
                                GlossaryPage(onBack = { navController.popBackStack() })
                            }
                        }
                    }
                    if (tab != null && !wide) BottomBar(selected = tab, badges = shown, onSelect = onSelect)
                }
            }
            NowPanelHost(panels, now)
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
private fun NavGraphBuilder.page(route: String, content: @Composable () -> Unit) = composable(route) {
    Box(Modifier.fillMaxSize().background(HarmonicColors.Canvas)) { content() }
}

/** Where a page sits: the tab it belongs to (null for one of no tab, such as Settings) and how deep it is. */
private class Place(val tab: Tab?, val depth: Int)

private fun place(route: String?): Place = Tab.entries.firstOrNull { it.name == route }?.let { Place(it, 0) } ?: when (route) {
    WATCHED, PREVIOUS, SNOOZED -> Place(Tab.Insights, 1)
    DAY_CHART -> Place(Tab.Day, 1)
    BEFORE_YOU_PAIR -> Place(Tab.Devices, 1)
    PAIR_PUMP -> Place(Tab.Devices, 2)
    SETTINGS -> Place(null, 1)
    DEXCOM, PAIR_SENSOR -> Place(null, 3) // Glucose's own pages
    else -> Place(null, 2) // Settings' own pages, Glucose among them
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
