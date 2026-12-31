package com.harmonichq.data.store

import com.harmonichq.analysis.python.round
import com.harmonichq.data.SentBoluses
import kotlin.math.abs

/**
 * How much of a bolus sent from the app was for food and how much was a correction, which the pump records as all
 * food or neither (`harmonic_data/parts.py`, #330, docs/adr/adr-330-food-and-correction.md). `app_parts`, beside the engine's tables, has
 * a row for each such bolus with what the app wrote down when it sent it, in units, NULL where it wrote none.
 */
internal class BolusParts(private val store: StoreFile) {
    init {
        store.create("CREATE TABLE IF NOT EXISTS app_parts (seq_num INTEGER PRIMARY KEY, worked REAL, for_carbs REAL, taken REAL)")
    }

    /** Puts the parts into the [boluses] as the pump's events make them, so that writing them again changes nothing. After [FilledSettings.restore], whose carb ratio they can need. */
    fun restore(boluses: List<MutableMap<String, Any?>>) {
        for (row in boluses) {
            val (worked, forCarbs, taken) = store.rows("SELECT worked, for_carbs, taken FROM app_parts WHERE seq_num = ?", row["seq_num"]!!).singleOrNull() ?: continue
            val (food, correction) = parts(row["requested_insulin"], row["carbs"], row["carb_ratio"], worked, forCarbs, taken) ?: continue
            row["food_insulin"] = food
            row["correction_insulin"] = correction
        }
    }

    /**
     * Gives the stored boluses sent from the app their parts, where these are known; returns how many changed. [askedAt]: when each
     * was asked for, in seconds since 1970, by sequence number. [sent]: what the app wrote down. [others]: also
     * boluses the phone has no events of. After [FilledSettings.fill], whose carb ratio they can need.
     */
    fun fill(askedAt: Map<Long, Long>, sent: List<SentBoluses.Sent>, others: Boolean = false): Int {
        for ((seq, at) in askedAt) {
            val (units, carbs, options, held) = store.rows("SELECT requested_insulin, ifnull(carbs, 0.0), bolus_options, app_parts.seq_num FROM bolus_events LEFT JOIN app_parts USING (seq_num) " +
                "WHERE seq_num = ? AND (app_parts.seq_num IS NOT NULL OR $NO_PARTS OR $NO_PARTS_EXTENDED)", seq).singleOrNull() ?: continue
            val wrote = writtenDown(sent, at, units as Double, carbs as Double)
            // Another app can have sent an extended one: only what this app wrote down says that it did (#324).
            if (options == FilledSettings.SENT_EXTENDED && held == null && wrote == null) continue
            // What was found before stays, and what was written down since is added.
            store.change("INSERT OR IGNORE INTO app_parts (seq_num) VALUES (?)", seq)
            store.change("UPDATE app_parts SET worked = ifnull(worked, ?), for_carbs = ifnull(for_carbs, ?), taken = ifnull(taken, ?) WHERE seq_num = ?",
                wrote?.worked?.div(100.0), wrote?.forCarbs?.div(100.0), wrote?.taken?.div(100.0), seq)
        }
        if (others) store.change("INSERT OR IGNORE INTO app_parts (seq_num) SELECT seq_num FROM bolus_events WHERE $NO_PARTS")
        var changed = 0
        for (row in store.rows("SELECT seq_num, t, food_insulin, correction_insulin, requested_insulin, carbs, carb_ratio, worked, for_carbs, taken " +
            "FROM app_parts JOIN bolus_events USING (seq_num)")) {
            val parts = parts(row[4], row[5], row[6], row[7], row[8], row[9]) ?: continue
            if (StoreFile.same(parts.first, row[2]) && StoreFile.same(parts.second, row[3])) continue
            store.change("UPDATE bolus_events SET food_insulin = ?, correction_insulin = ? WHERE seq_num = ?", parts.first, parts.second, row[0])
            store.touch(row[1] as String)
            changed++
        }
        if (changed > 0) store.advanceRevision()
        return changed
    }

    /** What the app wrote down of the bolus asked for [at], or null. */
    private fun writtenDown(sent: List<SentBoluses.Sent>, at: Long, units: Double, carbs: Double): SentBoluses.Sent? =
        sent.filter { abs(it.t / 1000.0 - at) <= SAME_BOLUS && abs(it.hundredths - units * 100) <= 1 && it.carbs.toLong() == round(carbs) }
            .minByOrNull { abs(it.t / 1000.0 - at) }

    /**
     * The food and correction parts, which make the size worked out, or the one sent where the app wrote no other down. Null where it is not known what the
     * carbs needed. A correction that would take off from the food leaves no part.
     */
    private fun parts(units: Any?, carbs: Any?, ratio: Any?, worked: Any?, forCarbs: Any?, taken: Any?): Pair<Double, Double>? {
        val needed = forCarbs as Double? ?: when {
            carbs == null || carbs == 0.0 -> 0.0
            ratio == null || ratio == 0.0 -> return null
            else -> carbs as Double / ratio as Double
        }
        val whole = (worked ?: units) as Double
        val food = round(minOf(maxOf(needed - (taken as Double? ?: 0.0), 0.0), whole), 2)
        return food to round(whole - food, 2)
    }

    private companion object {
        /** As the app sends one: all food, to the pump's 32-bit rounding, or neither part. Any other has its parts from the pump. */
        private const val WHOLE = "correction_insulin = 0 AND (food_insulin = 0 OR abs(food_insulin - requested_insulin) < 0.005)"
        const val NO_PARTS = "bolus_options = ${FilledSettings.SENT} AND $WHOLE"
        const val NO_PARTS_EXTENDED = "bolus_options = ${FilledSettings.SENT_EXTENDED} AND $WHOLE"

        /** The app writes a bolus down within this many seconds of when the pump has it asked for. */
        const val SAME_BOLUS = 180.0
    }
}
