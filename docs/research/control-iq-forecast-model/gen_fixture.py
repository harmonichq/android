"""Writes fixture.json: made-up cycles and what model.py gives for each. No real reading, dose or time is in it."""
import json
import random
import model

rnd = random.Random(175)
m = model.Model()
bg, last, out = 140.0, 140, []
for i in range(400):
    bg = min(380.0, max(45.0, bg + rnd.gauss(0, 6) + (120 - bg) * 0.02))
    roll, tokens = rnd.random(), []
    if roll < 0.06:
        pass                                   # no reading this cycle
    elif roll < 0.10:
        tokens.append(["i", last, 1])          # rejected: the last accepted value again
    elif roll < 0.14:
        last = round(bg)
        tokens.append(["v", last, rnd.randint(2, 6)])   # first reading after a gap
    elif roll < 0.17:
        tokens.append(["v", round(bg - 3), 1])          # two readings recorded before one cycle
        last = round(bg)
        tokens.append(["v", last, 1])
    else:
        last = round(bg)
        tokens.append(["v", last, 1])
    insulin = round(rnd.uniform(-0.09, 0.12), 4)
    carbs = 0.0
    if rnd.random() < 0.04:
        insulin = round(insulin + rnd.uniform(0.3, 9.0), 3)
        if rnd.random() < 0.7:
            carbs = round(rnd.uniform(5, 90) * rnd.choice([1, 1, 1, 0.6]), 2)
    g, d, f, k = m.cycle([tuple(t) for t in tokens], insulin, carbs)
    out.append(dict(tokens=tokens, insulin=insulin, carbs=carbs, smoothed=g, trend=d, forecast30=f, forecast15=k,
                    ahead=m.ahead()))
json.dump(out, open("fixture.json", "w"), indent=0)
print(len(out), "cycles; floor hit", sum(c["forecast30"] == 20.0 for c in out), "; kinds", sorted({t[0] for c in out for t in c["tokens"]}))
