package com.harmonichq.android

import com.harmonichq.glucose.FeedState
import com.harmonichq.glucose.GlucoseFeed
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.Trend
import com.harmonichq.ui.dexcom.DexcomAccount
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * The Dexcom page's account, read from a fake glucose feed. Nothing here reaches Dexcom: signing in
 * and out are recorded, and the test answers for Dexcom by moving the feed.
 */
class GlucoseDexcomLinkTest {
    private class FakeFeed : GlucoseFeed {
        override val changes = MutableStateFlow<GlucoseReading?>(null)
        override fun latest() = changes.value
        override fun since(sinceMs: Long) = listOfNotNull(changes.value)
    }

    private val feed = FakeFeed()
    private val state = MutableStateFlow(FeedState.SIGNED_OUT)
    private val stored = MutableStateFlow<String?>(null)
    private val signIns = mutableListOf<Pair<String, String>>()
    private var answer: (() -> Unit)? = null
    private var signOuts = 0
    /** Share's own newest reading, as the store would give it. */
    private var shareNewest: GlucoseReading? = null

    private fun link() = GlucoseDexcomLink(
        feed = feed,
        state = state,
        username = stored,
        signInWith = { u, p, answered -> signIns += u to p; answer = answered },
        signOutWith = { signOuts++ },
        shareNewest = { shareNewest },
        scope = CoroutineScope(Dispatchers.Unconfined),
        io = Dispatchers.Unconfined,
    )

    /** Made up. */
    private val reading = GlucoseReading(timeMs = 1_700_000_000_000L, mgdl = 142, trend = Trend.FLAT)

    @Test
    fun signedOutWhenNoAccountIsStored() {
        assertEquals(DexcomAccount.SignedOut(), link().account)
    }

    @Test
    fun signedInShowsTheStoredUsernameAndTheNewestReading() {
        stored.value = "pat.example"
        state.value = FeedState.WORKING
        val link = link()
        assertEquals(DexcomAccount.SignedIn("pat.example", null), link.account)
        shareNewest = reading
        feed.changes.value = reading
        assertEquals(DexcomAccount.SignedIn("pat.example", Instant.ofEpochMilli(reading.timeMs)), link.account)
    }

    @Test
    fun aFeedThatStoppedKeepsTheOldReadingAndSaysSo() {
        stored.value = "pat.example"
        shareNewest = reading
        feed.changes.value = reading
        state.value = FeedState.WORKING
        val link = link()
        val at = Instant.ofEpochMilli(reading.timeMs)
        for (stopped in listOf(FeedState.NO_READINGS, FeedState.NO_INTERNET, FeedState.DEXCOM_NOT_ANSWERING)) {
            state.value = stopped
            assertEquals(stopped.name, DexcomAccount.SignedIn("pat.example", at, readingsStopped = true), link.account)
        }
        state.value = FeedState.WORKING
        assertEquals(DexcomAccount.SignedIn("pat.example", at), link.account)
    }

    @Test
    fun lastReadingIsSharesNewestNotANewerPumpReading() {
        stored.value = "pat.example"
        state.value = FeedState.WORKING
        shareNewest = reading
        val link = link()
        // Made up: the pump's reading, five minutes after Share's.
        feed.changes.value = reading.copy(timeMs = reading.timeMs + 300_000L)
        assertEquals(DexcomAccount.SignedIn("pat.example", Instant.ofEpochMilli(reading.timeMs)), link.account)
    }

    @Test
    fun anotherAccountRefusedTheSameWayShowsItsOwnUsername() {
        stored.value = "pat.example"
        state.value = FeedState.WRONG_PASSWORD
        val link = link()
        stored.value = "sam.example"
        assertEquals(DexcomAccount.WrongPassword("sam.example"), link.account)
    }

    @Test
    fun aSignInIsUnderWayUntilDexcomAnswers() {
        val link = link()
        link.signIn("pat.example", "made-up-1")
        assertTrue(link.signingIn)
        // A second tap while Dexcom answers sends nothing.
        link.signIn("pat.example", "made-up-1")
        assertEquals(listOf("pat.example" to "made-up-1"), signIns)

        stored.value = "pat.example"
        state.value = FeedState.WRONG_PASSWORD
        answer!!()
        assertFalse(link.signingIn)
        assertEquals(DexcomAccount.WrongPassword("pat.example"), link.account)
    }

    @Test
    fun aLockedAccountAndAnotherRefusalKeepTheUsername() {
        stored.value = "pat.example"
        state.value = FeedState.ACCOUNT_LOCKED
        val link = link()
        assertEquals(DexcomAccount.AccountLocked("pat.example"), link.account)
        state.value = FeedState.SIGN_IN_REFUSED
        assertEquals(DexcomAccount.SignInRefused("pat.example"), link.account)
    }

    @Test
    fun noInternetAtSignInIsStillSignedIn() {
        stored.value = "pat.example"
        state.value = FeedState.NO_INTERNET
        assertEquals(DexcomAccount.SignedIn("pat.example", null, readingsStopped = true), link().account)
    }

    @Test
    fun signOutFollowsTheFeed() {
        stored.value = "pat.example"
        state.value = FeedState.WORKING
        val link = link()
        link.signOut()
        assertEquals(1, signOuts)
        stored.value = null
        state.value = FeedState.SIGNED_OUT
        assertEquals(DexcomAccount.SignedOut(), link.account)
    }
}
