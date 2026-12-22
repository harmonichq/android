"""Splits a forecast line into what each part of the model's state adds to it.

The line to two hours is linear in the model's state (smoothed glucose, trend, four insulin stages,
three carb stages) plus a constant, so 24 recorded points give the state back exactly and each
point divides into five terms: constant, glucose above target, trend, insulin, carbs.

Run:
    uv run --with numpy python split_line.py <file> [--before-fade]

<file> is JSON holding one object with a 24-value "line", or one such object per line (the
phone's suggestions record, runs.jsonl, works as it is: objects with no "line" are skipped).
Give --before-fade for a line recorded before the trend fade (issue #207, builds before
2026-12-22), which was stepped with no fade.

It needs model.py and constants.json beside it and nothing else. A line with a point at the
floor of 20 is skipped: the floor breaks the arithmetic.

It prints each line's state and its split at 30, 60, 90 and 120 minutes, and for several lines
the median split at 120. A recorded line holds real glucose values; the output does too.
"""
import json
import statistics
import sys

import numpy as np

import model

TERMS = ("constant", "glucose above target", "trend", "insulin", "carbs")
NU, NC = model.NU, model.NC


def ahead(g, d, ins, carb, constant, fade):
    """model.Model.ahead() on a given state, less 110, with no floor. [constant] 0 leaves the rows' constants out."""
    ins, carb, line = list(ins), list(carb), []
    rows = [row[:-1] + [row[-1] * constant] for row in model.STEP]
    for step in range(24):
        g, d = model._weigh(rows[0], g, d, ins, carb), model._weigh(rows[1], g, d, ins, carb)
        if fade and step >= 6:
            d *= model.D_
        model._cascade(ins, model.INS_POLES, 0.0)
        model._cascade(carb, model.CARB_POLES, 0.0)
        line.append(g)
    return line


def basis(fade):
    """One column per state value: the line that value alone gives. And the line the constants alone give."""
    columns = []
    for k in range(2 + NU + NC):
        unit = [0.0] * (2 + NU + NC)
        unit[k] = 1.0
        columns.append(ahead(unit[0], unit[1], unit[2:2 + NU], unit[2 + NU:], 0.0, fade))
    return np.array(columns).T, np.array(ahead(0.0, 0.0, [0.0] * NU, [0.0] * NC, 1.0, fade))


def split(line, fade):
    a, constant = basis(fade)
    y = np.array(line) - 110 - constant
    state = np.linalg.lstsq(a, y, rcond=None)[0]
    miss = float(np.abs(a @ state - y).max())

    def at(k):
        return (float(constant[k]), float(a[k, 0] * state[0]), float(a[k, 1] * state[1]),
                float(a[k, 2:2 + NU] @ state[2:2 + NU]), float(a[k, 2 + NU:] @ state[2 + NU:]))
    return state, miss, at


def lines_in(path):
    text = open(path).read().strip()
    try:
        whole = json.loads(text)
        objects = whole if isinstance(whole, list) else [whole]
    except json.JSONDecodeError:
        objects = [json.loads(row) for row in text.splitlines() if row.strip()]
    return [o["line"] for o in objects if isinstance(o, dict) and len(o.get("line") or []) == 24]


def main():
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    if len(args) != 1:
        sys.exit(__doc__)
    fade = "--before-fade" not in sys.argv
    lines = lines_in(args[0])
    usable = [line for line in lines if min(line) > 20.01]
    print(f"{len(lines)} lines, {len(lines) - len(usable)} skipped at the floor; "
          f"stepped {'with' if fade else 'without'} the trend fade")
    at_two_hours = []
    for i, line in enumerate(usable):
        state, miss, at = split(line, fade)
        print(f"\nline {i + 1}: smoothed {state[0] + 110:.1f}, trend {state[1] * 5:+.2f} per 5 min, "
              f"insulin stages {np.round(state[2:2 + NU], 3).tolist()}, carb stages {np.round(state[2 + NU:], 3).tolist()}"
              f" (largest point not reproduced: {miss:.1e})")
        for k in (5, 11, 17, 23):
            parts = at(k)
            print(f"  {5 * (k + 1):3d} min: {line[k]:6.1f} = 110 " + " ".join(f"{v:+.1f} {name}," for name, v in zip(TERMS, parts)).rstrip(","))
        at_two_hours.append(at(23))
    if len(at_two_hours) > 1:
        print("\nmedian at 120 minutes: " + ", ".join(
            f"{name} {statistics.median(p[j] for p in at_two_hours):+.1f}" for j, name in enumerate(TERMS)))


if __name__ == "__main__":
    main()
