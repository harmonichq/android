"""``harmonic_data.rows`` for the app's JVM tests, which cannot load Python: this machine's Python runs it.

    python3 -m rows_served <store>

Each line in is a query, ``[sql, args as JSON]``; each line out ``[rows as JSON, null]`` or ``[null, what failed]``.
"""

import json
import sys

from harmonic_data.rows import Rows


def answered(work):
    try:
        out = [work(), None]
    except Exception as e:
        out = [None, repr(e)]
    print(json.dumps(out), flush=True)
    return out[1] is None


if __name__ == "__main__":
    opened = []
    if answered(lambda: opened.append(Rows(sys.argv[1]))):
        for line in sys.stdin:
            answered(lambda: opened[0].rows(*json.loads(line)))
        opened[0].close()
