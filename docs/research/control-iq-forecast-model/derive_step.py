"""Derives the five-minute step behind model.py's line to two hours and writes it into constants.json as "step".

Run it again whenever fitting/spike_live.py has rewritten constants.json:
  uv run --with numpy --with scipy python derive_step.py

The state is [smoothed glucose less 110, trend, 4 insulin stages, 3 carb stages, 1]. With no insulin or
carbs to come, one step rule on it gives the 15-minute weights in three steps and the 30-minute weights in
six. "step" holds its glucose row and its trend row; its stage rows are the cascades the model already runs.
"""
import json
import math
import os

import numpy as np
from scipy.linalg import fractional_matrix_power

PATH = os.path.join(os.path.dirname(os.path.abspath(__file__)), "constants.json")
C = json.load(open(PATH))
P, NU, NC = C["p"], C["insulin_stages"], C["carb_stages"]
F, K = np.array(C["rows"]["F"]), np.array(C["rows"]["K"])
F[-1] -= 110  # measured from 110, as the state is
K[-1] -= 110


def cascade(rates):
    """One step of the stages with nothing new going in, as a matrix."""
    poles = [math.exp(-5 * math.exp(x)) for x in rates]
    m = np.zeros((len(poles), len(poles)))
    x = np.zeros(len(poles))
    for j, pole in enumerate(poles):
        x = (1 - pole) * x
        x[j] += pole
        m[j] = x
    return m


n = 2 + NU + NC + 1
stages = np.zeros((n - 2, n))
stages[:NU, 2:2 + NU] = cascade(P[:NU])
stages[NU:NU + NC, 2 + NU:2 + NU + NC] = cascade(P[NU:NU + NC])
stages[-1, -1] = 1

# The 15-minute step: its glucose row is K and its stage rows are the cascades three times over. Its trend
# row is the one that makes the step taken twice give F.
stages3 = np.zeros((n - 2, n))
stages3[:, 2:] = np.linalg.matrix_power(stages[:, 2:], 3)
trend3 = (F - K[0] * K - K[2:] @ stages3) / K[1]
step = fractional_matrix_power(np.vstack([K, trend3, stages3]), 1 / 3)

assert np.abs(np.imag(step)).max() < 1e-12
step = np.real(step)
assert np.abs(step[2:] - stages).max() < 1e-12
step[2:] = stages
assert np.abs(np.linalg.matrix_power(step, 3)[0] - K).max() < 1e-9
assert np.abs(np.linalg.matrix_power(step, 6)[0] - F).max() < 1e-9

C["step"] = [[float(x) for x in row] for row in step[:2]]
json.dump(C, open(PATH, "w"), indent=1)
