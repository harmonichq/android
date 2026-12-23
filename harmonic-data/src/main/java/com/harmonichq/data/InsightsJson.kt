package com.harmonichq.data

import com.harmonichq.ui.insights.Acknowledgment
import com.harmonichq.ui.insights.Analyze
import com.harmonichq.ui.insights.ArmBin
import com.harmonichq.ui.insights.ArmTrace
import com.harmonichq.ui.insights.Assessed
import com.harmonichq.ui.insights.BasalSlot
import com.harmonichq.ui.insights.Candidate
import com.harmonichq.ui.insights.CaseFile
import com.harmonichq.ui.insights.CaseSummary
import com.harmonichq.ui.insights.Changes
import com.harmonichq.ui.insights.Comparison
import com.harmonichq.ui.insights.CountSentence
import com.harmonichq.ui.insights.Ending
import com.harmonichq.ui.insights.Estimate
import com.harmonichq.ui.insights.FindingRow
import com.harmonichq.ui.insights.Findings
import com.harmonichq.ui.insights.Guidance
import com.harmonichq.ui.insights.IcBlock
import com.harmonichq.ui.insights.InsightsAnswers
import com.harmonichq.ui.insights.Low
import com.harmonichq.ui.insights.Maturing
import com.harmonichq.ui.insights.MealRun
import com.harmonichq.ui.insights.Night
import com.harmonichq.ui.insights.OutcomePattern
import com.harmonichq.ui.insights.OutcomeRow
import com.harmonichq.ui.insights.ServedAs
import com.harmonichq.ui.insights.SettingMember
import com.harmonichq.ui.insights.Span
import com.harmonichq.ui.insights.TraceBin
import com.harmonichq.ui.insights.Traces
import com.harmonichq.ui.insights.Trial
import org.json.JSONArray
import org.json.JSONObject

/**
 * Insights' answers as `harmonic_data/server.py` writes them, into Insights' types. Each
 * candidate's state token comes back beside them: a Snooze or a Done names the card it was made
 * on, and the engine refuses one whose card it no longer serves.
 */
internal object InsightsJson {
    class Read(val answers: InsightsAnswers, val tokens: Map<String, String>)

    fun read(o: JSONObject): Read {
        val candidates = o.getJSONObject("guidance").getJSONArray("candidates").objects()
        val findings = o.getJSONObject("findings")
        val analyze = o.getJSONObject("analyze")
        val cases = o.getJSONObject("cases")
        return Read(
            InsightsAnswers(
                guidance = Guidance(candidates.map(::candidate)),
                findings = Findings(
                    findings.getJSONArray("rows").objects().map(::row),
                    findings.getJSONArray("outcome_patterns").objects().map(::outcomePattern),
                ),
                analyze = Analyze(
                    analyze.getJSONArray("basal").objects().map(::basalSlot),
                    analyze.getJSONArray("ic_blocks").objects().map(::icBlock),
                ),
                cases = cases.keys().asSequence().associateWith { case(cases.getJSONObject(it)) },
                changes = changes(o.getJSONObject("changes")),
            ),
            candidates.filter { !it.isNull("state_token") }
                .associate { it.getString("subject") to it.getString("state_token") },
        )
    }

    private fun candidate(o: JSONObject) = Candidate(
        subject = o.getString("subject"),
        kind = o.getString("kind"),
        title = o.getString("title"),
        units = o.str("units"),
        priority = o.int("priority"),
        admitted = o.getBoolean("admitted"),
        queued = o.getBoolean("queued"),
        setAside = o.getBoolean("set_aside"),
        decidedAt = o.str("decided_at"),
        acknowledgment = o.optJSONObject("acknowledgment")?.let { Acknowledgment(it.getString("state")) },
    )

    private fun row(o: JSONObject) = FindingRow(
        id = o.getString("id"),
        kind = o.getString("kind"),
        title = o.getString("title"),
        chips = o.getJSONArray("chips").strings(),
        countSentences = o.optJSONArray("count_sentences")?.let(::sentences),
        parameter = o.str("parameter"),
        span = o.optJSONObject("span")?.let { Span(it.getInt("start_min"), it.getInt("end_min")) },
        members = o.optJSONArray("members")?.objects()?.map { SettingMember(it.getInt("start_min")) },
        servedAs = o.optJSONObject("served_as")?.let { ServedAs(it.optJSONArray("count_sentences")?.let(::sentences)) },
    )

    private fun sentences(a: JSONArray) =
        a.objects().map { CountSentence(it.getInt("count"), it.getInt("denominator"), it.getString("noun")) }

    private fun outcomePattern(o: JSONObject) = OutcomePattern(
        key = o.getString("key"),
        title = o.getString("title"),
        collapse = o.str("collapse") ?: "remain_pattern",
        action = o.str("action"),
        wide = o.getBoolean("wide"),
    )

    private fun basalSlot(o: JSONObject) = BasalSlot(
        slot = o.getInt("slot"),
        current = o.getDouble("current"),
        recommended = o.num("recommended"),
        days = o.getInt("days"),
        assertsMove = assertsMove(o),
        estimate = o.optJSONObject("estimate")?.let(::estimate),
        nightRoster = o.getJSONArray("night_roster").objects()
            .map { Night(it.getString("date"), it.getDouble("delivered_rate"), it.num("glucose_entry"), it.num("glucose_exit")) },
        lows = o.optJSONArray("lows")?.objects().orEmpty().map { Low(it.getString("t"), it.getDouble("bg")) },
    )

    private fun icBlock(o: JSONObject) = IcBlock(
        blockId = o.getInt("block_id"),
        startMin = o.getInt("start_min"),
        endMin = o.getInt("end_min"),
        currentValues = o.getJSONArray("current_values").let { a -> (0 until a.length()).map(a::getDouble) },
        recommended = o.num("recommended"),
        assertsMove = assertsMove(o),
        estimate = estimate(o.getJSONObject("estimate")),
        countedRuns = o.getJSONArray("counted_runs").objects()
            .map { MealRun(it.getDouble("true_ic"), it.str("t"), it.num("carbs"), it.num("start_bg"), it.num("outcome_bg"), it.num("share") ?: 1.0) },
        byFactor = o.num("by_factor"),
        lowDays = o.int("low_days"),
        windowDays = o.int("window_days"),
    )

    // An answer kept before the app served something says nothing of it. Here: it holds only those that assert a move.
    private fun assertsMove(o: JSONObject) = o.optBoolean("asserts_move", true)

    private fun estimate(o: JSONObject) = Estimate(o.getDouble("value"), o.getDouble("lo"), o.getDouble("hi"))

    private fun case(o: JSONObject): CaseFile {
        val traces = o.getJSONObject("traces")
        val window = traces.getJSONArray("window_min")
        return CaseFile(
            Traces(
                anchor = traces.getString("anchor"),
                windowMin = window.getInt(0) to window.getInt(1),
                pattern = traces.getJSONArray("pattern").objects().map(::traceBin),
                typical = traces.getJSONArray("typical").objects().map(::traceBin),
            ),
            o.optJSONObject("summary")?.let { CaseSummary(it.getInt("claimed"), it.getInt("denominator"), it.getString("noun")) },
        )
    }

    // A bin with no reading is served with null figures: NaN, which a chart skips.
    private fun traceBin(o: JSONObject) =
        TraceBin(o.getInt("minute"), o.optDouble("median"), o.optDouble("p25"), o.optDouble("p75"))

    private fun changes(o: JSONObject) = Changes(
        activeId = o.str("active_id"),
        activeKind = o.str("active_kind"),
        canFinishTrial = o.getBoolean("can_finish_trial"),
        trials = o.getJSONArray("trials").objects().map(::trial),
    )

    private fun trial(o: JSONObject) = Trial(
        id = o.getString("id"),
        parameter = o.getString("parameter"),
        before = o.num("before"),
        after = o.num("after"),
        block = o.optJSONArray("block")?.let { it.getInt(0) to it.getInt(1) },
        changedAt = o.getString("changed_at"),
        state = o.getString("state"),
        maturing = o.getJSONObject("maturing").let { Maturing(it.getInt("days_elapsed"), it.getInt("days_required")) },
        reassessment = o.optJSONObject("reassessment")?.let(::comparison),
        targetMetrics = o.getJSONArray("target_metrics").strings(),
        ending = o.optJSONObject("ending")?.let { e ->
            Ending(e.getJSONArray("outcomes").objects().map { Assessed(it.getString("key"), it.str("state") ?: "") })
        },
    )

    private fun comparison(o: JSONObject) = Comparison(
        outcomes = o.getJSONArray("outcomes").objects()
            .map { OutcomeRow(it.getString("key"), it.getString("unit"), it.num("before"), it.num("after")) },
        before = arm(o.getJSONObject("before")),
        after = arm(o.getJSONObject("after")),
    )

    private fun arm(o: JSONObject) = ArmTrace(
        o.getInt("episodes"),
        o.getJSONArray("bins").objects()
            .map { ArmBin(it.getInt("t"), it.optDouble("median"), it.optDouble("p25"), it.optDouble("p75")) },
    )

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map(::getJSONObject)
    private fun JSONArray.strings(): List<String> = (0 until length()).map(::getString)
    private fun JSONObject.num(key: String): Double? = if (isNull(key)) null else getDouble(key)
    private fun JSONObject.int(key: String): Int? = if (isNull(key)) null else getInt(key)
    private fun JSONObject.str(key: String): String? = if (isNull(key)) null else getString(key)
}
