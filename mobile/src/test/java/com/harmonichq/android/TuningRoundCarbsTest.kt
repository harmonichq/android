package com.harmonichq.android

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.data.HarmonicData
import com.harmonichq.history.BadHistory
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Duration
import java.time.Instant

/** A round's own carbs through the app's own write of the carb log, in a store it makes. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class TuningRoundCarbsTest {
    private val app = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() {
        mockk<Runnable>() // before the first database: the tests after this could not attach mockk to this JVM
        StoreOnAndroid.use()
        BadHistory.newProcess()
        newProcess()
        val started = Instant.now() - Duration.ofMinutes(30)
        TuningRounds.file(app).apply { parentFile!!.mkdirs() }.writeText(TuningFile.started("r", RoundKind.CARB_RISE_TEST, started).toString() + "\n")
    }

    @After
    fun tearDown() {
        BadHistory.newProcess()
        newProcess()
    }

    private fun newProcess() = listOf(TuningRounds::class.java, ControlIqWatch::class.java)
        .forEach { it.getDeclaredField("instance").apply { isAccessible = true }.set(null, null) }

    @Test
    fun `carbs the round asked for are known as its own from the carb log`() = runBlocking {
        val rounds = TuningRounds.of(app)
        assertEquals(TuningRounds.Eaten.LOGGED, rounds.logCarbs(15.0))
        val round = rounds.record.value.running!!
        assertEquals(listOf(15.0), round.ownCarbs.map { it.grams })
        assertNull(round.ending)
    }
}
