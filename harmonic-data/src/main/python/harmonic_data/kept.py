"""The phone's own file of finished answers, beside the store (``<store>.kept.sqlite``).

A record is kept by a digest of what it was worked out from, and stays current while
that digest is unchanged, so a new reading today leaves every finished day's record
alone (ADR 104, ADR 152). A day is *finished* once the store holds data for a later one.

Working out a digest from the rows themselves would read the whole history at every
question, so the file also keeps one digest per finished date. ``changed`` drops the
dates a write changed. The file remembers which revision of the store its dates are
for: after a write that did not say what it changed, or a crash between the store and
this file, the revisions differ and every date is read again.
"""

from __future__ import annotations

import bisect
import hashlib
import json
import sqlite3
import zlib
from contextlib import closing, contextmanager
from datetime import date, timedelta
from functools import cached_property

from ciq_autotune.store import Store

from harmonic_data import lived

SUFFIX = ".kept.sqlite"
# Every table whose rows belong to a date, and the engine's answers read.
DATED = ("cgm_readings", "bolus_events", "basal_events", "pump_events", "carb_entries")
_LOW = 70  # the engine's low line: a low is read past a window's edge while the edge is at or under it
_DAY = timedelta(days=1)
_last_all = (None, None)  # the store and revision ``Finished.all`` last answered, and its answer


# --- The file ---------------------------------------------------------------------------


@contextmanager
def _file(store_path: str):
    """The kept file in one transaction that has the file to itself."""
    with closing(sqlite3.connect(store_path + SUFFIX, timeout=30.0, isolation_level=None)) as conn:
        conn.execute("BEGIN IMMEDIATE")
        if conn.execute("SELECT count(*) FROM sqlite_master WHERE name IN ('records', 'dates', 'dates_for')").fetchone()[0] < 3:
            conn.execute("DROP TABLE IF EXISTS kept")  # as the file was before ADR 152
            conn.execute("CREATE TABLE IF NOT EXISTS records (key TEXT PRIMARY KEY, digest TEXT NOT NULL, payload BLOB NOT NULL)")
            conn.execute("CREATE TABLE IF NOT EXISTS dates (date TEXT PRIMARY KEY, digest TEXT)")
            conn.execute("CREATE TABLE IF NOT EXISTS dates_for (id INTEGER PRIMARY KEY CHECK (id = 1), revision INTEGER)")
        yield conn
        conn.execute("COMMIT")


def read(store_path: str, key: str):
    """The record kept for ``key`` as ``(digest, value)``, or None."""
    with _file(store_path) as conn:
        row = conn.execute("SELECT digest, payload FROM records WHERE key = ?", (key,)).fetchone()
    return row and (row[0], json.loads(zlib.decompress(row[1])))


def digests(store_path: str) -> dict:
    """Every record's digest by its key."""
    with _file(store_path) as conn:
        return dict(conn.execute("SELECT key, digest FROM records"))


def write(store_path: str, key: str, digest: str, value):
    """Keeps ``value`` and returns it as a later read will."""
    text = json.dumps(value)
    with _file(store_path) as conn:
        conn.execute("INSERT OR REPLACE INTO records (key, digest, payload) VALUES (?, ?, ?)",
                     (key, digest, zlib.compress(text.encode())))
    return json.loads(text)


def forget(store_path: str) -> None:
    """Another engine version: its answers may differ. Insights' last one stays to be shown, as
    older, until the new engine's lands."""
    with _file(store_path) as conn:
        conn.execute("DELETE FROM records WHERE key != 'insights'")
        conn.execute("UPDATE records SET digest = ''")


def outdate(store_path: str, key: str) -> None:
    """The record for ``key`` stays to be shown, as older, until it is worked out again."""
    with _file(store_path) as conn:
        conn.execute("UPDATE records SET digest = '' WHERE key = ?", (key,))


def changed(store_path: str, before: int, after: int, dates) -> None:
    """A write took the store from revision ``before`` to ``after`` and changed rows on ``dates`` alone."""
    with _file(store_path) as conn:
        if conn.execute("SELECT 1 FROM dates_for WHERE revision = ?", (before,)).fetchone():
            conn.executemany("INSERT OR REPLACE INTO dates (date, digest) VALUES (?, NULL)", [(d,) for d in dates])
            conn.execute("UPDATE dates_for SET revision = ?", (after,))


@contextmanager
def snapshot(store_path: str):
    """The store as it is now, for one computation: a write meanwhile is not seen, and does
    not undo the work."""
    with Store.open(store_path):  # brings the store to this engine's shape
        pass
    with Store.open_queryonly(store_path) as store:
        store.conn.execute("BEGIN")
        yield store


# --- Digests ----------------------------------------------------------------------------


def _text(at) -> str:
    return at.strftime("%Y-%m-%d %H:%M:%S")


def _hash(*parts) -> str:
    return hashlib.sha256(repr(parts).encode()).hexdigest()


def _rows(conn, sql: str, args=()) -> list:
    return [tuple(row) for row in conn.execute(sql, args)]


def _date_digests(store, only=None) -> dict:
    """A digest of every row on each date, or on each of ``only``."""
    hashes: dict = {}
    for table in DATED:
        if only is None:
            found = [_rows(store.conn, f"SELECT * FROM {table} WHERE t IS NOT NULL ORDER BY t, rowid")]
        else:
            found = [_rows(store.conn, f"SELECT * FROM {table} WHERE t >= ? AND t < ? ORDER BY t, rowid", _bounds(d))
                     for d in only]
        at = [c[1] for c in store.conn.execute(f"PRAGMA table_info({table})")].index("t")
        for rows in found:
            for row in rows:
                on = hashes.get(row[at][:10])
                if on is None:
                    on = hashes[row[at][:10]] = hashlib.sha256()
                on.update(repr((table, row)).encode())
    return {d: h.hexdigest() for d, h in hashes.items()}


def _bounds(iso: str) -> tuple:
    return f"{iso} 00:00:00", f"{date.fromisoformat(iso) + _DAY} 00:00:00"


class Finished:
    """The finished days of one snapshot, and the digest of what each record reads."""

    def __init__(self, store_path: str, store):
        self.store, self.conn = store, store.conn
        self.revision = store.recorded_data_revision()
        self.newest = store.latest_cgm_or_basal_timestamp()
        #: The day of the newest data: the only one still being written.
        self.today = self.newest.date() if self.newest else None
        self._store_path = store_path

    @cached_property
    def _dates(self) -> dict:
        if self.today is None:
            return {}
        store_path = self._store_path
        with _file(store_path) as conn:
            known = conn.execute("SELECT 1 FROM dates_for WHERE revision = ?", (self.revision,)).fetchone()
            have = dict(conn.execute("SELECT date, digest FROM dates")) if known else None
        if have is None:
            found = _date_digests(self.store)
        else:
            missing = [d for d, digest in have.items() if digest is None and d < self.today.isoformat()]
            found = _date_digests(self.store, missing) if missing else {}
        if have is None or found:
            with _file(store_path) as conn:
                # A write since this snapshot has moved the file on: these are not its dates.
                now = conn.execute("SELECT revision FROM dates_for").fetchone()
                if have is None and (now is None or now[0] is None or now[0] < self.revision):
                    conn.execute("DELETE FROM dates")
                    conn.execute("INSERT OR REPLACE INTO dates_for (id, revision) VALUES (1, ?)", (self.revision,))
                    now = (self.revision,)
                if now is not None and now[0] == self.revision:
                    conn.executemany("INSERT OR REPLACE INTO dates (date, digest) VALUES (?, ?)", found.items())
        return {d: digest for d, digest in {**(have or {}), **found}.items()
                if digest is not None and d < self.today.isoformat()}

    @cached_property
    def _settings(self) -> list:
        """The pump's settings at each capture that differed from the one before it. They are
        captured every hour, nearly always unchanged, and the engine reads which settings
        were in force, so a repeat says nothing new."""
        return _rows(self.conn, """
            WITH captures AS (
              SELECT captured_at, group_concat(json_array(idp, active_idp, name, dia_min, carb_entry, max_bolus,
                                                          segments_json, control_iq_json)) AS settings
              FROM (SELECT * FROM profile_settings ORDER BY captured_at, idp) GROUP BY captured_at),
            compared AS (SELECT captured_at, settings, lag(settings) OVER (ORDER BY captured_at) AS before FROM captures)
            SELECT captured_at, settings FROM compared WHERE before IS NOT settings ORDER BY captured_at""")

    def all(self) -> str:
        """Every finished day, the settings' changes, the prompts' answers and today's logged carbs:
        what an answer over many days is kept by, so it is worked out once a day. Several answers ask it of the
        same store, so the last one is remembered."""
        global _last_all
        asked, (last, digest) = (self._store_path, self.revision), _last_all
        if last != asked:
            digest = self._all()
            _last_all = asked, digest
        return digest

    def _all(self) -> str:
        # Each of the three instants the engine takes for the newest data in one analysis or another.
        bolus = self.conn.execute("SELECT max(t) FROM bolus_events").fetchone()[0]
        ends = (_text(self.newest), max(_text(self.newest), bolus or ""), _text(self.store.latest_data_instant())) if self.newest else ()
        return _hash("all", sorted(self._dates.items()), self._settings,
                     _rows(self.conn, "SELECT * FROM prompt_responses ORDER BY id"),
                     # A wrong entry made today must not stay in an answer until tomorrow.
                     _rows(self.conn, "SELECT id, t, grams FROM carb_entries WHERE t >= ? ORDER BY id", (f"{self.today} 00:00:00",)),
                     [(self._answers_after(end), _rows(self.conn, "SELECT id FROM carb_entries WHERE created_at > ? AND t < ? ORDER BY id",
                                                       (end, f"{self.today} 00:00:00"))) for end in ends])

    def _answers_after(self, end: str) -> list:
        """The answers given after ``end``. The engine leaves out an answer, or a carb entry, given
        after the newest data it reads, and counts it once later data has arrived: so which ones
        those are is part of what an answer was worked out from. (A false low it counts at once;
        naming it too costs one more calculation, with the same result.)"""
        return _rows(self.conn, "SELECT id FROM prompt_responses WHERE answered_at > ? ORDER BY id", (end,))

    def _low_at_edge(self, first: date, last: date, order: str) -> bool:
        row = self.conn.execute(f"SELECT bg FROM cgm_readings WHERE t >= ? AND t < ? ORDER BY t {order} LIMIT 1",
                                (f"{first} 00:00:00", f"{last + _DAY} 00:00:00")).fetchone()
        return row is not None and row[0] is not None and row[0] <= _LOW

    def _span(self, first: date, last: date) -> tuple:
        """The finished rows of ``first`` to ``last``, and of each day past an edge that a low
        runs across, a day at a time until its edge is out of the low or a day has no reading
        (the engine's ``low_nadirs``)."""
        low = self._low_at_edge(first, last, "ASC")
        while low:
            first -= _DAY
            low = self._low_at_edge(first, first, "ASC")
        low = last < self.today and self._low_at_edge(first, last, "DESC")
        while low:
            last += _DAY
            low = last < self.today and self._low_at_edge(last, last, "DESC")
        lo, hi = f"{first} 00:00:00", f"{last + _DAY} 00:00:00"
        dates = [(first + timedelta(days=i)).isoformat() for i in range((last - first).days + 1)]
        after = {row[0] for row in self._answers_after(_text(self.newest))}
        return ([self._dates.get(d) for d in dates],
                [change for change in self._settings if change[0] < hi],
                [(row, row[0] in after) for row in
                 _rows(self.conn, "SELECT id, * FROM prompt_responses WHERE anchor_t >= ? AND anchor_t < ? ORDER BY id", (lo, hi))],
                self._programmed_before(first))

    def _programmed_before(self, first: date):
        """The last programmed basal rate before ``first``, which the day's totals start from."""
        at = bisect.bisect_left(self._programmed, (first.isoformat(),))
        return self._programmed[at - 1][1] if at else None

    @cached_property
    def _programmed(self) -> list:
        return [(row[0], row[2]) for row in self.conn.execute(
            "SELECT substr(t, 1, 10) AS date, max(t), profile_basal_rate FROM basal_events "
            "WHERE profile_basal_rate IS NOT NULL GROUP BY date ORDER BY date")]

    def day(self, d: date) -> str:
        """What a finished day reads: the finished rows of it and three days either side (its
        findings' context and the timeline's padding), and the pump's sleep schedule now, which
        the engine draws on every day. Yesterday's night runs into this morning, so yesterday
        reads this morning too, three hours at a time until noon."""
        morning = None
        if d == self.today - _DAY:
            hour = min(12, self.newest.hour // 3 * 3)
            morning = [_rows(self.conn, f"SELECT * FROM {table} WHERE t >= ? AND t < ? ORDER BY t, rowid",
                             (f"{self.today} 00:00:00", f"{self.today} {hour:02d}:00:00")) for table in DATED]
        sleep = _rows(self.conn, "SELECT control_iq_json FROM profile_settings ORDER BY captured_at DESC, idp LIMIT 1")
        # Only a day the phone's clock changed on has any of these, so every other keeps its digest.
        moments = lived.digest(self.conn, d)
        return _hash("day", self._span(d - 3 * _DAY, d + 3 * _DAY), morning, sleep, *([moments] if moments else []))

    def month(self, first: date, last: date) -> str | None:
        """What a month of the date picker reads: its days and nine either side. None while
        that reaches today."""
        if last + 9 * _DAY >= self.today:
            return None
        return _hash("month", self._span(first - 9 * _DAY, last + 9 * _DAY))

    def cut_short(self, d: date) -> bool:
        """Whether the engine's 30-day window starts inside ``d``: it then attributes the day's
        findings from part of the day, and from all of it the day after (``build_model_view``)."""
        return d == (self.newest - timedelta(days=30)).date()
