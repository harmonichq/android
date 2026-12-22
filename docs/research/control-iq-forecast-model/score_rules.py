"""Scores suggested boluses and Carbs needed over two replays of the same history, one against the other.

Used to judge a change to the forecast line by what it does to the two rules that read it
(docs/adr/adr-177-forecast-suggestions.md, "The trend fades past 30 minutes").

Run:
    python3 score_rules.py <before.jsonl> <after.jsonl> [<readings.jsonl>]

Each file is one replay: a JSON object per reading, in time order, with
    t            the reading's time, seconds since 1970
    bloodSugar   the reading, mg/dL (absent when nothing was worked out)
    line         the 24-point forecast line (absent when nothing was worked out)
    hundredths   the suggested bolus in hundredths of a unit, when one was offered
    stop         why no bolus was offered, when none was
    cGrams       Carbs needed, in grams (0 when none was asked)

What makes those files: `ForecastReplayTest` in `harmonic-suggestions`, whose comment has the
command. Carbs needed is worked from the forecast line alone (issue #214), so its replay is whole. A
suggested bolus needs the pump's On board, which the store holds for about one reading in 20, so
the rest have Carbs needed and no bolus, and no `line`: take the bolus figures here as whole only when the
replay was given an On board worked out some other way, and say so beside them. Issue #207's replay used
oref0's insulin on board, which left the app with issue #190.

The replays leave out the glucose of a reading where nothing was worked out (the model's warm-up,
for one). Give <readings.jsonl>, objects with `t` and `bg`, to count lows among those too; the
decision record's 48 lows were counted that way, and without it the same replays give 47.

Runs are asks with no more than 15 minutes between them: the times a notification starts.

A low is a run of readings under 70 with 30 minutes clear before the next. Open loop: nothing in
a replay changes the glucose that followed, so several suggestions taken in a row are not shown.
It prints counts and shares only, no reading, dose or time.
"""
import bisect
import json
import statistics
import sys


def load(path):
    return [json.loads(row) for row in open(path) if row.strip()]


def main():
    if len(sys.argv) not in (3, 4):
        sys.exit(__doc__)
    before, after = load(sys.argv[1]), load(sys.argv[2])
    glucose = {r["t"]: r["bg"] for r in (load(sys.argv[3]) if len(sys.argv) == 4 else []) if "bg" in r}
    glucose.update({r["t"]: r["bloodSugar"] for r in before + after if "bloodSugar" in r})
    times = sorted(glucose)

    def following(t, hours):
        return [glucose[x] for x in times[bisect.bisect_left(times, t):bisect.bisect_right(times, t + hours * 3600)]]

    lows, last = [], None
    for t in times:
        if glucose[t] < 70:
            if last is None or t - last > 1800:
                lows.append(t)
            last = t
    print(f"lows: {len(lows)}")

    def low_after(rows, hours):
        return 100 * sum(any(b < 70 for b in following(r["t"], hours)) for r in rows) / max(1, len(rows))

    def summary(name, rows):
        worked = [r for r in rows if "line" in r or "cGrams" in r]
        lines = [r for r in rows if "line" in r]
        asks = [r for r in rows if r.get("cGrams", 0) >= 1]
        offers = [r for r in rows if "hundredths" in r]
        ask_times = {r["t"] for r in asks}
        starts = [t for before, t in zip([0] + sorted(ask_times), sorted(ask_times)) if t - before > 900]
        leads = [max((low - t for t in ask_times if 0 < low - t <= 3600), default=0) / 60 for low in lows]
        days = (times[-1] - times[0]) / 86400
        print(f"\n{name}: {len(worked)} readings worked out")
        if offers:
            print(f"  suggestions: {len(offers)} ({100 * len(offers) / len(worked):.1f}%), "
                  f"median {statistics.median(r['hundredths'] for r in offers) / 100:.2f} U; "
                  f"followed by under 70 within 3 h: {low_after(offers, 3):.1f}%")
        print(f"  Carbs needed: {len(asks)} asks ({100 * len(asks) / len(worked):.1f}%), "
              f"median {statistics.median(r['cGrams'] for r in asks)} g; "
              f"asked in the hour before a low: {sum(m > 0 for m in leads)} of {len(lows)}, "
              f"15 minutes or more before: {sum(m >= 15 for m in leads)}; "
              f"asks followed by under 70 within 2 h: {low_after(asks, 2):.0f}%")
        print(f"  Carbs needed: {len(starts) / days:.1f} runs a day; "
              f"followed by under 70 within 2 h: {low_after([{'t': t} for t in starts], 2):.0f}%")
        if lines:
            print(f"  lowest point of the line is its first: "
                  f"{100 * sum(min(r['line']) == r['line'][0] for r in lines) / len(lines):.1f}%")
        stops = {}
        for r in rows:
            if "stop" in r:
                stops[r["stop"]] = stops.get(r["stop"], 0) + 1
        print("  no bolus offered because: " + ", ".join(f"{k} {v}" for k, v in sorted(stops.items())))
        return {r["t"]: r for r in asks}, {r["t"]: r for r in offers}

    asks_b, offers_b = summary("before", before)
    asks_a, offers_a = summary("after", after)

    def moved(name, b, a, hours, size):
        new = [a[t] for t in a.keys() - b.keys()]
        lost = [b[t] for t in b.keys() - a.keys()]
        line = f"\n{name}: in both {len(a.keys() & b.keys())}, new {len(new)}, lost {len(lost)}"
        for label, rows in (("new", new), ("lost", lost)):
            if rows:
                line += (f"; {label}: median {statistics.median(size(r) for r in rows):g}, "
                         f"followed by under 70 within {hours} h {low_after(rows, hours):.1f}%")
        print(line)

    moved("suggestions (U)", offers_b, offers_a, 3, lambda r: r["hundredths"] / 100)
    moved("Carbs needed (g)", asks_b, asks_a, 2, lambda r: r["cGrams"])
    both = offers_a.keys() & offers_b.keys()
    if both:
        change = [(offers_a[t]["hundredths"] - offers_b[t]["hundredths"]) / 100 for t in both]
        print(f"size where both suggest: median change {statistics.median(change):+.2f} U, mean {statistics.mean(change):+.3f} U")


if __name__ == "__main__":
    main()
