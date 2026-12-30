---
title: Suggestions
nav_order: 5
---

# Suggestions

At each reading Harmonic works out three things from its [forecast]({{ site.baseurl }}{% link forecast.md %}): carbs on board, whether carbs are needed, and a bolus to suggest. None of them can dose. Only a tap on Deliver sends insulin.

## The bolus rule

Take the lowest point $$L$$ of the forecast from 5 to 120 minutes ahead.

1. **Insulin still needed** is the gap from $$L$$ to target at the pump's correction factor, less the bolus insulin still acting:

   $$ \text{needed} = \frac{L - \text{target}}{\text{CF}} - \text{acting} $$

2. Cap it at Max on board less the pump's own insulin on board.
3. Halve it.
4. Cap it at Largest, a number of minutes of basal (30 until changed).
5. Round down to 0.05 U. Under 0.05 U, nothing is suggested.

Steps 2 to 5 follow OpenAPS oref0's microbolus sizing. Halving means each suggestion covers half of what is missing, and the next reading looks again.

**A worked example**, from the picture below. Lowest is 179, target 110, the correction factor 36, and 1.41 U of bolus insulin is still acting:

$$ \frac{179 - 110}{36} - 1.41 = 0.52\ \text{U still needed} $$

The app works with unrounded figures, so the numbers as printed give 0.51. Half of 0.52 is 0.26 U, which rounds down to 0.25 U.

<div class="screens" markdown="0">
{% include screen.html file="RealMomentPictureTests/now_suggested.png" alt="A suggested bolus" %}
{% include screen.html file="RealMomentPictureTests/page_suggested.png" alt="The figures behind it" %}
</div>

### When nothing is suggested

The first of these that holds stops the suggestion:

- The newest reading is a sensor error, more than 12 minutes old, or the pump rejected it.
- Glucose has not changed at all, or jumped by more than 20% in a reading.
- Carbs are needed at this reading.
- Glucose is at or under the low threshold, or the forecast's lowest point is under it.
- The pump's insulin on board is over Max on board.
- A bolus was given in the last 3 minutes.
- The amount comes to less than 0.05 U.

The low threshold is $$\text{target} - 0.5 \times (\text{target} - 40)$$: 75 mg/dL for a target of 110.

Nothing is worked out at all while the pump is not connected, a bolus is running or unanswered, or the forecast is still warming up. While a [tuning test]({{ site.baseurl }}{% link tuning.md %}#the-tests) runs, insulin is stopped on the pump, or Control-IQ's Exercise is on, no bolus is suggested, but Carbs needed still is. The same goes for a reading at which the pump did not say whether insulin is stopped or Exercise is on. Control-IQ setting basal to zero does not count as stopped.

### After a pre-bolus

For up to 30 minutes after a pre-bolus, suggestions aim at that pre-bolus's target, 80 mg/dL unless you changed it, in place of your usual one when that is higher. The low threshold stays that of your usual target. Carbs needed is silent, though a reading that asks for carbs still stops the bolus. It all goes back to the usual when you finish the pre-bolus or end it with its X. Finish takes off what these suggestions gave below your usual target, as it does for the pre-bolus.

## The insulin curve

"Bolus insulin still acting" counts every bolus, Control-IQ's automatic corrections and delivered suggestions included, on the curve the pump's own controller uses. Tandem does not publish that curve. This one was fitted from the pump's records.

<img class="wide" src="{{ '/assets/insulin-curve.svg' | relative_url }}" alt="The share of a bolus still to act, falling from 99% at the start to zero at 225 minutes">

| Minutes since the bolus | 0 | 15 | 30 | 45 | 60 | 90 | 120 | 150 | 180 | 225 |
|---|---|---|---|---|---|---|---|---|---|---|
| Share still to act | 99% | 92% | 78% | 62% | 48% | 27% | 14% | 7% | 3% | 0 |

This is a different figure from the On board that Home shows. The pump's On board also counts basal above or below the profile, on a slower curve. Tap On board to see its bolus and its basal apart, both on that slower curve. The bolus there is larger than the bolus insulin still acting here. Counting boluses in full on the faster curve means a suggestion just delivered is taken off the next one at once, so repeated suggestions cannot stack.

## Carbs needed

Carbs are asked for when the forecast goes under the low threshold within 45 minutes. The grams are what lifts the forecast's lowest point back to the threshold:

$$ \text{grams} = (\text{threshold} - L) \times \frac{\text{carb ratio}}{\text{CF}} $$

Insulin already given, basal the pump has cut and carbs entered with a bolus are in the line already, so none is counted twice.

<div class="screens" markdown="0">
{% include screen.html file="RealMomentPictureTests/now_carbsNeeded.png" alt="Carbs needed" %}
{% include screen.html file="RealMomentPictureTests/page_carbsNeeded.png" alt="The figures behind it" %}
</div>

Replayed over five and a half months of history with 163 lows in it, carbs were asked for in the hour before 147 of them, and at least 15 minutes before 138. That came to about five alerts a day, and about one in four was followed by a reading under 70 within two hours.

## Carbs on board

Between two readings, the bolus insulin that acted, times the correction factor, is the fall to expect. Glucose that came in above that fall is carbs absorbing:

$$ \text{absorbed} = \frac{\max(0,\ \Delta\text{glucose} + \text{acted} \times \text{CF})}{\text{CF}} \times \text{carb ratio} $$

The rise is averaged over the last 15 minutes. Absorbed grams come off the oldest entry first.

Carbs digest whether or not glucose rises, so a digestion curve also runs every entry down by the clock. What is left of an entry $$t$$ minutes after it was eaten is never more than this share of it:

$$ \left(1 + \frac{t}{30}\right) e^{-t/30} $$

| Minutes since it was eaten | 0 | 30 | 50 | 60 | 90 | 120 | 180 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| The most that is left | 100% | 74% | 50% | 41% | 20% | 9% | 2% |

A rise can use an entry up sooner. What the curve takes off is gone, and comes off no other entry. A large, slow meal can still be digesting when this reads zero.

## On the Bolus panel

The compare step shows Harmonic's figure beside the pump's calculator: the carbs you entered over the carb ratio, plus a correction. The correction is step 1 of the rule above, with two changes: the target is the one the pump's calculator used, and only the insulin that earlier carbs do not need comes off.

$$ \text{correction} = \frac{L - \text{target}}{\text{CF}} - \max\left(0,\ \text{acting} - \frac{\text{carbs on board}}{\text{carb ratio}}\right) $$

So a snack soon after a meal is not covered by the meal's own insulin. The correction can go below zero, when more comes off than the forecast calls for. Both columns show how the dose adds up: carbs plus correction. A Finish also takes its pre-bolus, and what suggestions gave below target since, off the pump's side; Harmonic's correction always takes off all of the pre-bolus that is still acting, whatever other carbs are on board. It is there to compare. The dose is the one you type.

## How the rule did on real history

Replayed open loop over 51 days, the rule suggested at 31% of readings. Of 59 corrections entered by hand on the pump, 61% had a suggestion in the 30 minutes before. The full tables, and the alternatives that lost, are in [ADR 177](https://github.com/harmonichq/harmonic-diabetes/blob/main/docs/adr/adr-177-forecast-suggestions.md).
