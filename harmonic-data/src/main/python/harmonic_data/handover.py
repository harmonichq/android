"""What Python does last, before Kotlin writes the store (#230, docs/design/native-engine.md, section 4).

Kotlin's writer refuses a store from an older version, which can come from a backup or from an app that
skipped updates. So Python brings the store up to date once more, and leaves a copy of it to go back to.
The app calls it once, at its first write after the update (``LiveStore`` in Kotlin).
"""

from __future__ import annotations

import gc
import os
import sqlite3
import traceback
from contextlib import closing

from ciq_autotune.store import Store

from harmonic_data import server


def hand_over(store_path: str, copy_path: str) -> None:
    """Brings the store up to date, and copies it to ``copy_path``, checked. A copy that is there stays: it
    is from before Kotlin's first write. When this raises there is no copy, and Kotlin must not write.
    The app calls it on the store's one writer, with nothing between it and Kotlin's first write."""
    if os.path.exists(copy_path):
        return
    try:
        _hand_over(store_path, copy_path)
    except BaseException as failure:
        # The engine leaves its connection to the failure's frames, and Java can keep those for long. Closed after
        # Android has the store open, it would take Android's locks on the file away.
        while failure is not None:
            traceback.clear_frames(failure.__traceback__)
            failure = failure.__context__
        gc.collect()  # a connection of Python's keeps itself: only this closes it
        raise


def _hand_over(store_path: str, copy_path: str) -> None:
    server._routes(store_path)  # the server's start: it also rewrites what an older engine called its patterns
    part = copy_path + ".part"  # until it is whole and checked
    try:
        _clear(part)
        with Store.open(store_path) as store, closing(sqlite3.connect(part)) as copy:
            if store.pattern_migration_pending():
                raise RuntimeError("the store could not be brought up to date")
            store.conn.backup(copy)
            copy.execute("PRAGMA journal_mode = DELETE")  # all in the one file
            found = [text for (text,) in copy.execute("PRAGMA integrity_check")]
            if found != ["ok"] or copy.execute("PRAGMA foreign_key_check").fetchone():
                raise RuntimeError(f"the store is damaged: {found[:3]}")
            if _shape(copy) != _shape(store.conn):
                raise RuntimeError("the copy is not the store")
        _to_disk(part)
        os.replace(part, copy_path)
        _to_disk(os.path.dirname(os.path.abspath(copy_path)))
    finally:
        _clear(part)


def _clear(part: str) -> None:
    for path in (part, part + "-wal", part + "-shm", part + "-journal"):
        if os.path.exists(path):
            os.remove(path)


def _shape(conn) -> list:
    """The version, and every table with how many rows it has."""
    tables = [name for (name,) in map(tuple, conn.execute("SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name"))]
    return [conn.execute("PRAGMA user_version").fetchone()[0]] + [
        (name, conn.execute(f'SELECT count(*) FROM "{name}"').fetchone()[0]) for name in tables]


def _to_disk(path: str) -> None:
    """Returns once ``path``, a file or a folder, would outlive a dead battery."""
    fd = os.open(path, os.O_RDONLY)
    try:
        os.fsync(fd)
    finally:
        os.close(fd)
