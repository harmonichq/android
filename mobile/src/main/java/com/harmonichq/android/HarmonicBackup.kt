package com.harmonichq.android

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.harmonichq.bolus.HarmonicBolus
import com.harmonichq.data.HarmonicData
import com.harmonichq.ui.settings.BackupCopy
import com.harmonichq.ui.settings.BackupLink
import com.harmonichq.ui.settings.BackupState
import com.harmonichq.ui.settings.BackupTrouble
import com.jwoglom.controlx2.shared.util.triggerAppReload
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.LocalDateTime

/**
 * His backups (#452, docs/adr/adr-452-drive-backup.md): copies of the history and settings ([Backup]) in the folder he chose
 * ([BackupFolder]), made once a day, when he asks, and before a copy is put back. The newest [KEPT] that this phone made are kept,
 * and no other file in the folder is ever deleted.
 */
internal class HarmonicBackup(
    private val context: Context,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val now: () -> LocalDateTime = LocalDateTime::now,
    /** A bolus of Harmonic's is in progress: the app must not be restarted under it, and he could not cancel it. */
    private val bolusing: () -> Boolean = { HarmonicBolus.requests(context)?.current() != null },
    private val restart: () -> Unit = { triggerAppReload(context) },
) : BackupLink {
    private val prefs = prefs(context)
    private val folder get() = prefs.getString(FOLDER, null)?.let { BackupFolder(context, Uri.parse(it)) }

    /** One copy is made or put back at a time. */
    private val one = Mutex()

    override var state by mutableStateOf(
        BackupState(
            folder = prefs.getString(FOLDER_NAME, null),
            everyDay = prefs.getBoolean(EVERY_DAY, false),
            last = prefs.getString(LAST, null)?.let(BackupFolder::copy)?.at,
            failed = prefs.getBoolean(FAILED, false),
            restored = prefs.getString(RESTORED, null)?.let(BackupFolder::copy)?.at,
        ),
    )
        private set

    /** He taps while a copy is made on another thread. */
    @Synchronized
    private fun change(to: BackupState.() -> BackupState) {
        state = state.to()
    }

    init {
        // Android forgets the job when the app is stopped by force.
        if (state.everyDay && jobs.getPendingJob(JOB) == null) schedule()
    }

    override fun look() {
        prefs.edit().remove(RESTORED).apply()
        scope.launch { one.withLock { list() } }
    }

    override fun left() {
        change { copy(restored = null, trouble = null) }
    }

    override fun choose(uri: String) {
        scope.launch {
            one.withLock {
                try {
                    val before = prefs.getString(FOLDER, null)
                    val chosen = Uri.parse(uri)
                    context.contentResolver.takePersistableUriPermission(chosen, ACCESS)
                    val name = BackupFolder(context, chosen).name
                    prefs.edit().putString(FOLDER, uri).putString(FOLDER_NAME, name).putBoolean(EVERY_DAY, true).commit()
                    if (uri != before) {
                        // What is said of the last backup is said of this folder.
                        prefs.edit().remove(LAST).remove(FAILED).commit()
                        change { copy(last = null, failed = false, copies = null) }
                        if (before != null) runCatching { context.contentResolver.releasePersistableUriPermission(Uri.parse(before), ACCESS) }
                    }
                    change { copy(folder = name, everyDay = true) }
                    schedule()
                    list()
                    // A folder with copies gets none yet: a new phone would add an empty one to those he came to restore.
                    if (state.copies?.isEmpty() == true) make()
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    Timber.w(e, "HarmonicBackup: the chosen folder does not answer")
                    change { copy(trouble = BackupTrouble.NO_FOLDER) }
                }
            }
        }
    }

    override fun turnEveryDay(on: Boolean) {
        prefs.edit().putBoolean(EVERY_DAY, on).apply()
        change { copy(everyDay = on) }
        if (on) schedule() else jobs.cancel(JOB)
    }

    override fun backUp() {
        change { copy(backingUp = true, trouble = null) }
        scope.launch { one.withLock { make() } }
    }

    /** The day's copy, unless this phone has made one today; [done] is called when it is made or could not be. */
    fun daily(done: () -> Unit) {
        scope.launch {
            one.withLock { if (state.everyDay && state.last?.toLocalDate() != now().toLocalDate()) make() }
            done()
            if (state.everyDay) schedule()
        }
    }

    override fun restore(copy: BackupCopy) {
        change { copy(restoring = true, trouble = null, restored = null) }
        scope.launch {
            one.withLock {
                try {
                    if (bolusing()) throw IOException("a bolus is in progress")
                    val folder = folder ?: throw IOException("no folder")
                    folder.read(copy.name).use { Backup.stage(context, it) }
                    // A new phone with no history has nothing to keep.
                    if (HarmonicData.storeFile(context).exists()) add(folder)
                    if (bolusing()) throw IOException("a bolus is in progress")
                    Backup.commit(context, copy.name, HarmonicBolus.requests(context)?.loggedCarbs().orEmpty().map { it.id })
                    Timber.i("HarmonicBackup: restarting to put %s in place", copy.name)
                    restart()
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    Timber.e(e, "HarmonicBackup: %s not restored", copy.name)
                    Backup.forget(context)
                    change { copy(restoring = false) }
                    list()
                    change { copy(trouble = if (e is Backup.Newer) BackupTrouble.NEWER else BackupTrouble.NOT_RESTORED) }
                }
            }
        }
    }

    /** Makes a copy, then deletes the oldest this phone made. */
    private fun make() {
        change { copy(backingUp = true, trouble = null) }
        try {
            val folder = folder ?: throw IOException("no folder")
            add(folder)
            // The copy is made: one that cannot be deleted is tried again after the next.
            try {
                keepNewest(folder)
            } catch (e: IOException) {
                Timber.w(e, "HarmonicBackup: old copies not deleted")
            }
        } catch (e: Exception) {
            Timber.e(e, "HarmonicBackup: not backed up")
            prefs.edit().putBoolean(FAILED, true).commit()
            change { copy(failed = true) }
        }
        list()
        change { copy(backingUp = false) }
    }

    /** Makes a copy in the app's cache and puts it in [folder] whole. */
    private fun add(folder: BackupFolder) {
        val at = now().withNano(0)
        val name = BackupFolder.nameAt(at)
        val here = File(context.cacheDir, "harmonic-backup").apply { deleteRecursively(); mkdirs() }
        try {
            val file = File(here, name)
            Backup.make(context, file)
            folder.write(name, file)
            Timber.i("HarmonicBackup: %s made, %d bytes", name, file.length())
        } finally {
            here.deleteRecursively()
        }
        prefs.edit().putStringSet(MADE, made() + name).putString(LAST, name).remove(FAILED).commit()
        change { copy(last = at, failed = false) }
    }

    private fun keepNewest(folder: BackupFolder) {
        val made = made()
        for (copy in folder.copies().filter { it.name in made }.drop(KEPT)) {
            folder.delete(copy.name)
            prefs.edit().putStringSet(MADE, made() - copy.name).commit()
        }
    }

    private fun made(): Set<String> = prefs.getStringSet(MADE, null).orEmpty()

    /** Reads the folder for the page. */
    private fun list() {
        val folder = folder ?: return
        try {
            val copies = folder.copies()
            change { copy(copies = copies, trouble = BackupTrouble.NOT_BACKED_UP.takeIf { failed }) }
        } catch (e: IOException) {
            Timber.w(e, "HarmonicBackup: the folder does not answer")
            change { copy(copies = null, trouble = BackupTrouble.NO_FOLDER) }
        }
    }

    private val jobs get() = context.getSystemService(JobScheduler::class.java)

    /** Asks Android for the next day's backup, some time after [HOUR] at night, once there is a network. */
    private fun schedule() {
        val at = now()
        val next = at.toLocalDate().atTime(HOUR, 0).let { if (it > at) it else it.plusDays(1) }
        jobs.schedule(
            JobInfo.Builder(JOB, ComponentName(context, BackupJob::class.java))
                .setMinimumLatency(Duration.between(at, next).toMillis())
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .build(),
        )
    }

    companion object {
        /** Copies of this phone's that are kept. */
        const val KEPT = 7
        private const val HOUR = 2
        const val JOB = 452
        private const val ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

        private const val FOLDER = "folder"
        private const val FOLDER_NAME = "folderName"
        private const val EVERY_DAY = "everyDay"
        private const val LAST = "last"
        private const val FAILED = "failed"
        private const val MADE = "made"
        private const val RESTORED = "restored"

        /** A file of its own, which stays on this phone and is in no copy (data_extraction_rules.xml). */
        private fun prefs(context: Context) = context.getSharedPreferences("harmonic-backup", Context.MODE_PRIVATE)

        /** The copy called [name] is in place, for the page to say so. */
        fun restored(context: Context, name: String) {
            prefs(context).edit().putString(RESTORED, name).commit()
        }

        private var instance: HarmonicBackup? = null

        /** Null on Android 10 and earlier, where Google Drive offers no folder and SQLite cannot copy a database in use. */
        @Synchronized
        fun of(context: Context): HarmonicBackup? =
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) null
            else instance ?: HarmonicBackup(context.applicationContext).also { instance = it }
    }
}

/** The day's backup, when Android starts it. */
class BackupJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val backup = HarmonicBackup.of(this) ?: return false
        backup.daily { jobFinished(params, false) }
        return true
    }

    /** Stopped before it was done, by Android or for want of a network: tried again later. */
    override fun onStopJob(params: JobParameters) = true
}
