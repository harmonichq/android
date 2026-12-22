"""Moving the website's history onto the phone, and comparing the two feeds.

The export is a ``sqlite3 .backup`` of the website's database. Both steps work on
a private copy of it that the engine's own ``Store.open`` brings up to the phone
engine's schema, so an export from an older website reads the same as a new one.

``move_history`` copies every table the engine keeps, row for row, then checks
per table that every website key is on the phone and nothing was doubled.
``compare_with_website`` checks the phone's own pump history against the
website's, key by key, without writing anything.

Run on a computer for a dry run: ``python -m harmonic_data.move --help``.
"""

from __future__ import annotations

import argparse
import json
import os
import shutil
import sqlite3
import sys
import tempfile
from contextlib import contextmanager
from dataclasses import dataclass, field

from ciq_autotune.store import Store

from . import feed

# Tables the move leaves on the website, and why.
LEFT_BEHIND = {
    "credentials": "the Tandem Source password, locked with a key that stays on the server",
    "fetch_status": "the website's own Tandem Source fetches",
    "input_data_revision": "the phone keeps its own",
    "recorded_data_revision": "the phone keeps its own",
}

# Tables both the phone and the website fill, keyed by the pump's own identity
# (seqNum, a reading's time, a settings capture). A key both hold is one event:
# the phone keeps its own row, but a phone reading (feed.DEXCOM) gives way to the
# pump's. Every other table holds what Connor entered or decided on the website
# and must not already hold anything else on the phone.
SHARED = ("basal_events", "bolus_events", "cgm_readings", "iob_events",
          "pump_events", "profile_settings")

# Copy parents before the rows that point at them.
_FIRST = SHARED + ("carb_entries", "prompt_responses")

# The pump history tables the comparison reads, and what the phone's feed calls them.
_PUMP_TABLES = ("basal_events", "bolus_events", "cgm_readings", "iob_events", "pump_events")
_FEED_UPSERTS = dict(zip(_PUMP_TABLES, ("upsert_basal", "upsert_bolus", "upsert_cgm",
                                        "upsert_iob", "upsert_pump")))
_FEED_KEYS = dict(zip(_PUMP_TABLES, ("basal", "bolus", "cgm", "iob", "pump")))


@dataclass
class Report:
    lines: list = field(default_factory=list)
    ok: bool = True

    def add(self, line: str = "") -> None:
        self.lines.append(line)

    def problem(self, line: str) -> None:
        self.ok = False
        self.add(line)

    def text(self) -> str:
        return "\n".join(self.lines)


@contextmanager
def _website(conn: sqlite3.Connection, export_path: str, work_dir: str):
    """Attach a private copy of the export, as ``web``, at the engine's schema."""
    fd, copy = tempfile.mkstemp(suffix=".sqlite", dir=work_dir)
    os.close(fd)
    try:
        shutil.copyfile(export_path, copy)
        Store.open(copy).close()  # the engine's own migration
        conn.execute("ATTACH DATABASE ? AS web", (copy,))
        try:
            yield
        finally:
            conn.execute("DETACH DATABASE web")
    finally:
        for path in (copy, copy + "-wal", copy + "-shm"):
            if os.path.exists(path):
                os.remove(path)


def _tables(conn, schema: str) -> list:
    return [r[0] for r in conn.execute(
        f"SELECT name FROM {schema}.sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%'")]


def _columns(conn, schema: str, table: str) -> list:
    return [r[1] for r in conn.execute(f"PRAGMA {schema}.table_info({table})")]


def _key(conn, table: str) -> list:
    info = sorted((r[5], r[1]) for r in conn.execute(f"PRAGMA main.table_info({table})") if r[5])
    return [name for _, name in info]


def _count(conn, sql: str, params=()) -> int:
    return conn.execute(sql, params).fetchone()[0]


def _match(key: list, a: str, b: str) -> str:
    return " AND ".join(f"{a}.{k} IS {b}.{k}" for k in key)


def _absent(conn, table, key, src, dst) -> int:
    """Rows of ``src`` whose key ``dst`` lacks."""
    return _count(conn, f"SELECT count(*) FROM {src}.{table} s WHERE NOT EXISTS "
                        f"(SELECT 1 FROM {dst}.{table} d WHERE {_match(key, 'd', 's')})")


def _not_verbatim(conn, table, cols, src, dst) -> int:
    """Rows of ``src`` with no identical row in ``dst``."""
    c = ", ".join(cols)
    return _count(conn, f"SELECT count(*) FROM (SELECT {c} FROM {src}.{table} "
                        f"EXCEPT SELECT {c} FROM {dst}.{table})")


def _order(tables: list) -> list:
    return [t for t in _FIRST if t in tables] + sorted(t for t in tables if t not in _FIRST)


def move_history(store_path: str, export_path: str) -> Report:
    """Copy the website's history into the phone's store and check it per table.

    Refuses, writing nothing, when the website holds a column the phone's engine
    does not know (update the app first), or when the phone already holds
    entries or decisions of its own that the website lacks. Where both hold a
    key the phone's row stays, except that a pump reading from the website
    replaces the phone's own reading at the same time. Running it again copies
    nothing new and prints the same check.
    """
    report = Report()
    report.add("Moving the website's history to the phone")
    with Store.open(store_path) as store, \
            _website(store.conn, export_path, os.path.dirname(os.path.abspath(store_path))):
        conn = store.conn
        phone_tables, web_tables = _tables(conn, "main"), _tables(conn, "web")
        moved = _order([t for t in web_tables if t in phone_tables and t not in LEFT_BEHIND])
        columns = {}
        for t in moved:
            web_cols, phone_cols = _columns(conn, "web", t), _columns(conn, "main", t)
            newer = [c for c in web_cols if c not in phone_cols]
            if newer:
                report.problem(f"REFUSED: the website's {t} has columns this app does not "
                               f"know ({', '.join(newer)}). Update the app, then move again.")
            columns[t] = [c for c in web_cols if c in phone_cols]
        for t in moved:
            if t not in SHARED and _not_verbatim(conn, t, columns[t], "main", "web"):
                report.problem(f"REFUSED: the phone's {t} already holds entries the website "
                               f"does not have. Nothing was moved.")
        if not report.ok:
            return report

        keys = {t: _key(conn, t) for t in moved}
        before = {t: _count(conn, f"SELECT count(*) FROM main.{t}") for t in moved}
        new = {t: _absent(conn, t, keys[t], "web", "main") for t in moved}
        with store._write_transaction():  # the engine's commit boundary
            # A phone reading would block the pump's at the same time, so it goes first (#201).
            conn.execute("DELETE FROM main.cgm_readings WHERE type = ? AND t IN "
                         "(SELECT t FROM web.cgm_readings WHERE type IS NOT ?)", (feed.DEXCOM, feed.DEXCOM))
            for t in moved:
                c = ", ".join(columns[t])
                conn.execute(f"INSERT INTO main.{t} ({c}) SELECT {c} FROM web.{t} WHERE true "
                             f"ON CONFLICT DO NOTHING")
            # Advance the store's revisions as every engine write does, so results
            # computed before the move are known to be out of date.
            store._advance_revision(recorded_data=True)

        report.add(f"{'table':<22}{'website':>9}{'phone before':>14}{'phone after':>13}"
                   f"{'missing':>9}{'doubled':>9}{'kept phone':>12}")
        for t in moved:
            web = _count(conn, f"SELECT count(*) FROM web.{t}")
            after = _count(conn, f"SELECT count(*) FROM main.{t}")
            missing = _absent(conn, t, keys[t], "web", "main")
            doubled = after - before[t] - new[t]
            # Same key on both, different values: the phone's row stayed.
            kept = _not_verbatim(conn, t, columns[t], "web", "main") - missing
            report.add(f"{t:<22}{web:>9}{before[t]:>14}{after:>13}{missing:>9}{doubled:>9}{kept:>12}")
            if missing or doubled:
                report.problem(f"  PROBLEM: {t} lost {missing} and doubled {doubled} rows.")
        left = [t for t in web_tables if t not in moved]
        if left:
            report.add("Left on the website:")
            for t in left:
                n = _count(conn, f"SELECT count(*) FROM web.{t}")
                why = LEFT_BEHIND.get(t, "this app's engine does not know this table")
                report.add(f"  {t} ({n} rows): {why}")
        report.add("Nothing was lost or doubled." if report.ok
                   else "Something was lost or doubled: see PROBLEM above.")
    return report


# The tables keyed by the pump's sequence number.
_PUMP_TABLES = ("basal_events", "bolus_events", "iob_events", "pump_events")


def newest_seq(export_path: str):
    """The export's newest pump record (its sequence number), or None. Reads it unchanged."""
    conn = sqlite3.connect(f"file:{export_path}?mode=ro", uri=True)
    try:
        have = {r[0] for r in conn.execute("SELECT name FROM sqlite_master WHERE type = 'table'")}
        seqs = [conn.execute(f"SELECT MAX(seq_num) FROM {t}").fetchone()[0] for t in _PUMP_TABLES if t in have]
    finally:
        conn.close()
    return max((s for s in seqs if s is not None), default=None)


def compare_with_website(export_path: str, tz: str, records_json: str, work_dir: str) -> Report:
    """The phone's own pump history against the website's, for the days both hold.

    The phone's records go through the engine into a store in memory, never into
    the phone's own. Keys are the pump's seqNum (a CGM reading's time for
    readings), so the same event from both feeds lines up exactly.
    """
    report = Report()
    rows = feed.pump_rows(json.loads(records_json), tz)
    with Store(sqlite3.connect(":memory:")) as phone:
        for t in _PUMP_TABLES:
            getattr(phone, _FEED_UPSERTS[t])(rows[_FEED_KEYS[t]])
        _compare(phone.conn, export_path, work_dir, report)
    return report


def _compare(conn, export_path: str, work_dir: str, report: Report) -> None:
    with _website(conn, export_path, work_dir):
        report.add("The phone's own pump history against the website's")
        report.add(f"{'table':<16}{'from':>21}{'to':>21}{'phone':>8}{'website':>9}"
                   f"{'only phone':>12}{'only web':>10}{'differ':>8}")
        for t in _PUMP_TABLES:
            lo, hi = conn.execute(f"SELECT min(t), max(t) FROM main.{t}").fetchone()
            if lo is None:
                report.add(f"{t:<16}  the phone holds none")
                continue
            key, cols = _key(conn, t), _columns(conn, "main", t)
            others = [c for c in cols if c not in key]
            span = "t >= ? AND t <= ?"
            n_phone = _count(conn, f"SELECT count(*) FROM main.{t}")
            n_web = _count(conn, f"SELECT count(*) FROM web.{t} WHERE {span}", (lo, hi))
            only_phone = _absent(conn, t, key, "main", "web")
            only_web = _count(conn, f"SELECT count(*) FROM web.{t} w WHERE {span.replace('t ', 'w.t ')} "
                                    f"AND NOT EXISTS (SELECT 1 FROM main.{t} m WHERE {_match(key, 'm', 'w')})",
                              (lo, hi))
            joined = f"FROM main.{t} m JOIN web.{t} w ON {_match(key, 'm', 'w')}"
            differ = _count(conn, f"SELECT count(*) {joined} WHERE "
                                  + " OR ".join(f"m.{c} IS NOT w.{c}" for c in others))
            report.add(f"{t:<16}{lo:>21}{hi:>21}{n_phone:>8}{n_web:>9}{only_phone:>12}{only_web:>10}{differ:>8}")
            if only_phone or only_web or differ:
                report.ok = False
            for c in others:
                n = _count(conn, f"SELECT count(*) {joined} WHERE m.{c} IS NOT w.{c}")
                if n:
                    k, mine, theirs = conn.execute(
                        f"SELECT m.{key[0]}, m.{c}, w.{c} {joined} WHERE m.{c} IS NOT w.{c} "
                        f"ORDER BY m.{key[0]} LIMIT 1").fetchone()
                    report.add(f"  {c} differs in {n} rows, first at {key[0]} {k}: "
                               f"phone {mine!r}, website {theirs!r}")
        report.add("The phone's pump history matches the website's." if report.ok
                   else "The phone's pump history differs from the website's: see above.")


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(prog="python -m harmonic_data.move", description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--store", required=True, help="the phone's store (created if absent)")
    parser.add_argument("--export", required=True, help="the website's database, from sqlite3 .backup")
    args = parser.parse_args(argv)
    report = move_history(args.store, args.export)
    print(report.text())
    return 0 if report.ok else 1


if __name__ == "__main__":
    sys.exit(main())
