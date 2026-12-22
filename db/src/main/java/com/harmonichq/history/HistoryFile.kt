package com.harmonichq.history

import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteException
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import timber.log.Timber
import java.io.File
import java.io.IOException

/**
 * Opens the pump history file for Room so that no failure to open it reaches a reader (#179,
 * docs/adr/adr-179-history-file.md). History is a record: the pump connection and boluses do not
 * need it, and the pump can be asked for it again.
 *
 * - A damaged file is renamed beside itself, never deleted, and an empty one starts in its place.
 * - A file this build cannot open but another might (written by a newer version, an upgrade that
 *   failed, a full disk) is left as it is. Until the process ends history is kept in memory, and
 *   the file is not tried again before then.
 *
 * [state] says which, for the notice and for whatever must not work from missing history.
 */
object HistoryFile : SupportSQLiteOpenHelper.Factory {
    sealed interface State {
        /** Nothing has read history since the process started. */
        data object NotOpened : State

        /**
         * History is kept in its file. [damaged] is the newest file set aside, at this start or an
         * earlier one. Unless it is [whole], records are known to be missing that the pump may still
         * have: one could not be stored, or history was not kept in this file for a while.
         */
        data class Open(val damaged: File? = null, val whole: Boolean = true) : State

        data class Unavailable(val why: Why) : State
    }

    enum class Why { NEWER_VERSION, CANNOT_OPEN, CANNOT_WRITE }

    private val current = MutableStateFlow<State>(State.NotOpened)
    val state: StateFlow<State> = current.asStateFlow()

    override fun create(configuration: Configuration): SupportSQLiteOpenHelper = Opener(configuration)

    /** How many records could not be stored since the process started: what read history before the last one may lack it. */
    @Volatile var failedWrites = 0
        private set

    /** Fetches that asked for every missing record and could store what came, and still lacked some. */
    private var inVain = 0

    /** Whether records are missing, kept across restarts. */
    private var mark: Mark? = null

    /**
     * Runs [insert], which stores a record. When the disk cannot take it, history is unavailable until
     * [fetched] says the records are there; the failure still goes to the caller.
     */
    suspend fun writing(insert: suspend () -> Unit) {
        try {
            insert()
        } catch (e: SQLiteException) {
            synchronized(this) {
                inVain = 0
                mark?.missing()
                // The state first: whoever reads the new count then sees that history is unavailable.
                current.update { if (it is State.Open) State.Unavailable(Why.CANNOT_WRITE) else it }
                failedWrites++
            }
            throw e
        }
    }

    /**
     * A fetch has asked the pump for every record history lacked, and was not cut off. [failedBefore]
     * is [failedWrites] as it began, [lacking] whether some are still missing. Those are taken as gone
     * from the pump once [ENOUGH_ASKS] fetches have asked in vain.
     */
    @Synchronized
    fun fetched(lacking: Boolean, failedBefore: Int) {
        val now = current.value
        if (failedWrites != failedBefore || (now != State.Unavailable(Why.CANNOT_WRITE) && (now as? State.Open)?.whole != false)) return
        if (lacking && ++inVain < ENOUGH_ASKS) return
        inVain = 0
        mark?.whole()
        current.value = (now as? State.Open)?.copy(whole = true) ?: State.Open()
    }

    /**
     * One empty file beside the history, named for whether records are missing from it. It is there
     * before the disk fills, because a full disk takes no more data but still renames a file.
     */
    private class Mark(history: File) {
        private val whole = File(history.path + ".whole")
        private val missing = File(history.path + ".missing")
        val isWhole get() = !missing.exists()

        fun start() { if (isWhole) make(whole) }
        fun missing() { if (!missing.exists() && !whole.renameTo(missing)) make(missing) }
        fun whole() { if (!missing.renameTo(whole)) missing.delete() }

        private fun make(file: File) {
            try {
                file.createNewFile()
            } catch (e: IOException) {
                Timber.e(e, "HistoryFile: %s could not be made", file.name)
            }
        }
    }

    private class Opener(private val config: Configuration) : SupportSQLiteOpenHelper {
        private val framework = FrameworkSQLiteOpenHelperFactory()
        private val callback = SettingAside(config, lock = this) { mark.missing() }
        private val file = helper(config.name, callback)
        private val memory by lazy { helper(null, config.callback) }
        private var inMemory = false
        private val mark = Mark(config.context.getDatabasePath(config.name)).also { HistoryFile.mark = it }

        /** The open database found sound, so only a newly opened one is checked. */
        private var sound: SupportSQLiteDatabase? = null

        private fun helper(name: String?, callback: SupportSQLiteOpenHelper.Callback) =
            framework.create(Configuration.builder(config.context).name(name).callback(callback).build())

        override val databaseName: String? get() = config.name
        override val writableDatabase: SupportSQLiteDatabase get() = open()
        override val readableDatabase: SupportSQLiteDatabase get() = open()

        override fun setWriteAheadLoggingEnabled(enabled: Boolean) = file.setWriteAheadLoggingEnabled(enabled)

        @Synchronized
        override fun close() {
            file.close()
            if (inMemory) memory.close()
        }

        @Synchronized
        private fun open(): SupportSQLiteDatabase {
            if (inMemory) return memory.writableDatabase
            return try {
                openFile()
            } catch (e: RuntimeException) {
                Timber.e(e, "HistoryFile: cannot be opened; history is kept in memory until the app starts again")
                file.close()
                inMemory = true
                mark.missing() // what the pump sends now is not in the file when it opens again
                memory.writableDatabase.also {
                    current.value = State.Unavailable(if (callback.newer) Why.NEWER_VERSION else Why.CANNOT_OPEN)
                }
            }
        }

        private fun openFile(): SupportSQLiteDatabase {
            var db = file.writableDatabase
            if (db === sound) return db
            if (!isSound(db)) {
                callback.onCorruption(db)
                db = file.writableDatabase
            }
            sound = db
            synchronized(HistoryFile) {
                mark.start()
                // Opened again after damage met while the app runs, it still lacks a record that failed.
                current.update { if (it == State.Unavailable(Why.CANNOT_WRITE)) it else State.Open(damaged(), mark.isWhole) }
            }
            return db
        }

        private fun damaged() = config.context.getDatabasePath(config.name).let { file ->
            file.parentFile?.listFiles { f -> f.name.matches(Regex(Regex.escape(file.name + DAMAGED) + "\\d+")) }?.maxByOrNull { it.name }
        }

        /**
         * Android notices damage only where it reads, so an unread page would fail a later query. Only
         * damage counts: a check that fails for another reason leaves the file as it is.
         */
        private fun isSound(db: SupportSQLiteDatabase) = try {
            db.query("PRAGMA quick_check(1)").use { it.moveToFirst() && it.getString(0) == "ok" }
        } catch (e: SQLiteDatabaseCorruptException) {
            false
        }
    }

    /** Room's own callback, with Android's answer to a damaged file (delete it) replaced. */
    private class SettingAside(private val config: Configuration, private val lock: Any, private val setAside: () -> Unit) :
        SupportSQLiteOpenHelper.Callback(config.callback.version) {
        var newer = false
            private set

        override fun onConfigure(db: SupportSQLiteDatabase) = config.callback.onConfigure(db)
        override fun onCreate(db: SupportSQLiteDatabase) = config.callback.onCreate(db)
        override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) =
            config.callback.onUpgrade(db, oldVersion, newVersion)
        override fun onOpen(db: SupportSQLiteDatabase) = config.callback.onOpen(db)

        override fun onDowngrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
            newer = true
            config.callback.onDowngrade(db, oldVersion, newVersion)
        }

        /** Also called from a query that meets damage, so [lock] keeps the file from being opened as it moves. */
        override fun onCorruption(db: SupportSQLiteDatabase): Unit = synchronized(lock) {
            if (db.isOpen) db.close()
            val file = config.context.getDatabasePath(config.name)
            if (!file.exists()) return
            val aside = File(file.path + DAMAGED + System.currentTimeMillis())
            check(file.renameTo(aside)) { "a damaged history could not be set aside" }
            setAside()
            // Its journals are part of it: whoever reads the kept file needs them beside it.
            listOf("-wal", "-shm", "-journal").forEach { File(file.path + it).renameTo(File(aside.path + it)) }
            Timber.e("HistoryFile: damaged; kept as %s and started again empty", aside.name)
        }
    }

    private const val DAMAGED = ".damaged-"
    private const val ENOUGH_ASKS = 3
}
