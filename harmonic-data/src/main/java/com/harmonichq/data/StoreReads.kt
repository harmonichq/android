package com.harmonichq.data

import android.content.Context
import android.database.Cursor
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import timber.log.Timber

/** Rows of one SQL query, each a list of its columns' values: Long, Double, String or null. [args] are bound as text. */
fun interface Rows {
    fun rows(sql: String, args: List<String>): List<List<Any?>>
}

/** The app's own reads of the engine's live store ([HarmonicData.storeFile]). Every one goes through [read]. */
object StoreReads {
    /** Android's own handler deletes a file it finds damaged, even one opened only to read. The store has carbs that are nowhere else. */
    private val neverDelete = DatabaseErrorHandler { Timber.e("StoreReads: the store read as damaged; it is left as it is") }

    /** Runs [read] on the store. Throws when it cannot be read, or is not there. Call it off the main thread. */
    fun <T> read(context: Context, read: (Rows) -> T): T =
        SQLiteDatabase.openDatabase(HarmonicData.storeFile(context).path, null, SQLiteDatabase.OPEN_READONLY, neverDelete).use { db ->
            read { sql, args -> rows(db, sql, args) }
        }

    private fun rows(db: SQLiteDatabase, sql: String, args: List<String>): List<List<Any?>> =
        db.rawQuery(sql, args.toTypedArray()).use { c ->
            buildList {
                while (c.moveToNext()) add((0 until c.columnCount).map { i ->
                    when (c.getType(i)) {
                        Cursor.FIELD_TYPE_NULL -> null
                        Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
                        Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
                        else -> c.getString(i)
                    }
                })
            }
        }
}
