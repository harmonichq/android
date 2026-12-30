---
title: The forecast
nav_order: 4
---

# The forecast

Control-IQ makes a 15 minute and a 30 minute glucose forecast every five minutes and writes both to the pump's history. Harmonic has a model fitted to those records. It reproduces the pump's two forecasts the moment a reading arrives, then carries the same rule on to two hours.

It is a fit to one pump's records. It is not Tandem's code.
{: .note }

## What the model keeps

Seven numbers and a pair, updated once per five-minute cycle:

| State | Meaning |
|---|---|
| $$g$$ | Smoothed glucose, as mg/dL above 110 |
| $$d$$ | Its trend, in mg/dL per minute |
| $$u_1 \dots u_4$$ | Four insulin stages, each feeding the next |
| $$c_1 \dots c_3$$ | Three carb stages, each feeding the next |

## One cycle

**Between readings.** For each five minutes since the last reading, glucose moves with its trend and the trend fades:

$$ g \leftarrow a\,g + 5\,d + c_0 \qquad d \leftarrow \delta\,d $$

with $$a = 0.9311$$, $$\delta = 0.9309$$ and $$c_0 = 0.484$$.

**At a reading** $$y$$, the model is pulled toward it by a Kalman filter with gains $$k_0$$ and $$k_1$$:

$$ e = (y - 110) - g \qquad g \leftarrow g + k_0\,e \qquad d \leftarrow d + k_1\,e $$

The gains come from the filter's covariance, which grows over missed readings, so a reading after a gap moves the model further. When the pump rejects a reading, the last accepted value is fed again with the filter's steady gains, 0.650 and 0.069.

**Insulin and carbs.** Each cycle takes the insulin delivered above or below the profile's basal, boluses included, and the carbs entered with a bolus. Each runs through a chain of first-order stages:

$$ x_j \leftarrow p_j\,x_j + (1 - p_j)\,x_{j-1} $$

where $$x_0$$ is the cycle's input. The fitted time constants:

| Chain | Stage time constants |
|---|---|
| Insulin | 70, 50, 13.5 and 13.5 minutes |
| Carbs | 10, 30 and 135 minutes |

**The two forecasts** are weighted sums of the state, floored at 20 mg/dL:

$$ F_{30} = \max\bigl(20,\; w_{30} \cdot [\,g,\; d,\; u_1..u_4,\; c_1..c_3,\; 1\,]\bigr) $$

and likewise $$F_{15}$$ with its own weights. All fitted values are in [`constants.json`](https://github.com/harmonichq/harmonic-diabetes/blob/main/docs/research/control-iq-forecast-model/constants.json), and [`model.py`](https://github.com/harmonichq/harmonic-diabetes/blob/main/docs/research/control-iq-forecast-model/model.py) is the whole model in 100 lines of plain Python.

## How close it is to the pump

Fitted on four days of history and scored on the 623 cycles of the next two:

| | Typical gap from the pump's value | Nine in ten within | Worst |
|---|---|---|---|
| 30 minute forecast | 0.12 mg/dL | 0.85 | 3.7 |
| 15 minute forecast | 0.09 mg/dL | 0.55 | 1.9 |

The app keeps checking: each forecast it calculates is stored beside the pump's own value for the same cycle once that arrives. A gap that grows means the pump changed and the model needs refitting.

## The line to two hours

Exactly one five-minute step rule gives back both fitted forecasts: three steps make the 15 minute forecast and six make the 30 minute one. That rule is derived from the fitted values with nothing fitted again. The line is the rule applied 24 times, with no insulin or carbs to come and basal at the profile rate.

Past 30 minutes each step's trend is multiplied by $$\delta$$. Without that fade, one reading a few mg/dL above the last sent the line up 40 to 60 mg/dL by two hours while glucose stayed level.

<div class="screens" markdown="0">
{% include screen.html file="RealMomentPictureTests/now_suggested.png" alt="The forecast on Home's chart" caption="Blue: the pump's own forecast. Dashed: Harmonic's, to two hours." %}
{% include screen.html file="RealMomentPictureTests/now_noBolus.png" alt="The forecast easing down" caption="Insulin acting pulls the line down." %}
</div>

### How close the line is to what happened

Scored against the readings that followed, over 51 days and 12,945 cycles:

| Minutes ahead | Average miss | "Glucose stays put" |
|---|---|---|
| 30 | 18 mg/dL | 18 |
| 45 | 26 mg/dL | 25 |
| 60 | 31 mg/dL | 29 |
| 90 | 38 mg/dL | 36 |
| 120 | 39 mg/dL | 41 |

The line runs low on average: by 6 mg/dL at 60 minutes and 13 at 120. The readings that followed include every bolus, snack and Control-IQ adjustment made after the forecast, which no forecast of this kind can see.

## Limits

- Up to 30 minutes the line is what the pump expects. Past 30 it is an assumption, since the pump records nothing there to check against.
- The model needs about seven and a half hours of history before its forecasts count. After a gap of more than three hours in the readings it starts again, and nothing is suggested until it has warmed up.
- It is least close in the three cycles after the pump rejects a reading.
- No Exercise session and no firmware update is in the data it was fitted on.
- The line is never used to turn a glucose gap into units. The model gives a unit of insulin far less effect than a correction factor does, so the [bolus rule]({{ site.baseurl }}{% link suggestions.md %}) reads the line for where glucose is heading and uses the pump's correction factor for the dose.

The research behind the model, with every script that fitted it, is in [`docs/research/control-iq-forecast-model`](https://github.com/harmonichq/harmonic-diabetes/tree/main/docs/research/control-iq-forecast-model).
