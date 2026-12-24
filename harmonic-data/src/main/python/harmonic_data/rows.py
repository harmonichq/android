"""Rows of the store for the app's own Kotlin (``StoreReads.kt``, #230).

Python carries its own copy of SQLite, and Android has another. Two copies in one app do not see each
other's locks, so a read through Android's while Python writes can find the file damaged, and a file one
finds sound the other can lose rows from. The app therefore reads the live store through this copy alone
until Python has handed the store over (``LiveStore.kt``), and through Android's from then on.
This loads without the engine, so a read never waits for that.
"""

from __future__ import annotations

import json
import sqlite3
from pathlib import Path


class Rows:
    """The store as it is at the first query, until ``close``. It writes no row, and a store that is not there is an error."""

    def __init__(self, store_path: str):
        # Not mode=ro: with that some builds of SQLite cannot open a store whose journal is not there, as after a clean close.
        self._conn = sqlite3.connect(f"{Path(store_path).as_uri()}?mode=rw", uri=True, isolation_level=None)
        self._conn.execute("PRAGMA query_only = ON")
        self._conn.execute("BEGIN")  # one view for every query, whatever is written meanwhile

    def rows(self, sql: str, args: str) -> str:
        """The rows of ``sql`` as JSON, given ``args`` (a JSON list of text). In one string, as each value
        handed over by itself would wait its turn while an analysis runs."""
        return json.dumps(self._conn.execute(sql, json.loads(args)).fetchall(), allow_nan=False)

    def close(self) -> None:
        self._conn.close()
