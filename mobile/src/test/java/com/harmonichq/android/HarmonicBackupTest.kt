package com.harmonichq.android

import android.app.job.JobScheduler
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.data.HarmonicData
import com.harmonichq.ui.settings.BackupState
import com.harmonichq.ui.settings.BackupTrouble
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration
import java.time.LocalDateTime

/** His backups in a folder another app keeps ([FakeFolder]): when one is made, which are kept, and putting one back. Every value is made up. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class HarmonicBackupTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private var now = LocalDateTime.of(2026, 3, 10, 9, 30)
    private var bolusing = false
    private var restarts = 0
    private val drive: FakeFolder
    private val tree: Uri

    init {
        val (folder, uri) = FakeFolder.set(File(context.cacheDir.parentFile!!.parentFile, "drive-${System.nanoTime()}"))
        drive = folder
        tree = uri
    }

    private val target = File(context.filesDir, "harmonic-meals/one")

    /** The app at a start: what it says comes from what it stored. */
    private fun start() = HarmonicBackup(context, CoroutineScope(Dispatchers.Unconfined), { now }, { bolusing }, { restarts++ })
    private val jobs = context.getSystemService(JobScheduler::class.java)

    @Before
    fun setUp() {
        context.getSharedPreferences("harmonic-data", Context.MODE_PRIVATE).edit().putBoolean("storeIsAndroids", true).commit()
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(HarmonicData.storeFile(context), null).use { it.execSQL("create table made_up (a)"); it.version = HarmonicData.STORE_VERSION }
        target.parentFile!!.mkdirs()
        target.writeText("first")
    }

    @Test
    fun anEmptyFolderGetsACopyAtOnceAndOneEveryDay() {
        val backup = start()
        assertEquals(BackupState(), backup.state)
        backup.choose(tree.toString())
        assertEquals(listOf("Harmonic 2026-03-10 093000.zip"), drive.names)
        val said = backup.state
        assertEquals("Harmonic", said.folder)
        assertTrue(said.everyDay)
        assertEquals(now, said.last)
        assertEquals(listOf(now), said.copies!!.map { it.at })
        assertNull(said.trouble)
        assertEquals(said.copy(copies = null), start().state)
        // At two the next night.
        val job = jobs.getPendingJob(HarmonicBackup.JOB)!!
        assertEquals(Duration.ofMinutes(16 * 60 + 30).toMillis(), job.minLatencyMillis)
        assertTrue(job.isPersisted)
        now = LocalDateTime.of(2026, 3, 11, 2, 5)
        var done = false
        backup.daily { done = true }
        assertTrue(done)
        assertEquals(2, drive.names.size)
        // Once a day.
        backup.daily {}
        assertEquals(2, drive.names.size)
    }

    /** A new phone must not add an empty copy to those he came to restore. */
    @Test
    fun aFolderThatHoldsCopiesGetsNoneWhenChosen() {
        File(drive.dir, "Harmonic 2026-03-01 020000.zip").writeText("old phone's")
        File(drive.dir, "notes.txt").writeText("his")
        val backup = start()
        backup.choose(tree.toString())
        assertEquals(2, drive.names.size)
        assertNull(backup.state.last)
        assertEquals(1, backup.state.copies!!.size)
        assertTrue(backup.state.everyDay)
    }

    @Test
    fun theNewestSevenThisPhoneMadeAreKeptAndNothingElseIsDeleted() {
        val others = listOf("Harmonic 2026-03-01 020000.zip", "notes.txt").onEach { File(drive.dir, it).writeText("not this phone's") }
        val backup = start()
        backup.choose(tree.toString())
        repeat(9) { now = now.plusDays(1); backup.backUp() }
        val kept = (3..9).map { "Harmonic 2026-03-${10 + it} 093000.zip" }.map { it }
        assertEquals((others + kept).sorted(), drive.names)
        assertFalse(backup.state.backingUp)
    }

    @Test
    fun switchedOffNoneIsMadeByItself() {
        val backup = start()
        backup.choose(tree.toString())
        backup.turnEveryDay(false)
        assertNull(jobs.getPendingJob(HarmonicBackup.JOB))
        now = now.plusDays(1)
        backup.daily {}
        assertEquals(1, drive.names.size)
        assertFalse(start().state.everyDay)
        backup.turnEveryDay(true)
        assertNotNull(jobs.getPendingJob(HarmonicBackup.JOB))
    }

    @Test
    fun aFolderThatDoesNotAnswerIsSaidAndTheLastGoodBackupStands() {
        val backup = start()
        backup.choose(tree.toString())
        val good = now
        drive.away = true
        now = now.plusDays(1)
        backup.daily {}
        assertEquals(BackupTrouble.NO_FOLDER, backup.state.trouble)
        assertNull(backup.state.copies)
        assertTrue(start().state.failed)
        assertEquals(good, start().state.last)
        assertNotNull("tried again the next day", jobs.getPendingJob(HarmonicBackup.JOB))
        // It answers again, but takes no file.
        drive.away = false
        drive.room = 0
        backup.backUp()
        assertEquals(BackupTrouble.NOT_BACKED_UP, backup.state.trouble)
        assertEquals(1, backup.state.copies!!.size)
        drive.room = 1
        backup.backUp()
        assertNull(backup.state.trouble)
        assertFalse(start().state.failed)
    }

    @Test
    fun aCopyIsPutBackAtTheNextStartWithThePhonesOwnDataSavedFirst() {
        val backup = start()
        backup.choose(tree.toString())
        val copy = backup.state.copies!!.single()
        target.writeText("second")
        now = now.plusDays(1)
        backup.restore(copy)
        assertEquals(1, restarts)
        assertTrue(backup.state.restoring)
        assertEquals("nothing has changed before the start", "second", target.readText())
        assertEquals(2, drive.names.size)
        Backup.finish(context)
        assertEquals("first", target.readText())
        val after = start()
        assertEquals(copy.at, after.state.restored)
        assertEquals("the folder is still chosen", "Harmonic", after.state.folder)
        after.look()
        assertEquals("said until he leaves", copy.at, after.state.restored)
        assertNull("once", start().state.restored)
        after.left()
        assertNull(after.state.restored)
        // The copy of what was there is one he can put back too.
        after.restore(after.state.copies!!.first())
        Backup.finish(context)
        assertEquals("second", target.readText())
    }

    /** Each leaves the phone as it was, and nothing to put in place at the next start. */
    @Test
    fun aRestoreThatCannotBeDoneChangesNothing() {
        val backup = start()
        backup.choose(tree.toString())
        val copy = backup.state.copies!!.single()
        target.writeText("second")
        now = now.plusDays(1)
        fun refused(trouble: BackupTrouble = BackupTrouble.NOT_RESTORED) {
            backup.restore(copy)
            assertEquals(trouble, backup.state.trouble)
            assertFalse(backup.state.restoring)
            assertEquals(0, restarts)
            Backup.finish(context)
            assertEquals("second", target.readText())
        }
        bolusing = true
        refused()
        bolusing = false
        drive.room = 0 // his own data cannot be saved
        refused()
        drive.room = 9
        drive.away = true
        refused()
        drive.away = false
        val file = File(drive.dir, copy.name)
        file.writeBytes(file.readBytes().copyOf(200))
        refused()
    }
}
