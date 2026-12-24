"""Writes what Python itself makes of many made-up numbers, awkward ones among them, for PythonTest.kt to
hold Kotlin's copy of it to.

    python3.14 -m python_arithmetic <out.json.gz> [how many times over]

It must be the version in the app, 3.14: `sum` and `stdev` have other last digits in an older one. A float
is written as its 64 bits, so none is changed on the way.
"""

import gzip
import json
import math
import random
import statistics
import struct
import sys


def bits(x):
    return struct.pack(">d", x).hex()


def near(x):
    """A float and the two beside it."""
    return [math.nextafter(x, -math.inf), x, math.nextafter(x, math.inf)]


def any_float(rng):
    """Any float there is, but for infinities and NaN."""
    while True:
        x = struct.unpack(">d", rng.randbytes(8))[0]
        if math.isfinite(x):
            return x


def like_the_engines(rng):
    """A number of the kinds the engine works with: doses, glucose, rates, minutes and what comes of dividing them."""
    return rng.choice((
        lambda: float(rng.randint(40, 400)), lambda: rng.randint(0, 3000) / 100, lambda: rng.randint(0, 9999) / 1000,
        lambda: rng.randint(1, 300) / rng.randint(1, 300), lambda: rng.gauss(0, 1), lambda: rng.uniform(-300, 300),
        lambda: rng.expovariate(1) * 1e-6, lambda: 0.0))()


def rounds(rng, times):
    cases = [(x, d) for x in (0.0, -0.0, 2.675, -2.675, 1.005, 0.15, 0.25, 0.35, 1e22, 1e15 + 0.5, 5e-324, 1.7976931348623157e308) for d in range(7)]
    for _ in range(400 * times):
        digits = rng.choice((0, 1, 2, 3, 4, 6))
        # A true half where the bits can hold one, a half in name only where not, and the floats beside each.
        half = (rng.randint(-20000, 20000) + 0.5) / 10 ** digits
        cases += [(x, digits) for x in near(half)]
        cases += [(rng.randint(-4000, 4000) / 16, digits), (like_the_engines(rng), digits), (any_float(rng), digits)]
    return ([[bits(x), d, bits(round(x, d))] for x, d in cases],
            [[bits(x), round(x)] for x, _ in cases if abs(x) < 2 ** 53],
            [[bits(x), d, f"{x:.{d}f}"] for x, d in cases if abs(x) < 1e25])


def lists(rng, times):
    """Lists of floats, of one and more."""
    out = [[0.1] * 10, [1e16, 1.0, -1e16], [1.0, 1e100, 1.0, -1e100], [-0.0], [-0.0, -0.0], [0.1], [5.0, 5.0], [0.1, 0.2, 0.3],
           [1e16, 1.0, 1e-16], [1.0, 2 ** -53, 2 ** -106], [1e308, 1e308 / 4, -1e308], [5e-324, 5e-324], [100.0, 100.0, 100.0, 100.00000000000001]]
    for _ in range(120 * times):
        n = rng.choice((1, 2, 3, 4, 5, 8, 13, 30, 61))
        out.append([like_the_engines(rng) for _ in range(n)])
        out.append([float(rng.randint(40, 400)) for _ in range(n)])
        wide = [rng.uniform(-1, 1) * 2.0 ** rng.randint(-60, 60) for _ in range(n)]
        out.append(wide + [-x for x in wide[: n // 2]])
    return out


def figures(xs):
    """What the engine makes of a list: null where it needs two."""
    return {"xs": [bits(x) for x in xs], "sum": bits(sum(xs)), "fsum": bits(math.fsum(xs)), "fmean": bits(statistics.fmean(xs)),
            "mean": bits(statistics.mean(xs)), "median": bits(statistics.median(xs)),
            "stdev": bits(statistics.stdev(xs)) if len(xs) > 1 else None,
            "quarters": [bits(q) for q in statistics.quantiles(xs, n=4, method="inclusive")],
            "hundredths": [bits(q) for q in statistics.quantiles(xs, n=100, method="inclusive")[::12]]}


def draws(rng, times):
    """The engine's seeds and a few more, each with enough draws to turn the generator over."""
    out = []
    for seed in (12345, 387, 0, 1, 2 ** 31 - 1, *(rng.randrange(2 ** 31) for _ in range(3 * times))):
        python, asked = random.Random(seed), []
        for _ in range(400):
            n = rng.choice((1, 2, 3, 5, 14, 30, 31, 32, 33, 48, 90, 100, 1000, 2 ** 20 + 1, 2 ** 30, 2 ** 31 - 1))
            asked.append([n, python.randrange(n)])
            if len(asked) % 4 == 0:
                asked.append([-n, python.choices(range(n), k=3)])  # below zero: drawn three at a time
        out.append({"seed": seed, "draws": asked})
    return out


def floats_as_text(rng, times):
    xs = [0.0, -0.0, 5e-324, 1.7976931348623157e308, 0.1, 1 / 3, 1e16, 123456789012345680.0]
    xs += [y for p in range(-30, 25) for y in near(10.0 ** p)]
    # The nearest digits to a power of two can read back as the float below it.
    xs += [2.0 ** p for p in range(-1074, 1024, 1 if times > 1 else 5)] + [2.0 ** p for p in range(-80, 80)]
    for _ in range(300 * times):
        xs += [any_float(rng), like_the_engines(rng), round(like_the_engines(rng), 4), sum(like_the_engines(rng) for _ in range(3))]
    return [[bits(x), repr(x)] for x in xs]


def documents():
    """Fingerprinted values as the engine has them, each with its two texts. A float there is ``{"float": bits}``."""
    values = [
        None, True, 10, 10.0, -3, 2 ** 40, 0.1 + 0.2, 1e-7, 1e16, "", [], {}, [[], {}],
        {"b": 1, "a": 2.50, "C": None, "a_b": [True, False], "ab": {"z": 1e-05, "y": -0.0}},
        {"action": {"rows": [{"start_min": 360, "current": 0.8, "recommended": 0.85}]}, "baseline": "12–2 AM", "items": []},
        'A "quoted" \\ word, a tab\t, a line\n, \x00\x1f\x7f, é, –, 🙂 and /',
    ]

    def marked(v):
        if isinstance(v, float):
            return {"float": bits(v)}
        if isinstance(v, dict):
            return {k: marked(x) for k, x in v.items()}
        return [marked(x) for x in v] if isinstance(v, list) else v
    return [[marked(v), json.dumps(v, sort_keys=True), json.dumps(v, sort_keys=True, separators=(",", ":"))] for v in values]


def write(out, times):
    rng = random.Random(230)
    to_digits, to_whole, fixed = rounds(rng, times)
    cases = {"python": sys.version.split()[0], "round": to_digits, "whole": to_whole, "fixed": fixed, "lists": [figures(xs) for xs in lists(rng, times)],
             "draws": draws(rng, times), "repr": floats_as_text(rng, times), "json": documents()}
    with open(out, "wb") as f:
        f.write(gzip.compress(json.dumps(cases, separators=(",", ":")).encode(), mtime=0))


if __name__ == "__main__":
    if sys.version_info[:2] != (3, 14):
        sys.exit("run it with Python 3.14, the version in the app")
    write(sys.argv[1], int(sys.argv[2]) if len(sys.argv) > 2 else 1)
