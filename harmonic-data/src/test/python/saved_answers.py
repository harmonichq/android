"""Saves the made-up history (made_up_cases.py) and Python's answers for it beside Kotlin's tests, for three
moments: as it is, on the day the clock moved three hours west, and with six days of data.

    ./gradlew :harmonic-data:saveAnswers

    <folder>/<moment>/store.sqlite.gz, answers.json.gz    as engine_answers.py writes them, with whole/rows.json.gz

It is run again when Python's half of the app changes an answer; test_saved_answers.py says when.
"""

import gzip
import json
import os
import sqlite3
import sys
import tempfile
from contextlib import closing

import engine_answers
import made_up_cases

#: Each moment's name, its cut-off day, and the days compared at it.
MOMENTS = {
    "whole": ("-", ",".join(made_up_cases.DAYS)),
    "2026-11-29": ("2026-11-29", "2026-11-28,2026-11-29"),
    "2026-11-04": ("2026-11-04", "2026-11-04"),
}

#: What is saved of each. The pieces' answers are long, and are saved for the whole history alone.
FILES = {name: ["answers.json"] for name in MOMENTS}
FILES["whole"] += [f"{piece}.json" for piece in engine_answers.PIECES]


def _zip(source: str, out: str) -> None:
    with open(source, "rb") as f, open(out, "wb") as raw, gzip.GzipFile(fileobj=raw, mode="wb", mtime=0, filename="") as packed:
        packed.write(f.read())


def save(folder: str) -> None:
    with tempfile.TemporaryDirectory() as at:
        history = os.path.join(at, "history.sqlite")
        made_up_cases.write(history)
        for name, (cut_off, days) in MOMENTS.items():
            worked, out = os.path.join(at, name), os.path.join(folder, name)
            engine_answers.main(history, worked, cut_off, days)
            with closing(sqlite3.connect(os.path.join(worked, "store.sqlite"))) as conn:
                conn.execute("VACUUM")
            os.makedirs(out, exist_ok=True)
            for file in ("store.sqlite", *FILES[name]):
                _zip(os.path.join(worked, file), os.path.join(out, file + ".gz"))


def read(folder: str, name: str, file: str = "answers.json") -> dict:
    with gzip.open(os.path.join(folder, name, file + ".gz"), "rt") as f:
        return json.load(f)


def unzip(folder: str, name: str, out: str) -> None:
    with gzip.open(os.path.join(folder, name, "store.sqlite.gz"), "rb") as f, open(out, "wb") as store:
        store.write(f.read())


if __name__ == "__main__":
    if sys.version_info[:2] != (3, 14):
        sys.exit("it needs Python 3.14, the version in the app")
    save(sys.argv[1])
