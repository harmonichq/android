package com.harmonichq.android

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.chaquo.python.PyObject
import com.chaquo.python.Python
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
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.time.Duration
import java.time.Instant

/**
 * A round's own carbs through the app's own write of the carb log. The engine's Python cannot load
 * here, so a stand-in for its `log_carbs` writes the row; that one keeps the note is in test_harmonic_data.py.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class, instrumentedPackages = ["com.chaquo.python"], shadows = [TuningRoundCarbsTest.FakePython::class, TuningRoundCarbsTest.FakePyObject::class])
class TuningRoundCarbsTest {
    private val app = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() {
        mockk<Runnable>() // before the first database: the tests after this could not attach mockk to this JVM
        StoreOnAndroid.use()
        BadHistory.newProcess()
        newProcess()
        SQLiteDatabase.openOrCreateDatabase(HarmonicData.storeFile(app), null).use {
            it.execSQL("create table carb_entries (id integer primary key, t text not null, grams real, certainty text not null, source text not null, note text, created_at text not null)")
        }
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

    @Implements(Python::class)
    class FakePython {
        @Implementation fun getModule(name: String): PyObject = pyObject()

        companion object {
            @JvmStatic @Implementation fun isStarted() = true
            @JvmStatic @Implementation fun getInstance(): Python = ReflectionHelpers.callConstructor(Python::class.java)
        }
    }

    /** The module and its answer. */
    @Implements(PyObject::class)
    class FakePyObject {
        @Implementation fun callAttr(name: String, vararg args: Any?): PyObject {
            assertEquals("log_carbs", name)
            SQLiteDatabase.openDatabase(args[0] as String, null, SQLiteDatabase.OPEN_READWRITE).use {
                it.execSQL("insert into carb_entries (t, grams, certainty, source, note, created_at) values (?, ?, 'exact', 'manual', ?, '')", arrayOf(args[2], args[3], args.getOrNull(4)))
            }
            return pyObject()
        }
        @Implementation fun toLong() = 1L
    }

    private companion object {
        fun pyObject(): PyObject = ReflectionHelpers.callConstructor(PyObject::class.java, ClassParameter.from(Long::class.javaPrimitiveType, 1L))
    }
}
