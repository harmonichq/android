"""Writes the made-up history both engines are compared on (docs/design/native-engine.md, section 6): the
days of made_up_history.py, with each thing in them that the analysis treats in its own way. What the app
writes goes in through the app's own feed, as on the phone. Nothing in it is anyone's.

    python3.14 -m made_up_cases <out harmonic.sqlite>

It is the same every time. ``DAYS`` says which day has what.
"""

import contextlib
import json
import random
import sys
from datetime import datetime, timedelta, timezone
from unittest import mock

from ciq_autotune import store as engine_store
from ciq_autotune.events import CarbEntry
from ciq_autotune.pending_prompts import build_pending_prompts
from ciq_autotune.store import Store

import made_up_history
from harmonic_data import feed

TZ = "America/Los_Angeles"
END = datetime(2026, 12, 20, 12, 0)
LENGTH = 52  # from 30 October

#: The days compared, each with what it is there for.
DAYS = {
    "2026-11-01": "daylight saving ends, so an hour comes round twice",
    "2026-11-02": "the start of the pump's modes and site changes",
    "2026-11-08": "six hours with no reading, readings of LOW and HIGH, two readings that disagree and two that agree, a site change of three fills",
    "2026-11-10": "the other profile becomes the active one",
    "2026-11-12": "no reading at all, and a site change that runs over midnight",
    "2026-11-13": "the day after one with no reading",
    "2026-11-15": "neither reading nor delivery",
    "2026-11-17": "five hours with no delivery recorded, a suspend with no rate of its own",
    "2026-11-19": "an extended bolus, one cut short, one from before the pump gave settings and parts",
    "2026-11-20": "a low that runs over midnight",
    "2026-11-21": "the other half of it",
    "2026-11-25": "a move three hours east",
    "2026-11-29": "a move three hours west",
    "2026-12-05": "boluses from the app, carbs from the watch, corrected and taken out",
    "2026-12-08": "the carb ratio changes",
    "2026-12-11": "a low treated with logged carbs",
    "2026-12-14": "a false low",
    "2026-12-17": "a rise with no bolus, answered with carbs of an unknown amount",
    "2026-12-19": "two rises with no bolus, which Day asks about: one with no answer yet, one answered this morning",
    "2026-12-20": "today",
}

#: The phone's offset from UTC, in hours, from each moment it changed.
ZONES = [(datetime(2026, 10, 30, 7), -7), (datetime(2026, 11, 1, 9), -8), (datetime(2026, 11, 25, 22), -5), (datetime(2026, 11, 29, 19), -8)]
#: The days lived by the moment, which the base history, on one wall clock, does not have.
LIVED = ("2026-11-01", "2026-11-25", "2026-11-29")
#: From here on boluses are sent from the app.
APP_BOLUSES = "2026-12-04 00:00:00"

#: The evening basal goes up on one day and the carb ratio at midday down on another, for good. Before that both
#: are changed for one day, and put back.
EVENING_BASAL, MIDDAY_RATIO = datetime(2026, 11, 30, 9), datetime(2026, 12, 8, 9)
ONE_DAY = (datetime(2026, 11, 27, 9), datetime(2026, 11, 28, 9))

#: Stretches with no reading, and with no delivery.
NO_READING = (("2026-11-08 10:00:00", "2026-11-08 16:00:00"), ("2026-11-12 00:00:00", "2026-11-13 00:00:00"),
              ("2026-11-15 00:00:00", "2026-11-16 00:00:00"), ("2026-12-10 01:00:00", "2026-12-10 05:00:00"))
NO_DELIVERY = (("2026-11-15 00:00:00", "2026-11-16 00:00:00"), ("2026-11-17 13:00:00", "2026-11-17 18:00:00"))
NO_RATE = ("2026-11-17 22:30:00", "2026-11-18 00:30:00")
#: Glucose drawn over the base history's: from, until, and the values it goes through.
DRAWN = (
    ("2026-11-20 23:20:00", "2026-11-21 00:55:00", (84, 66, 57, 55, 58, 64, 92)),
    ("2026-12-11 14:30:00", "2026-12-11 16:30:00", (110, 84, 62, 57, 71, 104, 128, 134)),
    ("2026-12-14 03:00:00", "2026-12-14 03:35:00", (47, 44, 45, 48)),
    ("2026-12-17 15:00:00", "2026-12-17 17:00:00", (104, 131, 166, 201, 238, 268, 281, 262)),
    ("2026-12-19 14:00:00", "2026-12-19 16:00:00", (98, 128, 163, 198, 232, 264, 276, 258)),
    ("2026-12-19 16:00:00", "2026-12-19 20:00:00", (200, 150, 116, 104)),
    ("2026-12-19 20:00:00", "2026-12-19 22:00:00", (101, 132, 167, 203, 236, 262, 271, 240)),
)
#: With no bolus from the pump or the app: around the rises of ``DRAWN``.
NO_BOLUS = (("2026-12-17 11:00:00", "2026-12-17 19:00:00"), ("2026-12-19 10:00:00", "2026-12-20 00:00:00"))


def _moment(utc: datetime) -> int:
    return int(utc.replace(tzinfo=timezone.utc).timestamp())


def _offset(moment: int) -> int:
    return [hours for since, hours in ZONES if _moment(since) <= moment][-1] * 3600


def _wall(moment: int, offset=None) -> str:
    return datetime.fromtimestamp(moment + (_offset(moment) if offset is None else offset), timezone.utc).strftime("%Y-%m-%d %H:%M:%S")


def _at(wall: str) -> int:
    """The moment of a wall-clock time, the first where it came round twice."""
    seconds = _moment(datetime.fromisoformat(wall))
    return min(m for _, hours in ZONES for m in [seconds - hours * 3600] if _wall(m) == wall)


def _told(moment: int) -> str:
    """The phone's zones as the app hands them over at ``moment``."""
    seen = [[_moment(since), hours * 3600] for since, hours in ZONES if _moment(since) <= moment]
    return json.dumps(seen + [[moment, seen[-1][1]]])


def _pump_time(wall: str) -> int:
    return _moment(datetime.fromisoformat(wall)) - 1199145600


def _record(name: str, seq: int, moment: int, **fields) -> dict:
    """A record of the pump's as the app hands it over. The pump's own clock stays at UTC-8."""
    return {"name": name, "seqNum": seq, "moment": moment, "epochSec": moment, "pumpTimeSec": _pump_time(_wall(moment)),
            "ownTimeSec": _pump_time(_wall(moment, -8 * 3600)), **fields}


def _reading(seq: int, moment: int, mgdl: int) -> dict:
    return _record("LidCgmDataG7", seq, moment + 5, glucoseValueStatusRaw=0, currentGlucoseDisplayValue=mgdl, egvTimeStamp=_pump_time(_wall(moment)),
                   readingMoment=moment, readingPumpTime=_pump_time(_wall(moment, -8 * 3600)))


def _bolus(seq: int, moment: int, units: float, carbs: int = 0, options: int = 4, food=None, correction: float = 0.0, iob: float = 0.0, ratio: int = 0,
           isf: int = 0, target: int = 0, percent: int = 100, minutes: int = 0, delivered=None, override: int = 1) -> list:
    """The pump's four records of one bolus; as it is, one sent from the app, which has no settings and all of it food."""
    delivered = units if delivered is None else delivered
    food = (units if carbs else 0.0) if food is None else food
    return [
        _record("LidBolusRequestedMsg1", seq, moment, bolusId=seq, carbAmount=carbs, bg=0, iob=0.0 if options == 4 else iob, carbRatioRaw=ratio),
        _record("LidBolusRequestedMsg2", seq + 1, moment, bolusId=seq, optionsRaw=options, standardPercent=percent, duration=minutes, isf=isf,
                targetBg=target, userOverrideRaw=override, declinedCorrectionRaw=0, selectedIobRaw=1),
        _record("LidBolusRequestedMsg3", seq + 2, moment, bolusId=seq, foodBolusSize=food, correctionBolusSize=correction, totalBolusSize=units),
        _record("LidBolusCompleted", seq + 3, moment + 110, bolusId=seq, completionStatusRaw=3 if delivered == units else 0, iob=iob + delivered,
                insulinDelivered=delivered, insulinRequested=units)]


def _within(wall: str, stretches) -> bool:
    return any(start <= wall < end for start, end in stretches)


def _quiet(wall: str) -> bool:
    """Every third night from midnight to 6 is flat, with nothing given since 8 the evening before and Control-IQ
    giving less than the profile, so that a lower basal is suggested."""
    at = datetime.fromisoformat(wall) + timedelta(hours=4)
    return at.hour < 10 and at.toordinal() % 3 == 0 and f"{at:%Y-%m-%d}" not in LIVED


def _evening(t: datetime) -> float:
    """The basal rate set from 18:00 on."""
    return 0.75 if ONE_DAY[0] <= t < ONE_DAY[1] else 0.7 if t >= EVENING_BASAL else 0.6


def _midday(t: datetime) -> float:
    """The carb ratio set from 11:00 to 18:00."""
    return 8.5 if ONE_DAY[0] <= t < ONE_DAY[1] else 9.0 if t >= MIDDAY_RATIO else 10.0


def _changed(cgm: list, basal: list, bolus: list) -> tuple:
    """The base history's rows with the quiet nights, the gaps and the drawn glucose in them."""
    # A day with no pump has no bolus either, and a bolus on a day lived by the moment is one of its own.
    bolus = [b for b in bolus if b["request_time"][:10] not in (*LIVED, "2026-11-15")
             and not _quiet(b["request_time"]) and not _within(b["request_time"], NO_BOLUS)]
    for b in bolus:
        if b["carb_ratio"] and b["request_time"] < APP_BOLUSES and "11" <= b["request_time"][11:13] < "18":
            b["carb_ratio"] = _midday(datetime.fromisoformat(b["request_time"]))
    for r in basal:
        if r["time"][11:] >= "18":
            r["profile_basal_rate"] = _evening(datetime.fromisoformat(r["time"]))
    for r in cgm:
        if _quiet(r["EventDateTime"]) and r["EventDateTime"][11:] < "06":
            r["Readings (CGM / BGM)"] = 104.0 + int(r["Readings (CGM / BGM)"]) % 5
    for r in basal:
        if _quiet(r["time"]) and r["time"][11:] < "06":
            r["basal_rate"] = round(0.47 + r["basal_rate"] % 0.05, 3)
    cgm = [r for r in cgm if not _within(r["EventDateTime"], NO_READING)]
    for r in cgm:
        for start, end, values in DRAWN:
            if start <= r["EventDateTime"] < end:
                first, last, at = (datetime.fromisoformat(t) for t in (start, end, r["EventDateTime"]))
                r["Readings (CGM / BGM)"] = float(values[int((at - first) / (last - first) * len(values))])
    basal = [r for r in basal if not _within(r["time"], NO_DELIVERY)]
    for r in basal:
        if _within(r["time"], [NO_RATE]):
            r["basal_rate"], r["profile_basal_rate"] = 0.0, None
    return cgm, basal, bolus


def _lived_day(store: str, iso: str, cgm: list, basal: list) -> None:
    """The readings and deliveries of a day the clock changed on, one each five minutes that were lived. A time
    that came round twice has another reading the second time."""
    glucose = {r["EventDateTime"][11:15]: r["Readings (CGM / BGM)"] for r in cgm if r["EventDateTime"][:10] == iso}
    rates = {r["time"][11:15]: r for r in basal if r["time"][:10] == iso}
    noon = _moment(datetime.fromisoformat(iso) + timedelta(hours=20))
    met, records = set(), []
    for moment in range(noon - 86400, noon + 86400, 300):
        wall = _wall(moment)
        if wall[:10] != iso:
            continue
        mgdl = int(glucose.get(wall[11:15], 120)) + (23 if wall in met else 0)
        met.add(wall)
        rate = rates[wall[11:15]]
        seq = moment // 300 * 8
        records += [_reading(seq, moment, mgdl), _record("LidBasalDelivery", seq + 1, moment + 60, commandedRateSourceRaw=3,
                    commandedRate=round(rate["basal_rate"] * 1000), profileBasalRate=round(rate["profile_basal_rate"] * 1000))]
    # Two boluses in the hours after the clock moved, and so one of them in an hour lived twice where there is one.
    changed = next(_moment(since) for since, _ in ZONES if _wall(_moment(since))[:10] == iso)
    for n, at in enumerate((changed - 2400, changed + 1200)):
        records += _bolus(at // 300 * 8 + 2, at, 2.4 + n, 24, options=0, ratio=10000, isf=40, target=110, override=0, iob=0.7)
    feed.record_pump_history(store, TZ, json.dumps(records), _told(noon + 86400))


def _pumps_own_boluses(store: str) -> None:
    """The kinds of bolus the pump gives that the base history has none of."""
    records = (
        _bolus(20_000_000, _at("2026-11-19 12:30:00"), 5.2, 60, options=1, food=5.2, ratio=10000, isf=40, target=110, percent=60, minutes=120, override=0)
        + _bolus(20_000_010, _at("2026-11-26 19:10:00"), 6.4, 64, options=1, food=6.4, ratio=10000, isf=40, target=110, percent=50, minutes=180, override=0)
        + _bolus(20_000_020, _at("2026-11-19 16:00:00"), 3.0, 30, options=0, food=3.0, ratio=10000, isf=40, target=110, delivered=1.15, override=0)
        + _bolus(20_000_030, _at("2026-11-22 15:00:00"), 2.0, options=2, isf=40, target=110, override=0)
        + _bolus(20_000_040, _at("2026-11-23 13:20:00"), 6.0, 45, options=0, food=4.5, correction=0.4, ratio=10000, isf=40, target=110, iob=1.3)
        # With these, most boluses of two days running have the midday carb ratio set since 8 December.
        + _bolus(20_000_060, _at("2026-12-13 13:30:00"), 4.0, 36, options=0, food=4.0, ratio=9000, isf=40, target=110, override=0)
        + _bolus(20_000_070, _at("2026-12-13 15:30:00"), 5.0, 45, options=0, food=5.0, ratio=9000, isf=40, target=110, override=0))
    feed.record_pump_history(store, TZ, json.dumps(records), _told(_at("2026-12-13 20:00:00")))
    with Store.open(store) as opened:
        opened.upsert_bolus([{"seq_num": 20_000_050, "request_time": "2026-11-19 21:40:00", "completion_time": "2026-11-19 21:42:00",
                              "description": "Standard", "completion": "Completed", "insulin": 1.8, "requested_insulin": 1.8, "carbs": 18.0,
                              "extended_bolus": "0"},
                             {"seq_num": 20_000_051, "request_time": "2026-11-20 13:00:00", "bolex_start_time": "2026-11-20 13:05:00",
                              "description": "Extended", "completion": "Completed", "insulin": 2.5, "requested_insulin": 2.5, "carbs": 50.0,
                              "extended_bolus": "1", "bolus_options": 1, "standard_percent": 50, "extended_duration": 90}])


def _app_boluses(store: str, boluses: list) -> None:
    """The base history's meals since the app sends them, with what the app wrote down of most: some with a
    correction in them, some changed in size, pairs of a pre-bolus and its Finish, corrections alone."""
    rng = random.Random(328)
    records, sent = [], []

    def give(seq, moment, units, carbs, worked, for_carbs, taken=None, kept=True):
        records.extend(_bolus(seq, moment, units, carbs, iob=round(rng.uniform(0, 2), 2)))
        if kept:
            hundredths = [None if x is None else round(x * 100) for x in (units, worked, for_carbs, taken)]
            sent.append({"t": (moment + 2) * 1000, "carbs": carbs, **dict(zip(("hundredths", "worked", "forCarbs", "taken"), hundredths))})

    for n, b in enumerate(boluses):
        seq, moment, carbs = 21_000_000 + 40 * n, _at(b["request_time"]), int(b["carbs"])
        food = round(carbs / 10, 2)
        if n % 6 == 1:
            give(seq, moment, round(food + 0.8, 2), carbs, round(food + 0.8, 2), food)
        elif n % 6 == 2:
            give(seq, moment, round(food + 1.5, 2), carbs, round(food + 0.5, 2), food)
        elif n % 6 == 3:
            give(seq, moment - 1200, 1.5, 0, 1.5, 0.0, -0.5)
            give(seq + 10, moment, food, carbs, food, food, 1.0)
        elif n % 6 == 4:
            give(seq, moment, food, carbs, None, None, kept=False)
        else:
            give(seq, moment, food, carbs, food, food)
        if n % 5 == 0:
            give(seq + 20, moment + 9000, 0.9, 0, 0.9, 0.0)
    feed.record_pump_history(store, TZ, json.dumps(records), _told(_at("2026-12-20 12:00:00")), json.dumps(sent))


def _pump_events() -> list:
    """Sleep every night, exercise now and then, a site change every third day, a suspend by hand."""
    rows, seq = [], 22_000_000
    for n in range(LENGTH - 4):
        day = datetime(2026, 11, 2) + timedelta(days=n)
        for hour, kind, minutes in ((23, "Sleep", 480.0), (17, "Exercise", 45.0) if n % 4 == 0 else (0, None, 0), (10, "Site/Cartridge Change", 0.0) if n % 3 == 0 else (0, None, 0),
                                    (20, "User Suspended", 0.0) if n == 9 else (0, None, 0)):
            if kind and day + timedelta(hours=hour) < END:
                seq += 1
                rows.append({"seq_num": seq, "time": (day + timedelta(hours=hour, minutes=n % 7)).strftime("%Y-%m-%d %H:%M:%S"), "event_type": kind, "duration_mins": minutes})
    # The later fills of the site changes that have more than one.
    for n, wall in enumerate(("2026-11-08 10:10:00", "2026-11-08 10:27:00", "2026-11-12 23:50:00", "2026-11-12 23:56:00", "2026-11-13 00:08:00")):
        rows.append({"seq_num": 23_000_000 + n, "time": wall, "event_type": "Site/Cartridge Change", "duration_mins": 0.0})
    return rows


@contextlib.contextmanager
def _now(wall: str):
    """What is written meanwhile is stamped ``wall``."""
    now = datetime.fromisoformat(wall)
    with mock.patch.object(engine_store, "wall_clock_now", lambda after=None: now), mock.patch.object(feed, "wall_clock_now", lambda after=None: now):
        yield


def _carbs(store: str) -> None:
    """Carbs with no bolus: from the phone, from the watch, one corrected, one taken out, one for a low."""
    def log(wall, grams, note=None):
        with _now(wall):
            return feed.log_carbs(store, TZ, wall, grams, note, _at(wall), _told(_at(wall)))
    log("2026-11-09 15:40:00", 12.0)
    log("2026-11-29 11:30:00", 20.0, "in an hour lived twice")
    log("2026-12-11 15:02:00", 16.0, "for the low")
    corrected = log("2026-12-05 10:15:00", 30.0)
    with _now("2026-12-05 10:20:00"):
        feed.change_carbs(store, corrected, 13.0)
    feed.take_out_carbs(store, log("2026-12-05 16:00:00", 40.0))
    with _now("2026-12-05 21:01:00"):
        feed.log_watch_carbs(store, TZ, json.dumps([["watch-1", "2026-12-05 20:45:00", 8, _at("2026-12-05 20:45:00")],
                                                   ["watch-2", "2026-12-05 21:00:00", 10, _at("2026-12-05 21:00:00")]]), _told(_at("2026-12-05 21:00:00")))


def _settings(ratio: float, evening: float) -> list:
    """The profile: minute, basal, correction factor, carb ratio, target."""
    return [[0, 0.65, 40.0, 10.0, 110.0], [360, 0.8, 40.0, 10.0, 110.0], [660, 0.8, 40.0, ratio, 110.0], [1080, evening, 40.0, 10.0, 110.0]]


def _captures(conn) -> None:
    """The settings every hour. For half a day after the evening basal goes up the active profile has a number no profile
    has, as the app once wrote (#65). For a day and a half in November the other profile is the active one, and for a day
    and a half in December a copy of the first, which is then taken out."""
    rows, t = [], datetime(2026, 10, 30)
    while t < END:
        segments = _settings(_midday(t), _evening(t))
        active = 0x0A01 if datetime(2026, 12, 1, 8) <= t < datetime(2026, 12, 1, 20) else 1
        if datetime(2026, 11, 10, 8) <= t < datetime(2026, 11, 11, 20):
            active = 2
        profiles = [(1, "Made up", segments), (2, "Other", [[0, 0.7, 45.0, 11.0, 110.0]])]
        if datetime(2026, 12, 2, 8) <= t < datetime(2026, 12, 3, 20):
            active = 3
            profiles.append((3, "Copy", segments))
        for idp, name, its in profiles:
            rows.append((t.strftime("%Y-%m-%d %H:%M:%S"), idp, active, name, 300, 1, 15.0, json.dumps(its), json.dumps([[1380, 420, [0, 1, 2, 3, 4, 5, 6]]])))
        t += timedelta(hours=1)
    conn.executemany("INSERT INTO profile_settings (captured_at, idp, active_idp, name, dia_min, carb_entry, max_bolus, "
                     "segments_json, control_iq_json) VALUES (?,?,?,?,?,?,?,?,?)", rows)


def _last_capture(store: str) -> None:
    """The newest capture, through the feed, which puts right what the ones before it say wrong."""
    segments, other = ([{"startTime": start, "basalRate": round(basal * 1000), "isf": round(isf), "carbRatio": round(ratio * 1000), "targetBg": round(target)}
                        for start, basal, isf, ratio, target in its] for its in (_settings(9.0, 0.7), [[0, 0.7, 45.0, 11.0, 110.0]]))
    every_day = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"]
    with _now("2026-12-20 11:58:00"):
        feed.record_settings(store, TZ, json.dumps({
            "profiles": {"activeIdp": 1, "profile": [{"idp": 1, "name": "Made up", "insulinDuration": 300, "carbEntry": 1, "maxBolus": 15000, "timeDependentSegments": segments},
                                                      {"idp": 2, "name": "Other", "insulinDuration": 300, "carbEntry": 1, "maxBolus": 15000, "timeDependentSegments": other}]},
            "controlIqSettings": {"sleepSchedule0": {"enabled": True, "activeDays": every_day, "startTime": 1380, "endTime": 420},
                                  "sleepSchedule1": {"enabled": False, "activeDays": [], "startTime": 0, "endTime": 0}}}))


def write(out: str) -> None:
    cgm, basal, bolus = made_up_history.history(LENGTH, END)
    cgm, basal, bolus = _changed(cgm, basal, bolus)
    from_the_app = [b for b in bolus if b["bolus_options"] == 0 and b["request_time"] >= APP_BOLUSES]
    with Store.open(out) as store:
        store.upsert_cgm(r for r in cgm if r["EventDateTime"][:10] not in LIVED)
        store.upsert_cgm([{"EventDateTime": "2026-11-08 09:01:30", "Readings (CGM / BGM)": 171.0, "Description": "EGV"},
                          {"EventDateTime": "2026-11-08 09:02:30", "Readings (CGM / BGM)": 119.0, "Description": "EGV"},
                          {"EventDateTime": "2026-11-08 17:02:10", "Readings (CGM / BGM)": None, "Description": "EGV"}])
        again = next(r for r in cgm if r["EventDateTime"] >= "2026-11-08 09:20:00")
        store.upsert_cgm([{**again, "EventDateTime": str(datetime.fromisoformat(again["EventDateTime"]) + timedelta(seconds=50))}])
        store.upsert_basal(r for r in basal if r["time"][:10] not in LIVED)
        store.upsert_bolus(b for b in bolus if b not in from_the_app)
        store.upsert_pump(_pump_events())
        with store.conn:
            _captures(store.conn)
    for iso in LIVED:
        _lived_day(out, iso, cgm, basal)
    _pumps_own_boluses(out)
    _app_boluses(out, from_the_app)
    _carbs(out)
    with Store.open(out) as store:
        made_up_history.answer_lows(store)
        store.record_prompt_response(detector="low", anchor_t=datetime(2026, 12, 14, 3, 5), answer="false-low", answered_at=datetime(2026, 12, 14, 8, 0))
        risen = max(p.anchor_t for p in build_pending_prompts(store, now=END) if p.detector == "missed-meal")
        store.record_prompt_response(detector="missed-meal", anchor_t=risen, answer="no", answered_at=datetime(2026, 12, 20, 10, 0))
        store.record_prompt_response(detector="low", anchor_t=datetime(2026, 11, 20, 23, 55), answer="not-sure", answered_at=datetime(2026, 11, 21, 8, 0))
        store.record_carb_entry_with_response(
            CarbEntry(t=datetime(2026, 12, 17, 15, 45), grams=None, certainty="unknown", source="rise-prompt", created_at=datetime(2026, 12, 17, 20, 0)),
            detector="missed-meal", anchor_t=datetime(2026, 12, 17, 15, 45), answered_at=datetime(2026, 12, 17, 20, 0))
    _last_capture(out)


if __name__ == "__main__":
    write(sys.argv[1])
