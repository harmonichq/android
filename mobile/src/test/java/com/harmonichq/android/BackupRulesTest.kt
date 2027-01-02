package com.harmonichq.android

import android.app.backup.BackupAgent
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.app.backup.FullBackupDataOutput
import android.content.Context
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.data.HarmonicData
import com.harmonichq.data.PreBolusRecord
import com.harmonichq.data.SuggestionRecord
import com.jwoglom.controlx2.R
import com.jwoglom.controlx2.db.historylog.HistoryLogTable
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.io.File

/**
 * Which of the app's files Android takes for a cloud backup and for a move to a new phone
 * (docs/adr/adr-187-backup.md). Android's own [BackupAgent] reads the app's rules and walks its
 * folders; only its last step, writing a file to the backup, is replaced by noting the file. The
 * files are empty.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], shadows = [BackupRulesTest.NotingFullBackup::class])
class BackupRulesTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val device = context.createDeviceProtectedStorageContext()

    private fun preferences(name: String) = File(context.dataDir, "shared_prefs/$name.xml")
    private fun database(name: String): File = context.getDatabasePath(name)
    private fun file(name: String) = File(context.filesDir, name)

    /** The history, with the records Day names boluses from, of his meals, of Control-IQ's changes and of tuning rounds, the decisions at each reading, the marks that say how far it was read, and the settings. */
    private val moves = with(HarmonicData.storeFile(context)) {
        listOf("", "-wal", "-shm", ".derived.sqlite", ".kept.sqlite", ".insights.json").map { File(path + it) }
    } + file("harmonic/before-kotlin.sqlite") + listOf("", "-wal", "-shm", ".whole", ".damaged-1766000000000", ".damaged-1766000000000-wal").map { database(HistoryLogTable + it) } +
        listOf(file("harmonic-bolus/requests.log"), SuggestionRecord.file(context), PreBolusRecord.file(context), file(SparkyFitnessLink.RECORD), ControlIqWatch.file(context), TuningRounds.file(context), CarbRiseTest.file(context), OvernightBasalRound.file(context), CarbRatioRound.file(context), OvernightCorrectionRound.file(context)) +
        listOf("2026-03-10.jsonl.gz", "2026-03-11.jsonl").map { File(HarmonicSuggestions.decisions(context), it) } +
        listOf("harmonic-data", "harmonic-history", "harmonic-suggestions", "harmonic-prebolus", "harmonic-tuning", "WearX2", "PumpState").map(::preferences)

    private val stays = listOf("", "-journal", "-wal", "-shm").map { database("harmonic-glucose.db$it") } +
        listOf("dexcom-share-login.bin", "g7-sensor.bin", "tandem-source-password.bin", "tandem-source-account.json", "sparky-fitness-login.bin", "claude-key.bin", "records-pairing.bin").map { File(context.noBackupFilesDir, it) } +
        listOf(PumpForecastRecord.file(context), file("harmonic-control-iq/confirmed"), file("harmonic-problem-report.zip")) +
        // The activity's and the service's logs (setupTimber), and the copy each is trimmed through.
        listOf("MUA", "MUA-pumpx2L", "MWC", "MWC-pumpx2L").flatMap { listOf(file("debugLog-$it.txt"), file("debugLog-$it.txt.tmp")) } +
        // Android keeps a preferences file as .bak while it writes the new one.
        listOf("harmonic-glucose-mark", "LocalStateSyncBus", "MobileClientState", "harmonic-asked", "harmonic-backup", "harmonic-records").flatMap { listOf(preferences(it), File(preferences(it).path + ".bak")) }

    /** One in every other place Android looks, none of them written by the app today. */
    private val elsewhere = listOf(
        File(context.dataDir, "app_new/new"), File(context.getExternalFilesDir(null), "new"),
        File(device.dataDir, "app_new/new"), File(device.filesDir, "new"), device.getDatabasePath("new"), File(device.dataDir, "shared_prefs/new.xml"),
    )

    @Before
    fun setUp() {
        taken.clear()
        // Robolectric does not read this one from the manifest. Android 11 has no such field.
        if (Build.VERSION.SDK_INT >= 31) ReflectionHelpers.setField(context.applicationInfo, "dataExtractionRulesRes", R.xml.data_extraction_rules)
        // Android keeps the rules it read, with the folders of the test before.
        ReflectionHelpers.getStaticField<MutableMap<*, *>>(Class.forName("android.app.backup.FullBackup"), "kPackageBackupSchemeMap").clear()
        (moves + stays + elsewhere).forEach { it.parentFile!!.mkdirs(); it.createNewFile() }
    }

    /** The control: without rules the walk finds the files, so a rule and not the test keeps one out. */
    @Test
    fun withoutRulesAndroidTakesEverythingButTheSignIns() {
        for (rules in listOf("fullBackupContent", "dataExtractionRulesRes")) ReflectionHelpers.setField(context.applicationInfo, rules, 0)
        backUp(CLOUD)
        assertEquals((moves + stays + elsewhere).filter { it.parentFile != context.noBackupFilesDir }.names(), taken.map(::name).sorted())
    }

    @Test
    fun aCloudBackupTakesNothing() {
        backUp(CLOUD)
        assertEquals(emptyList<String>(), taken.map(::name).sorted())
    }

    @Test
    @Config(sdk = [30])
    fun android11TakesNothing() {
        backUp(null)
        assertEquals(emptyList<String>(), taken.map(::name).sorted())
    }

    @Test
    fun aNewPhoneGetsTheHistoryItsMarksAndTheSettingsAndNothingThatStays() {
        backUp(NEW_PHONE)
        assertEquals((moves + elsewhere).names(), taken.map(::name).sorted())
    }

    private fun List<File>.names() = map { name(it) }.sorted()

    /** [destination] is where the copy goes, which Android 11 does not tell the rules. */
    private fun backUp(destination: Int?) {
        val agent = Agent(context)
        if (destination != null) ReflectionHelpers.setField(BackupAgent::class.java, agent, "mBackupDestination", destination)
        agent.onFullBackup(ReflectionHelpers.callConstructor(FullBackupDataOutput::class.java, ClassParameter.from(Long::class.javaPrimitiveType, Long.MAX_VALUE)))
    }

    private class Agent(context: Context) : BackupAgent() {
        init { attachBaseContext(context) }

        /** Hidden in the SDK. Robolectric's own leads to other folders than the app's. */
        @Suppress("unused") fun createCredentialProtectedStorageContext(): Context = baseContext
        override fun onBackup(old: ParcelFileDescriptor?, data: BackupDataOutput?, new: ParcelFileDescriptor?) = Unit
        override fun onRestore(data: BackupDataInput?, version: Int, new: ParcelFileDescriptor?) = Unit
    }

    @Implements(className = "android.app.backup.FullBackup", isInAndroidSdk = false)
    class NotingFullBackup {
        companion object {
            @JvmStatic @Implementation
            fun backupToTar(app: String?, domain: String?, linkDomain: String?, root: String?, path: String, out: FullBackupDataOutput?): Int {
                if (File(path).isFile) taken += File(path)
                return 0
            }
        }
    }

    private companion object {
        /** Android's BackupDestination. */
        const val CLOUD = 0
        const val NEW_PHONE = 1

        /** [file] from the test's own folder down, so a failure can be read. */
        fun name(file: File) = file.canonicalPath.substringAfter("/robolectric-").substringAfter('/')

        val taken = mutableListOf<File>()
    }
}
