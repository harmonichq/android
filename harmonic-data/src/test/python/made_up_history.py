"""Writes a store of made-up history at the volume of a real one, for measuring the engine:
a reading and a basal delivery every five minutes, meals, corrections and Control-IQ boluses,
lows, some treated into a high, half of them answered on Day, and the pump's settings captured every hour with a change.
Nothing in it is anyone's.

    python3 -m made_up_history <out harmonic.sqlite> <days> <end, "YYYY-MM-DD HH:MM">

The history is the same for the same arguments, up to and not past ``end``.
"""

import json
import math
import random
import sys
from datetime import datetime, timedelta

from ciq_autotune.events import CarbEntry
from ciq_autotune.store import Store

FIVE = timedelta(minutes=5)


def _text(t: datetime) -> str:
    return t.strftime("%Y-%m-%d %H:%M:%S")


def _day_meals(rng, day):
    """The day's meals: when, carbs, how late the bolus was, and how well it matched."""
    for hour, carbs in ((7.5, 35), (12.5, 55), (18.5, 70)):
        if rng.random() < 0.92:
            at = day + timedelta(minutes=round(hour * 60 + rng.gauss(0, 40)))
            yield at, max(8, round(rng.gauss(carbs, 18))), rng.choice((-10, 0, 0, 5, 25)), rng.gauss(1.0, 0.35)
    if rng.random() < 0.5:
        yield day + timedelta(minutes=round(21.5 * 60 + rng.gauss(0, 30))), rng.randint(10, 35), 0, rng.gauss(1.0, 0.3)


def history(days: int, end: datetime):
    """Rows as ``events_to_rows`` returns them: (cgm, basal, bolus), oldest first."""
    cgm, basal, bolus = [], [], []
    midnight = datetime(end.year, end.month, end.day)
    seq = 1000
    glucose = 120.0
    for back in range(days - 1, -1, -1):
        day = midnight - timedelta(days=back)
        rng = random.Random(day.toordinal())
        meals = list(_day_meals(rng, day))
        # Each push raises or lowers glucose, peaking an hour in and gone by four.
        pushes = []
        for at, carbs, late, fit in meals:
            dose_at = at + timedelta(minutes=late)
            pushes.append((at, carbs * 4.6, 40))
            pushes.append((dose_at, -carbs * 4.0 * fit, 90))
            bolus.append((dose_at, carbs, round(carbs / 10 * fit, 2), 0, "Standard"))
        for _ in range(rng.randint(2, 7)):
            at = day + timedelta(minutes=5 * rng.randrange(288) + 1)
            units = round(rng.uniform(0.1, 1.4), 2)
            pushes.append((at, -units * 30, 80))
            bolus.append((at, 0, units, 3, "Automatic Correction"))
        drift = rng.gauss(0, 25)
        for slot in range(288):
            t = day + slot * FIVE + timedelta(seconds=rng.randrange(40))
            pull = sum(size * _rate((t - at).total_seconds() / 60, peak) for at, size, peak in pushes)
            glucose += pull + (130 + drift - glucose) * 0.03 + rng.gauss(0, 2.5)
            glucose = min(max(glucose, 45.0), 330.0)
            seq += 1
            programmed = 0.65 if slot < 72 else 0.8 if slot < 216 else 0.7
            delivered = 0.0 if glucose < 80 else round(programmed * min(2.0, max(0.2, 1 + (glucose - 118) / 160)), 3)
            basal.append({"seq_num": seq, "time": _text(t), "delivery_type": "algorithmDelivery", "duration_mins": 5.0,
                          "basal_rate": delivered, "profile_basal_rate": programmed})
            shown = _overtreated(slot * 5) if day.toordinal() % 5 == 4 and 60 <= slot * 5 < 300 else glucose
            if rng.random() > 0.01:
                cgm.append({"EventDateTime": _text(t), "Readings (CGM / BGM)": float(round(shown)), "Description": "EGV"})
    seq = 1
    out = []
    for at, carbs, units, option, description in sorted(bolus):
        seq += 1
        food = round(carbs / 10, 2)
        out.append({"seq_num": 10_000_000 + seq, "request_time": _text(at), "completion_time": _text(at + timedelta(minutes=2)),
                    "description": description, "completion": "Completed", "insulin": units, "requested_insulin": units,
                    "carbs": carbs or None, "bg": None, "user_override": 0, "extended_bolus": "0", "bolus_options": option,
                    "food_insulin": min(food, units), "correction_insulin": max(0.0, round(units - food, 2)),
                    "isf": 40.0, "target_bg": 110.0, "carb_ratio": 10.0 if carbs else None})
    last = _text(end)
    return ([r for r in cgm if r["EventDateTime"] <= last], [r for r in basal if r["time"] <= last],
            [r for r in out if r["request_time"] <= last])


_NIGHT = ((60, 115), (120, 52), (180, 215), (300, 120))


def _overtreated(minute: int) -> float:
    """Every fifth night from 01:00 to 05:00: down to a low at 02:00, and up to a high at 03:00."""
    for (at, low), (then, high) in zip(_NIGHT, _NIGHT[1:]):
        if at <= minute < then:
            return low + (high - low) * (minute - at) / (then - at)


def _rate(minutes: float, peak: float) -> float:
    """How much of a push lands in the five minutes at ``minutes`` after it."""
    if minutes < 0 or minutes > peak * 5:
        return 0.0
    return 5 * minutes / (peak * peak) * math.exp(-minutes / peak)


def captures(conn, days: int, end: datetime) -> None:
    """The pump's settings every hour, as the app captures them; the evening rate changed 20 days ago."""
    t = datetime(end.year, end.month, end.day) - timedelta(days=days - 1)
    changed = end - timedelta(days=20)
    rows = []
    while t <= end:
        evening = 0.7 if t >= changed else 0.6
        segments = [[0, 0.65, 40.0, 10.0, 110.0], [360, 0.8, 40.0, 10.0, 110.0], [1080, evening, 40.0, 10.0, 110.0]]
        rows.append((_text(t), 0, 0, "Made up", 300, 1, 15.0, json.dumps(segments), json.dumps([[1380, 420, [0, 1, 2, 3, 4, 5, 6]]])))
        t += timedelta(hours=1)
    conn.executemany("INSERT INTO profile_settings (captured_at, idp, active_idp, name, dia_min, carb_entry, max_bolus, "
                     "segments_json, control_iq_json) VALUES (?,?,?,?,?,?,?,?,?)", rows)


def answer_lows(store) -> None:
    """Every other low's question answered 20 minutes later: as a false low, with carbs or with
    No, in turn. The answers are stamped inside the history, as the engine counts one only once
    the readings have passed it."""
    last, n = None, 0
    for (text,) in store.conn.execute("SELECT t FROM cgm_readings WHERE bg < 60 ORDER BY t").fetchall():
        t = datetime.fromisoformat(text)
        if last is not None and t - last < timedelta(hours=9):
            continue
        last, n = t, n + 1
        at = t + timedelta(minutes=20)
        if n % 4 == 1:
            store.record_prompt_response(detector="low", anchor_t=t, answer="false-low", answered_at=at)
        elif n % 8 == 3:
            store.record_carb_entry_with_response(
                CarbEntry(t=t, grams=15.0, certainty="estimate", source="low-prompt", created_at=at),
                detector="low", anchor_t=t, answered_at=at)
        elif n % 8 == 7:
            store.record_prompt_response(detector="low", anchor_t=t, answer="no", answered_at=at)


def write(out: str, days: int, end: datetime) -> None:
    cgm, basal, bolus = history(days, end)
    with Store.open(out) as store:
        store.upsert_cgm(cgm)
        store.upsert_basal(basal)
        store.upsert_bolus(bolus)
        with store.conn:
            captures(store.conn, days, end)
        answer_lows(store)


if __name__ == "__main__":
    write(sys.argv[1], int(sys.argv[2]), datetime.fromisoformat(sys.argv[3]))
