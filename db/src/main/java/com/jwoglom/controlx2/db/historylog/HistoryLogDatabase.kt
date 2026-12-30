package com.jwoglom.controlx2.db.historylog

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.jwoglom.controlx2.db.util.Converters

/** Harmonic (#452): a backup of a later one is not restored. */
const val HistoryLogVersion = 5

@Database(entities = [HistoryLogItem::class], version = HistoryLogVersion, exportSchema = false)
@TypeConverters(Converters::class)
abstract class HistoryLogDatabase : RoomDatabase() {
    abstract fun historyLogDao(): HistoryLogDao

    companion object {
        @Volatile
        private var INSTANCE: HistoryLogDatabase? = null

        fun getDatabase(context: Context): HistoryLogDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE?.let { return it } // Harmonic (#179): one opener for the file, whichever thread asks first
                val instance = Room.databaseBuilder(
                        context.applicationContext,
                        HistoryLogDatabase::class.java,
                        HistoryLogTable
                    ).addMigrations(*HistoryLogMigrations)
                    .openHelperFactory(com.harmonichq.history.HistoryFile) // Harmonic (#179): a file that cannot open is not a crash
                    .build()
                INSTANCE = instance
                return instance
            }
        }
    }
}

val HistoryLogMigrations: Array<Migration> get() = arrayOf(DbMigration1_2, DbMigration2_3, DbMigration3_4, DbMigration4_5)

val DbMigration1_2: Migration = object : Migration(1, 2) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL("ALTER TABLE $HistoryLogTable "
                + " ADD COLUMN pumpTime INTEGER NOT NULL DEFAULT(0)");
    }
}

val DbMigration2_3: Migration = object : Migration(2, 3) {
    override fun migrate(database: SupportSQLiteDatabase) {
        // Add the raw pump clock column (local wall-clock seconds since 2008-01-01).
        database.execSQL(
            "ALTER TABLE $HistoryLogTable ADD COLUMN pumpTimeSec INTEGER NOT NULL DEFAULT 0"
        )
        // Backfill from the existing pumpTime column. pumpTime is stored as fake-UTC
        // epoch millis by Room's TypeConverter, where:
        //   storedMillis = (pumpTimeSec + JANUARY_1_2008_UNIX_EPOCH) * 1000
        // So: pumpTimeSec = (storedMillis / 1000) - 1199145600
        database.execSQL(
            "UPDATE $HistoryLogTable SET pumpTimeSec = (pumpTime / 1000) - 1199145600"
        )
    }
}

val DbMigration3_4: Migration = object : Migration(3, 4) {
    override fun migrate(database: SupportSQLiteDatabase) {
        // Up to version 3, typeId was PumpX2's, which is wrong for some records (see headerTypeId).
        // Relabel those from the record's own header.
        val mislabeled = mutableListOf<LongArray>()
        database.query("SELECT seqId, pumpSid, typeId, cargo FROM $HistoryLogTable").use {
            while (it.moveToNext()) {
                val typeId = headerTypeId(it.getBlob(3))
                if (typeId != it.getInt(2)) {
                    mislabeled.add(longArrayOf(typeId.toLong(), it.getLong(0), it.getLong(1)))
                }
            }
        }
        database.compileStatement(
            "UPDATE $HistoryLogTable SET typeId = ? WHERE seqId = ? AND pumpSid = ?"
        ).use { update ->
            mislabeled.forEach { row ->
                row.forEachIndexed { i, value -> update.bindLong(i + 1, value) }
                update.executeUpdateDelete()
            }
        }
    }
}

// Harmonic (#405): the index of HistoryLogItem, by the name Room gives it. No record changes.
val DbMigration4_5: Migration = object : Migration(4, 5) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL("CREATE INDEX index_${HistoryLogTable}_typeId_pumpSid_seqId ON $HistoryLogTable (typeId, pumpSid, seqId)")
    }
}
