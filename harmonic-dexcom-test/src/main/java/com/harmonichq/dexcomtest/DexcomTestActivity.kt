package com.harmonichq.dexcomtest

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.harmonichq.glucose.Bound
import com.harmonichq.glucose.FeedState
import com.harmonichq.glucose.FeedStats
import com.harmonichq.glucose.Glucose
import com.harmonichq.glucose.GlucoseFeed
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.share.ShareFeed
import com.harmonichq.glucose.share.ShareServer
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

/** A plain screen for the one-day test of the Dexcom Share feed. */
class DexcomTestActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ShareService.startIfSignedIn(this)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) { TestScreen() }
            }
        }
    }
}


@Composable
private fun TestScreen() {
    val context = LocalContext.current
    val feed = remember { Glucose.feed(context) }
    val share = remember { Glucose.share(context) }
    val state by share.state.collectAsState()
    val latest by feed.changes.collectAsState()

    // Ticks every 15 seconds while showing, so ages and the alarm setting stay current.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var tick by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                now = System.currentTimeMillis()
                tick++
                delay(15_000)
            }
        }
    }

    Column(
        Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Dexcom Share", style = MaterialTheme.typography.headlineSmall)
        Line("State", stateText(state))
        if (state.stopped) SignIn() else Readings(feed, share, latest, now, tick)
    }
}

@Composable
private fun SignIn() {
    val context = LocalContext.current
    var server by remember { mutableStateOf(ShareServer.US) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    ShareServer.entries.forEach { s ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = server == s, onClick = { server = s })
            Text(serverText(s))
        }
    }
    OutlinedTextField(
        username, { username = it }, Modifier.fillMaxWidth(),
        label = { Text("Username, email or phone") }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
    )
    OutlinedTextField(
        password, { password = it }, Modifier.fillMaxWidth(),
        label = { Text("Password") }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
    )
    Button(enabled = !busy && username.isNotBlank() && password.isNotEmpty(), onClick = {
        busy = true
        Glucose.signIn(context, server, username.trim(), password) {
            busy = false
            ShareService.startIfSignedIn(context)
        }
    }) { Text(if (busy) "Signing in" else "Sign in") }
}

@Composable
private fun Readings(feed: GlucoseFeed, share: ShareFeed, latest: GlucoseReading?, now: Long, tick: Int) {
    val context = LocalContext.current
    val stats = remember(latest, now) { FeedStats.of(feed.since(now - FeedStats.DAY_MS), now, share.firstArrivedMs()) }
    val exact = remember(tick) { Glucose.exactAlarmsAllowed(context) }
    val time = DateFormat.getTimeInstance(DateFormat.SHORT)

    Text(latest?.let { value(it) } ?: "No reading", style = MaterialTheme.typography.displayMedium)
    Line("Reading time", latest?.let { time.format(Date(it.timeMs)) } ?: "—")
    Line("Age", latest?.let { minutes(now - it.timeMs) } ?: "—")
    Line("Trend", latest?.trend?.name?.lowercase()?.replace('_', ' ') ?: "none")
    Line("Readings, last 24 h", "${stats.received} of ${stats.expected}")
    Line("Longest gap", minutes(stats.longestGapMs))
    Line("Usual delay after reading time", stats.medianDelayMs?.let { "${it / 1000} s" } ?: "—")
    Line("Fetched late, after a gap", stats.filledLate.toString())
    Line("Bad readings skipped", share.skippedReadings.toString())

    HorizontalDivider()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Exact alarms", Modifier.weight(1f))
        Text(if (exact) "Yes" else "No", Modifier.padding(horizontal = 12.dp))
        val open = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.startActivity(
                    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))
                )
            }
        }
        if (exact) OutlinedButton(onClick = open) { Text("Open") } else Button(onClick = open) { Text("Fix") }
    }
    HorizontalDivider()
    OutlinedButton(onClick = {
        ShareService.stop(context)
        Glucose.signOut(context)
    }) { Text("Sign out") }
}

@Composable
private fun Line(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, Modifier.weight(1f))
        Text(value)
    }
}

private fun value(r: GlucoseReading): String {
    val number = when (r.bound) {
        Bound.BELOW -> "LOW"
        Bound.ABOVE -> "HIGH"
        Bound.NONE -> r.mgdl.toString()
    }
    return listOfNotNull(number, r.trend?.arrow).joinToString(" ")
}

private fun minutes(ms: Long): String {
    val m = ms / 60_000
    return if (m < 60) "$m min" else "${m / 60} h ${m % 60} min"
}

private fun stateText(state: FeedState) = when (state) {
    FeedState.SIGNED_OUT -> "Signed out"
    FeedState.WORKING -> "Working"
    FeedState.NO_INTERNET -> "No internet"
    FeedState.DEXCOM_NOT_ANSWERING -> "Dexcom not answering"
    FeedState.WRONG_PASSWORD -> "Wrong username or password"
    FeedState.ACCOUNT_LOCKED -> "Account locked: too many tries"
    FeedState.SIGN_IN_REFUSED -> "Dexcom refused the sign-in"
    FeedState.NO_READINGS -> "No readings: is Share on?"
}

private fun serverText(s: ShareServer) = when (s) {
    ShareServer.US -> "United States"
    ShareServer.OUTSIDE_US -> "Outside the United States"
    ShareServer.JAPAN -> "Japan"
}
