# ADR 177 — Suggested boluses are worked out from Harmonic's own forecast

2026-12-21. Issue #177.

## Context

A suggested bolus is worked out today by oref0, from oref0's own forecast. On Connor's history that forecast runs 13 to 39 mg/dL low from 30 minutes to two hours ahead. The app now calculates the pump's own forecast ([ADR 175](adr-175-pump-forecast-model.md)), and one step rule carries it on to two hours (`docs/research/control-iq-forecast-model`, "The line to two hours").

What the suggestion is for, in Connor's terms: it does what he would already do. It offers the correction he would otherwise give himself.

This record states the rule. The code that applies it, its switch, the record of each suggestion and the screens are a later change. The change that carries this record adds the line and changes nothing that suggests, shows or delivers.

## Decision

Harmonic's forecast replaces oref0's as what a suggested bolus is worked out from. oref0's sizing steps and its other refusals stay. Only Connor's Deliver sends insulin.

### When a suggestion is worked out

Only at a reading where all of these hold:

1. oref0 gave an answer for the reading, with no error.
2. oref0 reached its microbolus decision and did not refuse one, other than by the two checks replaced below.
3. Glucose is above the low threshold.
4. The lowest point of Harmonic's line, from 5 to 120 minutes, is at or above the low threshold.
5. The forecast is present and its model is warmed up, insulin on board is known, and the correction factor is a number above zero.
6. More than 3 minutes have passed since the newest bolus given to oref0.

The low threshold is oref0's own: `target − 0.5 × (target − 40)`, with the target oref0 was given for that reading (`determine-basal.js` line 329).

"Target" is also oref0's `min_bg`, the value that line uses. Harmonic gives oref0 one target for both ends of its range (`advise.js` lines 54 to 56) and holds its sensitivity adjustment at 1 (line 104), so oref0 never moves one from the other.

Check 4 needs the lowest point to be **at or above** the low threshold. A value that is not a number fails it.

**Two of oref0's checks are replaced by the same check on Harmonic's forecast, and nothing else is:**

* **Its low forecast**: `minGuardBG` under the threshold (`determine-basal.js` lines 862 to 865, and the exit at 912 to 920 that reads the same value). Check 4 does this now.
* **Its eventual BG**: no microbolus when that is under target (line 930). It reads the same low-running forecast. Harmonic's rule already offers nothing when its own lowest point is at or under target, because the insulin still needed is then zero or less.

Connor decided on 2026-12-21 that the low check reads Harmonic's forecast: oref0's runs low on his history and silences corrections he then gives by hand. Replacing the eventual-BG check was the coordinator's decision the same day, under his delegation and on the same reasoning.

**The wait after a bolus is Harmonic's own.** oref0 waits until more than 3 minutes have passed since the last bolus before another microbolus (`determine-basal.js` lines 1132 to 1150, the test at line 1143), and says so only in its reason text. Where one of the two replaced checks stops oref0 first, that code never runs. So check 6 applies the same wait itself, from the newest bolus given to oref0. The replay applied it.

**How oref0's refusals are read.** From oref0's own output, with no change to oref0. oref0 counts as having allowed a microbolus only when all of these hold:

1. Its answer has no error.
2. Its answer carries an eventual BG.
3. Its log has no line that begins `SMB disabled`.
4. Its log has no line that begins `maxDelta` and ends `- disabling SMB` (glucose jumped by more than a fifth).

Point 2 is there because oref0 can leave early with no error and no such line. It does so when the sensor is calibrating or noisy, when the reading is older than 12 minutes and when glucose has not changed (lines 174 to 221), and when the running basal does not match its history (lines 380 to 391). Without point 2, a stuck sensor would read as allowed. oref0 first puts an eventual BG in its answer at line 432, after the last of these early exits, and updates it at line 698.

The log line that begins `minGuardBG` is ignored, because check 4 replaces it.

**The test this owes.** The change that builds the rule pins it against the vendored oref0, with one reading for each of these:

| Reading | Outcome |
|---|---|
| A calibrating or noisy sensor | Nothing |
| A reading older than 12 minutes | Nothing |
| A stuck sensor | Nothing |
| A basal that does not match its history | Nothing |
| Each `SMB disabled` line | Nothing |
| The `maxDelta` line | Nothing |
| The `minGuardBG` line | Carries on to Harmonic's own check |
| An eventual BG under target | Carries on to Harmonic's own check |
| A bolus in the last 3 minutes | Nothing |
| Insulin on board at or over Max on board | Nothing |
| Glucose at or under the low threshold | Nothing |

### How much is suggested

1. Insulin still needed = (the lowest point of the line from 5 to 120 minutes, less target) ÷ correction factor, less bolus insulin still acting.
2. Cap that at Max on board less oref0's insulin on board.
3. Halve it.
4. Cap it at Largest (minutes of basal).
5. Round down to 0.05 U. Under 0.05 U, suggest nothing.

Steps 2 to 5 follow oref0 (`determine-basal.js` lines 1058 to 1100). Target, correction factor and basal rate are the values oref0 was given for that reading. Carbs on board is not added.

**Bolus insulin still acting** is every bolus (his, Control-IQ's automatic ones and delivered suggestions), counted in full on the insulin curve the pump's own controller uses, without basal above or below profile. It is not the On board figure Now shows. That one also counts basal against profile, on a slower curve, and is about three and a half times larger at the median.

The curve, as the share of a bolus still to act by minutes since it was given, with straight lines between the points:

| Minutes since given | Share still to act |
|---|---|
| 0 | 0.99 |
| 15 | 0.92 |
| 30 | 0.78 |
| 45 | 0.62 |
| 60 | 0.48 |
| 90 | 0.27 |
| 120 | 0.14 |
| 150 | 0.07 |
| 180 | 0.03 |
| 220 | 0.005 |
| 225 and after | 0 |

The research fitted this curve from the pump's own records. The maker does not publish it.

Why this figure: every delivered suggestion is a bolus and counts in full at once, so repeated suggestions cannot outrun what was just given. The replay below cannot measure that for the choices that take off less.

**The line never converts a gap into units.** The line says where glucose is heading. The correction factor does the converting. The model gives insulin far less effect than the pump's correction factor does, so a dose worked out as "what brings this line to target" would come out far too large. The line must never be used to convert a glucose gap into units of insulin.

**The hours past two** are covered by bolus insulin still acting, counted in full at the correction factor, and by oref0's remaining refusals. The model gives no forecast past 120 minutes.

### Limits kept as they are

* oref0's refusals other than the two replaced above: its sensor checks, its reading-age limit, its basal-history check, its jump cutoff and its low threshold on glucose.
* Largest, Max on board, and every pause in `Suggestions`. The 3-minute wait after a bolus is kept by check 6 above, since nothing outside oref0 held it.

### No shadow period

Connor decided on 2026-12-21 that there is none: these are not automated doses, since each one waits for his Deliver. Each suggestion is recorded with the forecast it read, so it can be scored later.

### What stays oref0's

* Its refusals, other than the two replaced above.
* Its insulin on board, which caps the suggestion against Max on board.
* Its carbs on board.
* Carbs needed.
* The Bolus panel's comparison column.

## Evidence

All figures are aggregates from one person and one pump.

### The forecasts against the readings that followed

Six days, average miss in mg/dL:

| Minutes ahead | Harmonic's line | oref0 insulin-only | oref0 eventual BG | Glucose stays put |
|---|---|---|---|---|
| 30 | 19.3 | 21.7 | 50.3 | 17.6 |
| 60 | 32.4 | 41.4 | 52.1 | 27.8 |
| 90 | 37.2 | 50.0 | 51.8 | 34.2 |
| 120 | 42.8 | 51.0 | 49.0 | 38.6 |

oref0 runs 13 to 39 low at every one of these; Harmonic's line stays within 10 either way. In quiet stretches oref0 is slightly closer at 120 minutes. "Glucose stays put" misses by less than either forecast. The readings that followed include what the pump and Connor did next.

### The rule replayed

51 days, open loop. Read the tables with these caveats:

* Open loop: no suggestion in the replay changes the glucose that follows, so it cannot show several suggestions taken in a row.
* The store it ran on has no rejected readings, so it says nothing about suggestions around one.
* The window of the line (5 to 120 minutes) was chosen on the first half of the days and scored on the second.
* What is taken off the gap, and the low check, were compared on the second half itself, and on corrections from the whole span. No later days have scored that choice.
* 59 corrections is a small sample.

"Room" is the share of suggestions where the lowest glucose of the next three hours stayed at or above target even after the dose, counted at the full correction factor. "Would go under 70" is counted the same way.

**The rule as decided**, second half. The last column is the share of Connor's 59 carb-free corrections entered on the pump, over all 51 days, that had an offer in the 30 minutes before:

| | Readings with a suggestion | Units a day if all taken | Room | Would go under 70 | Offered before his own correction |
|---|---|---|---|---|---|
| oref0 as it runs today | 29.7% | 19.8 | 43% | 10.9% | 66% |
| The rule with oref0's low check | 29.9% | 20.7 | 47% | 8.4% | 56% |
| **The rule with the low check on Harmonic's line (decided)** | 30.9% | 21.2 | 47% | 8.5% | 61% |

The replay already required oref0 to have reached its decision, so requiring an eventual BG in its answer leaves these figures unchanged. With oref0's eventual-BG check kept instead of replaced, the rule suggests on 27.5% of readings against 30.9%, and 8.8% would go under 70 against 8.5%.

**The window**, with oref0's low check and all of oref0's insulin on board taken off (the first draft of the rule):

| | Readings with a suggestion | Room | Would go under 70 |
|---|---|---|---|
| First half: oref0 | 30.8% | 48% | 7.4% |
| First half: lowest 5 to 120 minutes | 16.2% | 53% | 6.4% |
| First half: lowest 30 to 120 minutes | 19.5% | 48% | 7.7% |
| First half: lowest 75 to 120 minutes | 23.0% | 42% | 9.1% |
| Second half: oref0 | 29.7% | 43% | 10.9% |
| Second half: lowest 5 to 120 minutes | 15.1% | 53% | 8.5% |

**What is taken off the gap**, with oref0's low check and its other refusals kept, though not its eventual-BG check, second half (the last column again over all 51 days):

| Taken off the gap | Readings with a suggestion | Units a day if all taken | Room | Would go under 70 | Offered before his own correction |
|---|---|---|---|---|---|
| oref0 as it runs today | 29.7% | 19.8 | 43% | 10.9% | 66% |
| All of oref0's insulin on board | 15.1% | 7.8 | 53% | 8.5% | 36% |
| Half of it | 26.0% | 15.9 | 53% | 8.1% | 58% |
| A quarter of it | 32.6% | 22.1 | 51% | 8.7% | 76% |
| None | 38.5% | 28.7 | 48% | 9.5% | 81% |
| The pump's displayed On board, rebuilt | 13.8% | 7.3 | 54% | 8.0% | 29% |
| **Bolus insulin still acting, in full (chosen)** | 29.9% | 20.7 | 47% | 8.4% | 56% |

### What the history cannot say

Insulin's effect cannot be measured from Connor's history. Over carb-free stretches a unit appears to do a small part of what the correction factor says, and that figure is confounded. The rule does not need it.

## Costs and limits

* **Known miss.** The rule offers a dose before 61% of the corrections Connor then gives himself, against oref0's 66%. With oref0's low check it was 56%, and the 26 corrections with no offer first broke down as: 16 where oref0's low forecast stopped it, 5 where bolus insulin still acting covered the gap, 3 with no reading, and 2 in the model's warm-up. Moving the low check to Harmonic's line recovers part of the 16. The rest is not fixed by issue #177.
* **Size.** Both suggesters offer about a tenth of what he then gave, because Largest caps one suggestion.
* **Past 30 minutes the line is an assumption** with no pump value to check it, and the low check now rests on it. It misses later readings by an average 43 mg/dL at 120 minutes. After a carb entry it is further off than "glucose stays put" (issue #185).
* **A reading the pump has just rejected** reaches the phone about three minutes late, so a suggestion can have read one. There is no new pause for this. When the rejection arrives, the recorded suggestion is marked as having read a rejected reading, and a live suggestion is worked out again at once.
* **A history store that is behind** counts only the last of two boluses given since its last sync, as oref0's suggestions do today. This limit is carried over unchanged.
