"""Every answer for a database's latest day, and Insights, in a folder, for the app's JVM tests, by Gradle (`engineAnswers`):

    python3 -m answer_files <database> <folder>

It computes on a copy in the folder and leaves the database as it was.
"""

import json
import os
import shutil
import sys

import before_kotlin
from harmonic_data import answers, kept, server


def main():
    source, folder = sys.argv[1:]
    os.makedirs(folder, exist_ok=True)
    store_path = os.path.join(folder, "store.sqlite")
    for leftover in [store_path + suffix for suffix in ("", "-wal", "-shm", ".derived.sqlite", ".derived.sqlite-wal", ".derived.sqlite-shm", kept.SUFFIX)]:
        if os.path.exists(leftover):
            os.remove(leftover)
    shutil.copyfile(source, store_path)
    frame = json.loads(answers.status(store_path))["answer"]
    latest = frame["latest_data_day"]
    files = {
        "overview.json": before_kotlin.overview(store_path),
        "day.json": before_kotlin.day(store_path, latest),
        "navigator.json": before_kotlin.navigator(store_path, latest[:7]),
        **{f"basal-{w}.json": json.loads(answers.basal(store_path, w))["answer"] for w in answers.WINDOWS},
    }
    files = {name: json.dumps(answer) for name, answer in files.items()}
    files["status.json"] = json.dumps(frame)
    # Insights last: its read records the follow-up reconcile in the copy.
    files["insights.json"] = server.read(store_path)
    for name, text in files.items():
        with open(os.path.join(folder, name), "w") as f:
            f.write(text)


if __name__ == "__main__":
    main()
