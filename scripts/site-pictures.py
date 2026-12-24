#!/usr/bin/env python3
"""Pulls the docs site's real cases out of a copy of Harmonic's history, for docs/site-pictures.md.

    ./gradlew :harmonic-data:fetchHarmonicEngine
    python3 scripts/site-pictures.py <copy of the history database> <empty working folder>

It writes the four Kotlin files of real data that RealMomentPictureTests draws from: RealDay,
RealOverview, RealInsights and the glucose in RealMoments. Only a change to the data needs it. A
redesign needs the pictures drawn again and nothing more (docs/site-pictures.md).

Each case is worked out as the app would have on that day: on a copy of the history cut at the case's
record, by the pinned engine, through the phone's own harmonic_data. The database given is only read,
and its copies are deleted. Every date written is made up: all are moved by one number of whole weeks.
"""

import json
import os
import re
import shutil
import sqlite3
import sys
from datetime import datetime, timedelta

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path[:0] = [f"{ROOT}/harmonic-data/build/harmonic-engine/python", f"{ROOT}/harmonic-data/src/main/python"]
TESTS = f"{ROOT}/harmonic-ui/src/test/java/com/harmonichq/ui"

# The ledger: each case by the number the pump gave a record then, a `seq_num` of basal_events. The
# numbers find the moment in Connor's database and say nothing about it to anyone else. docs/site-pictures.md
# has why each was picked and the pictures drawn from it.
DAY = 3078392  # During the low at 5:49 PM.
LOW_ASKED = 3078772  # That evening, when Day asks about it.
OVERVIEW = 3136815
INSIGHTS = [  # Each day's first record: the engine answers over finished days.
    ("beforeTheChange", 3039187, "The engine suggests 0.86 from 6:00 AM, over the 0.72 on the pump, and a lower carb ratio from 11 AM."),
    ("changeFollowed", 3088848, "0.86 is on the pump: day 12 of 14."),
]
MOMENTS = {  # The first record after each moment's last reading.
    "highAndSuggested": 3064312,
    "fallingAndCarbsNeeded": 3080855,
    "easingDown": 3101131,
    "fallingBeforeMeal": 3072522,
}
SUNDAY = datetime(2025, 5, 25)  # The made-up date of DAY, as the tests have it. Every other date moves with it.

DATED = {"cgm_readings": "t", "basal_events": "t", "bolus_events": "t", "carb_entries": "t", "pump_events": "t",
         "iob_events": "t", "prompt_responses": "answered_at", "profile_settings": "captured_at", "plan_history": "applied_at"}
FOLLOW_UP = ("follow_up_records", "follow_up_requests", "follow_up_frontier", "guidance_preferences")


def copy_until(source, target, until):
    """The history as it stood just before [until]. Its follow-up is emptied, and the engine finds it again."""
    shutil.copyfile(source, target)
    db = sqlite3.connect(target)
    db.execute("delete from credentials")
    for table, column in DATED.items():
        db.execute(f"delete from {table} where {column} >= ?", (until,))
    for table in FOLLOW_UP:
        db.execute(f"delete from {table}")
    db.commit()
    db.execute("vacuum")
    db.close()
    return target


# --- Kotlin ---------------------------------------------------------------------------------


def num(v):
    return "null" if v is None else repr(round(float(v), 4))


def whole(v):
    return "null" if v is None else str(int(v))


def yes(v):
    return "true" if v else "false"


def text(s):
    return "null" if s is None else json.dumps(s, ensure_ascii=False).replace("$", "\\$")


def call(name, *args):
    return f"{name}({', '.join(args)})"


def listed(items):
    return call("listOf", *items)


def lines(items, indent, width=170):
    """[items] with their commas, as many to a line as fit."""
    out, line = [], ""
    for item in items:
        item += ","
        if line and len(indent) + len(line) + 1 + len(item) > width:
            out.append(indent + line)
            line = item
        else:
            line = f"{line} {item}" if line else item
    return "\n".join(out + [indent + line] if line else out)


moved_by = timedelta()  # Set in main, from DAY.


def moved(t):
    return datetime.fromisoformat(t) - moved_by


def write(path, body):
    with open(f"{TESTS}/{path}", "w") as f:
        f.write(body)
    print(path)


# --- Day --------------------------------------------------------------------------------------


def write_day(midnight, answer, prompt):

    def at(t):
        t = datetime.fromisoformat(t)
        days = (t - midnight).days
        return call("at", *([] if days == 0 else [str(days)]), text(t.strftime("%H:%M:%S")))

    def cgm(readings, indent):
        return lines([call("Cgm", at(c["t"]), num(c["bg"])) for c in readings if c["bg"] is not None], indent)

    line, totals = answer["timeline"], answer["timeline"]["insulin_totals"]
    boluses = [call("Bolus", at(b["t"]), num(b["insulin"]), num(b["carbs"]), num(b["bg"]), yes(b["extended"])) for b in line["boluses"]]
    basal = [call("Basal", at(b["t"]), text(b["delivery_type"]), num(b["duration_mins"]), num(b["basal_rate"]), num(b["profile_basal_rate"])) for b in line["basal"]]
    events = [call("PumpEvent", at(e["t"]), text(e["event_type"]), num(e["duration_mins"])) for e in line["pump_events"]]
    sleep = [call("Span", at(s["start"]), at(s["end"])) for s in line["sleep_windows"]]
    findings = [call("Finding", at(f["t"]), text(f["kind"]), num(f["bg"]), listed(call("Lever", text(l["lever"]), text(l["title"])) for l in f["levers"]))
                for f in answer["findings"]]
    write("day/RealDay.kt", f"""package com.harmonichq.ui.day

import java.time.LocalDateTime
import java.time.LocalTime

/**
 * One real day of Connor's as the engine answered it, for the pictures the docs site shows (site/), by Connor's
 * say-so of 2026-12-22 (docs/HARMONIC.md): a late meal bolus and a low. Written by scripts/site-pictures.py
 * (docs/site-pictures.md); the date is [SUNDAY]'s.
 */
fun realDay(): DayAnswer = DayAnswer(
    date = SUNDAY,
    timeline = Timeline(
        cgm = readings,
        boluses = listOf(
{lines(boluses, ' ' * 12)}
        ),
        basal = basal,
        pumpEvents = {listed(events)},
        sleepWindows = {listed(sleep)},
        insulinTotals = {call("InsulinTotals", *(num(totals[k]) for k in ("basal", "meal", "correction", "control_iq_bolus", "total", "basal_programmed")))},
    ),
    carbEntries = listOf(),
    findings = listOf(
{lines(findings, ' ' * 8)}
    ),
    profileRateBefore = {num(answer.get("profile_rate_before"))},
)

/** What Day asked that evening about its low. */
fun realLow() = Prompt(
    {text(prompt["detector"])}, {at(prompt["anchor_t"])}, {num(prompt["key_bg"])}, {at(prompt["key_t"])},
    {text(prompt["question"])}, {text(prompt["context"])}, {num(prompt["age_days"])},
    listOf(
{cgm(prompt["cgm"], ' ' * 8)}
    ),
    null,
)

private fun at(time: String): LocalDateTime = SUNDAY.atTime(LocalTime.parse(time))
private fun at(daysOn: Long, time: String): LocalDateTime = SUNDAY.plusDays(daysOn).atTime(LocalTime.parse(time))

private val readings get() = listOf(
{cgm(line["cgm"], ' ' * 4)}
)

private val basal get() = listOf(
{lines(basal, ' ' * 4)}
)
""")


# --- Overview ----------------------------------------------------------------------------------


def write_overview(answer, basal):
    def when(t):
        t = moved(t)
        return call("LocalDateTime.of", *map(str, (t.year, t.month, t.day, t.hour, t.minute)))

    def metrics(m):
        return call("Metrics", *(num(m[k]) for k in ("tir", "tbr_lvl1", "tbr_lvl2", "tar_lvl1", "tar_lvl2", "mean_glucose", "gmi", "cv")), str(m["n_readings"]))

    def of(name, part, first="units"):
        return call(name, num(part and part.get(first)), num(part and part.get("share")))

    def meal_line(m):
        return call("MealLine", num(m["median"]), num(m["p25"]), num(m["p75"]))

    def slot(s):
        e = s["estimate"]
        estimate = "null" if not e or e["value"] is None else call("BasalEstimate", num(e["value"]), num(e["lo"]), num(e["hi"]))
        return call("BasalSlot", str(s["slot"]), num(s["current"]), estimate, yes(s["asserts_move"]), text(s["direction"]))

    outcomes, previous = answer["outcomes"], answer["outcomes"]["previous"]
    by_time, meals, insulin = answer["time_of_day"], answer["meal_size"], answer["insulin"]
    sizes = [call("MealSizeRow", whole(s["carbs_from"]), whole(s["carbs_to"]), str(s["count"]), meal_line(s["climb"]), str(s["at_3h"]["count"]), meal_line(s["at_3h"]))
             for s in meals["sizes"]]
    profile = [call("ProfileBin", str(b["minute"]), *("Double.NaN" if b[k] is None else num(b[k]) for k in ("median", "p10", "p25", "p75", "p90")), yes(b["supported"]))
               for b in by_time["pooled"]["bins"]]
    counts, kinds, ways = insulin["boluses"], insulin["by_type"], insulin["by_method"]
    write("overview/RealOverview.kt", f"""package com.harmonichq.ui.overview

import java.time.LocalDateTime

/**
 * Thirty real days of Connor's as the engine answered them, for the pictures of Overview the docs site shows
 * (site/), by Connor's say-so of 2026-12-22 (docs/HARMONIC.md). Written by scripts/site-pictures.py
 * (docs/site-pictures.md); the dates are made up.
 */
fun realThirtyDays() = OverviewAnswer(
    outcomes = Outcomes(
        30, {when(outcomes["span_start"])}, {when(outcomes["span_end"])},
        {metrics(outcomes["metrics"])},
        Previous(
            30, {when(previous["span_start"])}, {when(previous["span_end"])},
            {metrics(previous["metrics"])},
        ),
    ),
    timeOfDay = TimeOfDay({by_time["target_range"]["low"]}, {by_time["target_range"]["high"]}, Pooled({by_time["pooled"]["bin_minutes"]}, profile)),
    basal = listOf(
{lines(map(slot, basal), ' ' * 8)}
    ),
    mealSize = MealSize(
        {meals["horizon_hours"]},
        listOf(
{lines(sizes, ' ' * 12)}
        ),
    ),
    insulin = Insulin(
        {insulin["delivery_days"]}, {num(insulin["daily_dose"]["units"])}, {of("InsulinPart", insulin["basal"])}, {of("InsulinPart", insulin["bolus"])},
        Boluses({num(counts["count"])}, {of("BolusCount", counts["manual"], "count")}, {of("BolusCount", counts["control_iq"], "count")}), {num(insulin["carbs"]["grams"])},
        {call("ByType", *(of("InsulinPart", kinds[k]) for k in ("food", "correction", "override", "control_iq")))},
        {call("ByMethod", *(of("InsulinPart", ways[k]) for k in ("standard", "extended", "quick", "control_iq")))},
    ),
)

private val profile get() = listOf(
{lines(profile, ' ' * 4)}
)
""")


# --- Insights and Tuning -------------------------------------------------------------------------


def figure(v):
    return "-" if v is None else f"{round(v, 3):g}"


def points(rows, *columns):
    """Rows of figures as one string, which RealInsights.kt reads back."""
    return text("; ".join(" ".join(str(c(r)) for c in columns) for r in rows))


def bins(rows, minute):
    return points(rows, lambda r: r[minute], *(lambda r, k=k: figure(r[k]) for k in ("median", "p25", "p75")))


def insights(name, says, a):
    def day(t):
        return moved(t).strftime("%Y-%m-%d")

    def second(t, between="T"):
        return moved(t).strftime(f"%Y-%m-%d{between}%H:%M:%S")

    def counts(c):
        return "null" if c is None else listed(call("CountSentence", str(s["count"]), str(s["denominator"]), text(s["noun"])) for s in c)

    def estimate(e):
        return "null" if not e else call("Estimate", num(e["value"]), num(e["lo"]), num(e["hi"]))

    def row(r):
        return call(
            "FindingRow", text(r["id"]), text(r["kind"]), text(r["title"]), listed(map(text, r["chips"])), counts(r["count_sentences"]), text(r["parameter"]),
            call("Span", str(r["span"]["start_min"]), str(r["span"]["end_min"])) if r["span"] else "null",
            listed(call("SettingMember", str(m["start_min"])) for m in r["members"]) if r["members"] else "null",
            call("ServedAs", counts(r["served_as"]["count_sentences"])) if r["served_as"] else "null")

    def slot(s):
        nights = points(s["night_roster"], lambda n: day(n["date"]), *(lambda n, k=k: figure(n[k]) for k in ("delivered_rate", "glucose_entry", "glucose_exit")))
        return call("BasalSlot", str(s["slot"]), num(s["current"]), num(s["recommended"]), str(s["days"]), yes(s["asserts_move"]), estimate(s["estimate"]),
                    call("nights", nights), listed(call("Low", text(second(l["t"])), num(l["bg"])) for l in s["lows"]))

    def block(b):
        meals = points(b["counted_runs"], lambda m: second(m["t"]), *(lambda m, k=k: figure(m[k]) for k in ("true_ic", "carbs", "start_bg", "outcome_bg", "share")))
        return call("IcBlock", str(b["block_id"]), str(b["start_min"]), str(b["end_min"]), listed(map(num, b["current_values"])), num(b["recommended"]),
                    yes(b["asserts_move"]), estimate(b["estimate"]), call("meals", meals), num(b["by_factor"]), whole(b["low_days"]), whole(b["window_days"]))

    def case(key, traces):
        start, end = traces["window_min"]
        return (f"{text(key)} to CaseFile(Traces(\n            {text(traces['anchor'])}, {start} to {end},\n"
                f"            trace({bins(traces['pattern'], 'minute')}),\n            trace({bins(traces['typical'], 'minute')}),\n        ))")

    def arm(t):
        return call("ArmTrace", str(t["episodes"]), call("arm", bins(t["bins"], "t")))

    def trial(t):
        c = t["reassessment"]
        outcomes = listed(call("OutcomeRow", text(o["key"]), text(o["unit"]), num(o["before"]), num(o["after"])) for o in c["outcomes"])
        return (f"""Trial(
            "change", {text(t["parameter"])}, {num(t["before"])}, {num(t["after"])}, {t["block"][0]} to {t["block"][1]}, {text(second(t["changed_at"], " "))}, {text(t["state"])},
            Maturing({t["maturing"]["days_elapsed"]}, {t["maturing"]["days_required"]}),
            Comparison(
                {outcomes},
                {arm(c["before"])},
                {arm(c["after"])},
            ),
            {listed(map(text, t["target_metrics"]))},
        )""")

    def rows(items):
        return "".join(f"        {i},\n" for i in items)

    changes = a["changes"]
    # Of the changes made, only the one being followed is in the pictures.
    followed = [trial(t) for t in changes["trials"] if t["id"] == changes["active_id"]]
    return f"""
/** {says} */
fun {name}() = InsightsAnswers(
    Guidance(listOf(
{rows(call("Candidate", text(c["subject"]), text(c["kind"]), text(c["title"]), text(c["units"]), whole(c["priority"]), yes(c["admitted"]), yes(c["queued"])) for c in a["guidance"]["candidates"])}    )),
    Findings(listOf(
{rows(map(row, a["findings"]["rows"]))}    ), listOf(
{rows(call("OutcomePattern", text(p["key"]), text(p["title"]), text(p["collapse"] or "remain_pattern"), text(p["action"]), yes(p["wide"])) for p in a["findings"]["outcome_patterns"])}    )),
    Analyze(listOf(
{rows(map(slot, a["analyze"]["basal"]))}    ), listOf(
{rows(map(block, a["analyze"]["ic_blocks"]))}    )),
    mapOf(
{rows(case(k, c["traces"]) for k, c in a["cases"].items())}    ),
    Changes({'"change", "trial"' if followed else "null, null"}, {yes(changes["can_finish_trial"])}, listOf(
{rows(followed)}    )),
)
"""


def write_insights(cases):
    """[cases]: each one's name, its words, the engine's answers and the profile on the pump."""
    def profile(name, segments):
        made = listed(call("ProfileSegment", str(s[0]), str(round(s[1] * 1000)), str(round(s[3] * 1000)), str(s[2])) for s in segments)
        return f"\n/** On the pump at [{name}]. */\nval {name}Profile = {made}\n"

    write("insights/RealInsights.kt", """package com.harmonichq.ui.insights

import com.harmonichq.ui.pump.ProfileSegment

// Two real moments of Insights and Tuning, two weeks apart, as the engine answered them over Connor's history,
// for the pictures the docs site shows (site/), by Connor's say-so of 2026-12-22 (docs/HARMONIC.md). Written by
// scripts/site-pictures.py (docs/site-pictures.md); every date is made up. A night, a meal and a trace's point
// are text, "-" where the engine has no figure.

private fun rows(text: String) = if (text.isEmpty()) emptyList() else text.split("; ").map { it.split(" ") }
private fun String.figure() = if (this == "-") null else toDouble()
private fun String.point() = figure() ?: Double.NaN
private fun nights(text: String) = rows(text).map { Night(it[0], it[1].toDouble(), it[2].figure(), it[3].figure()) }
private fun meals(text: String) = rows(text).map { MealRun(it[1].toDouble(), it[0], it[2].figure(), it[3].figure(), it[4].figure(), it[5].toDouble()) }
private fun trace(text: String) = rows(text).map { TraceBin(it[0].toInt(), it[1].point(), it[2].point(), it[3].point()) }
private fun arm(text: String) = rows(text).map { ArmBin(it[0].toInt(), it[1].point(), it[2].point(), it[3].point()) }
""" + "".join(insights(name, says, a) for name, says, a, _ in cases) + "".join(profile(name, p) for name, _, _, p in cases))


# --- Now -----------------------------------------------------------------------------------------


def write_moments(db):
    """Each moment's glucose and boluses, into RealMoments.kt. Its other figures come from the replay (docs/site-pictures.md)."""
    path = f"{TESTS}/now/RealMoments.kt"
    with open(path) as f:
        body = f.read()
    for name, record in MOMENTS.items():
        end, = db.execute("select max(t) from cgm_readings where bg is not null and t <= ?", (str(when(db, record)),)).fetchone()
        last, first = datetime.fromisoformat(end), datetime.fromisoformat(end) - timedelta(hours=24)
        ago = lambda t: (last - datetime.fromisoformat(t)).total_seconds() / 60
        had = {round(ago(t) / 5): str(int(bg)) for t, bg in db.execute(
            "select t, bg from cgm_readings where t >= ? and t <= ? and bg is not null", (str(first - timedelta(minutes=2)), end))}
        readings = ", ".join(had.get(i, "null") for i in range(288, -1, -1))
        boluses = ", ".join(str(round(ago(t))) for t, in db.execute(
            "select t from bolus_events where t > ? and t <= ? and insulin > 0 order by t", (str(first), end)))
        body, found = re.subn(rf"(val {name} = RealMoment\(\n    readings = listOf\()[^)]*(\),\n    trend = [^\n]*\n    bolusMinutesAgo = listOf\()[^)]*",
                              rf"\g<1>{readings}\g<2>{boluses}", body)
        assert found == 1, name
    write("now/RealMoments.kt", body)


def when(db, record):
    found = db.execute("select t from basal_events where seq_num = ?", (record,)).fetchone()
    if not found:
        sys.exit(f"The pump's record {record} is not in this database")
    return datetime.fromisoformat(found[0])


def main():
    global moved_by
    source, folder = sys.argv[1:]
    from harmonic_data import answers, server
    os.makedirs(folder, exist_ok=True)
    db = sqlite3.connect(f"file:{source}?mode=ro&immutable=1", uri=True)

    def midnight(record):
        return when(db, record).replace(hour=0, minute=0, second=0)

    def cut(name, until):
        return copy_until(source, os.path.join(folder, f"{name}.sqlite"), str(until))

    def answer(told):
        return json.loads(told)["answer"]

    day = midnight(DAY)
    moved_by = day - SUNDAY
    if moved_by.days % 7:
        sys.exit("DAY has to be a Sunday, as SUNDAY is")
    store = cut("overview", when(db, OVERVIEW))
    from ciq_autotune.meal_size import build_meal_size_windows
    from ciq_autotune.store import Store
    with Store.open(store) as rows:  # in the app this part is Kotlin's
        meals = build_meal_size_windows(rows)["30"]
    write_overview({**answer(answers.overview(store))["30"], "meal_size": meals}, answer(answers.basal(store, 30)))
    asked = answer(answers.status(cut("low", when(db, LOW_ASKED))))["prompts"]
    write_day(day, answer(answers.day(cut("day", day + timedelta(days=2)), str(day.date()))), asked[-1])
    cases = []
    for name, record, says in INSIGHTS:
        store = cut(name, midnight(record))
        case = sqlite3.connect(store)
        segments, = case.execute("select segments_json from profile_settings where idp = active_idp order by captured_at desc limit 1").fetchone()
        case.close()
        cases.append((name, says, json.loads(server.read(store)), json.loads(segments)))
    write_insights(cases)
    write_moments(db)
    db.close()
    for left in os.listdir(folder):
        if ".sqlite" in left or left == "secret.key":
            os.remove(os.path.join(folder, left))


if __name__ == "__main__":
    main()
