"""The fitted model of the pump's 15-minute and 30-minute forecasts, in plain Python with no dependencies.

This is the reference for the port. It reproduces fc_kf.runk and the output rows of fc_final_eval.py.

One cycle is one run of the pump's controller (about every five minutes). For each cycle give:
  tokens  readings the pump recorded since the last cycle, one per sensor minute, in sensor-time order:
          ("v", mg/dL, steps) for an accepted reading, ("i", last accepted mg/dL, steps) for a rejected one.
          steps = sensor five-minute steps since the reading before it (at least 1, at most 60).
  insulin units delivered since the last cycle minus the profile's units over the same time
          (basal above or below profile, plus every bolus that completed in the cycle).
  carbs   grams on the request of each bolus that completed in the cycle, times delivered/requested units.
"""
import json
import math
import os

_C = json.load(open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "constants.json")))
P, ROWS, STEP = _C["p"], _C["rows"], _C["step"]
NU, NC = _C["insulin_stages"], _C["carb_stages"]
A, D_, Q0, Q1, Q2, C0 = P[NU + NC:NU + NC + 6]
B = 5.0
_L0, _L2 = math.exp(Q0), math.exp(Q2)
Q00, Q01, Q11 = _L0 * _L0, _L0 * Q1, Q1 * Q1 + _L2 * _L2
INS_POLES = [math.exp(-5 * math.exp(x)) for x in P[:NU]]
CARB_POLES = [math.exp(-5 * math.exp(x)) for x in P[NU:NU + NC]]


def _pred(p):
    a0, a1, a2 = p
    t0 = A * a0 + B * a1
    t1 = A * a1 + B * a2
    return A * t0 + B * t1 + Q00, D_ * t1 + Q01, D_ * D_ * a2 + Q11


def _upd(p):
    s = p[0] + 1
    k0, k1 = p[0] / s, p[1] / s
    return (p[0] * (1 - k0), p[1] * (1 - k0), p[2] - k1 * p[1]), k0, k1


def _steady():
    p = (1.0, 0.0, 0.1)
    for _ in range(150):
        p, al, be = _upd(_pred(p))
    return p, al, be


PSS, ALPHA, BETA = _steady()


def _cascade(stages, poles, x):
    for j, pole in enumerate(poles):
        x = stages[j] = pole * stages[j] + (1 - pole) * x


def _weigh(weights, g, d, ins, carb):
    return sum(w * v for w, v in zip(weights, [g, d] + ins + carb + [1.0]))


class Model:
    def __init__(self):
        self.g = None          # smoothed glucose minus 110
        self.d = 0.0           # its trend per minute
        self.p = PSS
        self.ins = [0.0] * NU  # insulin stages, each feeding the next
        self.carb = [0.0] * NC

    def cycle(self, tokens, insulin, carbs):
        """Advance one cycle. Returns (smoothed glucose, trend, 30-minute forecast, 15-minute forecast)."""
        if self.g is None:
            self.g = tokens[0][1] - 110.0 if tokens else 0.0
        for kind, y, steps in tokens:
            for _ in range(steps):
                self.g, self.d = A * self.g + B * self.d + C0, D_ * self.d
                self.p = _pred(self.p)
            e = y - 110 - self.g
            if kind == "v":
                _, k0, k1 = _upd(self.p)
                self.p = PSS
                self.g += k0 * e
                self.d += k1 * e
            else:
                self.g += ALPHA * e
                self.d += BETA * e
        _cascade(self.ins, INS_POLES, insulin)
        _cascade(self.carb, CARB_POLES, carbs / 10.0)
        f = max(20.0, _weigh(ROWS["F"], self.g, self.d, self.ins, self.carb))
        k = max(20.0, _weigh(ROWS["K"], self.g, self.d, self.ins, self.carb))
        return self.g + 110, self.d, f, k

    def ahead(self):
        """The 24 forecasts from 5 to 120 minutes after the last cycle, with no insulin or carbs to come.
        Past the 30-minute point the trend fades as it does between readings."""
        g, d, ins, carb, line = self.g, self.d, list(self.ins), list(self.carb), []
        for step in range(24):
            g, d = _weigh(STEP[0], g, d, ins, carb), _weigh(STEP[1], g, d, ins, carb)
            if step >= 6:
                d *= D_
            _cascade(ins, INS_POLES, 0.0)
            _cascade(carb, CARB_POLES, 0.0)
            line.append(max(20.0, g + 110))
        return line
