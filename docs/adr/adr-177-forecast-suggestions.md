# ADR 177 — Suggested boluses are worked out from Harmonic's own forecast

2026-12-21. Issue #177.

## Context

A suggested bolus is worked out today by oref0, from oref0's own forecast. On Connor's history that forecast runs 13 to 39 mg/dL low from 30 minutes to two hours ahead. The app now calculates the pump's own forecast ([ADR 175](adr-175-pump-forecast-model.md)), and one step rule carries it on to two hours (`docs/research/control-iq-forecast-model`, "The line to two hours").

What the suggestion is for, in Connor's terms: it does what he would already do. It offers the correction he would otherwise give himself.

This record states the rule. `ForecastSuggestion` in `harmonic-suggestions` applies it, and `Suggestions` calls it at each reading for the card on Now and its notification.

## Decision

Harmonic's forecast replaces oref0's as what a suggested bolus is worked out from. oref0's sizing steps and its other refusals stay, ported into Harmonic's code. Only Connor's Deliver sends insulin.

### When a suggestion is worked out

Only at a reading where all of these hold:

1. No carbs are needed at the reading. Insulin and carbs are never offered together. A dismissed Carbs needed still counts: it is still asked for.
2. None of oref0's refusals that Harmonic ports holds ("Which oref0 refusals are ported", below).
3. Glucose is above the low threshold.
4. The lowest point of Harmonic's line, from 5 to 120 minutes, is at or above the low threshold.
5. The forecast is present and its model is warmed up, the pump gave its On board when asked at this reading, and the correction factor is above zero.
6. More than 3 minutes have passed since the newest bolus.
7. The pump said at this reading that insulin is not stopped (#379, [`suggestions.md`](../suggestions.md), "A stopped pump").
8. The pump said at this reading that Control-IQ's Exercise is not on (2026-12-28, #376, [`suggestions.md`](../suggestions.md), "Exercise").

**Check 1 is Harmonic's own answer to the same reading** ("ADR 190", below): carbs are needed when it asks for 1 g or more. It is worked out first, then the rule runs. When it cannot be worked out, whether carbs are needed is not known, and there is no suggestion. Until issue #190 this read oref0's answer.

The low threshold is oref0's own: `target − 0.5 × (target − 40)`, with the target below (`determine-basal.js` line 329).

"Target" is also oref0's `min_bg`, the value that line uses. Harmonic gives oref0 one target for both ends of its range (`advise.js` lines 54 to 56) and holds its sensitivity adjustment at 1 (line 104), so oref0 never moves one from the other.

**Where each value comes from:**

| Value | Source |
|---|---|
| Glucose and its three changes | The phone's readings, by a port of oref0's `glucose-get-last.js` (`GlucoseStatus`) |
| Basal rate, correction factor and target | The pump's profile for the time of day on the phone's clock, with oref0's bounds and rounding (`Scheduled`): the rate to 0.001 U/h, the factor to 0.1, the target from 80 to 200 and whole. A profile whose last segment of the day has no basal gives none, as in oref0 |
| Insulin on board, held against Max on board | The pump's own On board, asked at this reading. One it gave before being asked is not used: Control-IQ may have given insulin since |
| Largest, Max on board | Settings |

Check 4 needs the lowest point to be **at or above** the low threshold. A value that is not a number fails it.

**Two of oref0's checks are replaced by the same check on Harmonic's forecast, and nothing else is:**

* **Its low forecast**: `minGuardBG` under the threshold (`determine-basal.js` lines 862 to 865, and the exit at 912 to 920 that reads the same value). Check 4 does this now.
* **Its eventual BG**: no microbolus when that is under target (line 930). It reads the same low-running forecast. Harmonic's rule already offers nothing when its own lowest point is at or under target, because the insulin still needed is then zero or less.

Connor decided on 2026-12-21 that the low check reads Harmonic's forecast: oref0's runs low on his history and silences corrections he then gives by hand. Replacing the eventual-BG check was the coordinator's decision the same day, under his delegation and on the same reasoning.

**The wait after a bolus is Harmonic's own.** oref0 waits until more than 3 minutes have passed since the last bolus before another microbolus (`determine-basal.js` lines 1132 to 1150, the test at line 1143), and says so only in its reason text. Where one of the two replaced checks stops oref0 first, that code never runs. So check 6 applies the same wait itself, from the newest bolus. The replay applied it.

**Which oref0 refusals are ported.** They are checked in Harmonic's code, in this order, and the first that holds stops the suggestion. oref0's log and reason text are not read. The coordinator decided this on 2026-12-21, in place of reading the refusals from oref0's output, where it can leave early with no error and no log line. Glucose here is the mean of any readings within two and a half minutes of the newest, as in oref0, except where the newest reading itself is named.

| Nothing is suggested when | `determine-basal.js` |
|---|---|
| Glucose, or the newest reading itself, is 10 or under, or 38 (a sensor's error values) | line 174; the newest reading itself is Harmonic's own |
| The sensor's newest reading says HIGH and has no value | Harmonic's own: the last reading with a value is not where glucose is. The sensor's LOW is passed to the rule and to oref0 as 40, which stops at the low threshold below |
| The reading is over 12 minutes old or over 5 minutes ahead, to a tenth of a minute | lines 150 and 187 |
| Glucose has not changed (a stuck sensor) | line 178 |
| Glucose rose by over a fifth, in the largest of oref0's three changes | lines 166 and 870 to 879 |
| The pump rejected the newest reading | Harmonic's own; oref0 is not told |
| Carbs are needed at this reading | Harmonic's own: insulin and carbs are never offered together |
| Glucose is at or under the low threshold | lines 329 and 1076 |
| The lowest point of Harmonic's line is under the low threshold, or not a number | in place of lines 862 and 930 |
| The pump's On board is over Max on board | line 1045, which reads oref0's own |
| The newest bolus is 3 minutes old or less, to a tenth of a minute | lines 1072 and 1143 |
| The amount is under 0.05 U | line 1100 |

Before any of these, there is no answer at all, rather than an answer of none, when working it out fails; when working out whether carbs are needed fails; when the pump's On board, a reading, or the profile's values are missing; when the correction factor is not above zero; or when the model is not warmed up. The two differ for a dismissed Carbs needed: none clears the dismissal and no answer keeps it. A dismissed bolus waits only for the next reading (amended 2026-12-26, #381).

**Not ported**, with the reason for each:

* **Sensor noise and the calibration record** (lines 174 and 189). Harmonic sends oref0 neither.
* **The two exits for a basal that does not match its history** (lines 380 to 391). They check oref0's own temp basal, and Harmonic sets none.
* **`skip_neutral_temps`** (lines 925 to 928), which ends temp basals before the top of the hour. It is off by default, Harmonic never sets it, and Harmonic sets no temp basal.
* **oref0's low forecast and its eventual BG under target**. Replaced, as above.
* **The four `SMB disabled` lines**. Harmonic's settings never draw three of them (lines 61, 64 and 124). The fourth (line 67) is for Bolus Wizard activity, and `advise.js` sends oref0 only `Bolus` and `Temp Basal` records (lines 74 to 80).

**A departure from oref0: a sensor's error value on its own.** Harmonic's rule also checks the newest reading itself for 10 or under, or 38, and stops there. An error value is not a reading. oref0's meal step averages a newest reading under 39 into the reading before it, and `advise.js` runs that step before it works out the glucose oref0 uses, so oref0 misses a lone one. The coordinator decided this on 2026-12-21.

**A reading the pump rejected** gives none when it is the newest. The coordinator decided this on 2026-12-21. The alternative, sizing from the last accepted value, would keep a suggestion alive on a reading the pump would not use. An earlier rejected reading is given to the model as the last accepted value again, marked rejected, as the pump's own records are.

**A departure from oref0: the basal rate just after a segment change.** The rule reads the rate in force now. oref0's meal step leaves the rate of an earlier time in the profile (`determine-basal/cob.js` line 144), so just after a change oref0 still sizes from the segment before, and Largest can differ from oref0's. The rate in force now is the decided behavior.

**A time no segment covers** gives no answer, as does a profile with a value that is not a finite number. oref0 falls back to its last segment for the basal rate. The profile Harmonic gives always starts at midnight on the phone's clock (`PumpProfile.onPhoneClock`), so no reading should meet the first.

**The test this owes.** Each case gives Harmonic's rule the made-up inputs oref0 was given, and holds it to what oref0 answered. "Allowed" means oref0 suggests a microbolus.

| Reading | oref0 | Harmonic's rule |
|---|---|---|
| A sensor writing 38 | Nothing | Nothing: sensor error |
| One 38 after a high reading | Nothing, but at its low forecast, not as a sensor error | Nothing: sensor error |
| 13 minutes old | Nothing | Nothing: reading's age |
| Dated 6 minutes ahead | Nothing | Nothing: reading's age |
| Unchanged glucose | Nothing | Nothing: unchanged |
| A rise over a fifth | Nothing | Nothing: jump |
| Glucose under the low threshold | Nothing | Nothing: glucose low |
| Insulin on board over Max on board | Nothing | Nothing: over Max on board |
| A bolus 2 minutes ago | Nothing | Nothing: just bolused |
| A bolus 3 minutes 2 seconds ago | Nothing | Nothing: just bolused |
| A plain rise | Allowed | An amount |
| oref0's low forecast under the threshold | Nothing | An amount |
| oref0's eventual BG under target | Nothing | An amount |

### What the forecast is worked out from

The model is fed from the same inputs oref0 is given, by a builder of its own, not from the pump's records as `PumpForecastRecord` does.

* One cycle for each reading, and one with no reading for each five minutes missing between two. A gap over three hours starts the model again.
* A cycle's insulin is the boluses given in its five minutes, plus the basal delivered in them less the profile's rate. The profile's rate is the one recorded with the delivery, or the profile's for that time of day.
* A cycle's carbs are those entered with a bolus given in it, times the share of that bolus delivered. Carbs logged on their own are left out: the pump's controller never sees them.

### How much is suggested

1. Insulin still needed = (the lowest point of the line from 5 to 120 minutes, less target) ÷ correction factor, less bolus insulin still acting. After a stop of the pump that he made, basal missed in it is added (#378, [the design record](../design/missed-basal.md)).
2. Cap that at Max on board less the pump's On board, and round it to 0.001 U, a half up, as oref0 does (line 1068).
3. Halve it.
4. Cap it at Largest (minutes of basal).
5. Round down to 0.05 U. Under 0.05 U, suggest nothing.

Steps 2 to 5 follow oref0 (`determine-basal.js` lines 1058 to 1100). Largest is rounded to 0.1 U, a half up, as oref0 rounds it. Carbs on board is not added.

**Bolus insulin still acting** is every bolus (his, Control-IQ's automatic ones and delivered suggestions), counted in full on the insulin curve the pump's own controller uses, without basal above or below profile. It is not the On board figure Now shows. That one also counts basal against profile, on a slower curve, and is about three and a half times larger at the median. A tap on it tells it apart as bolus and basal (#388, #409), and its bolus is on that slower curve too, so it is not this figure either.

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

**The hours past two** are covered by bolus insulin still acting, counted in full at the correction factor, and by the refusals ported from oref0. The model gives no forecast past 120 minutes.

### Limits kept as they are

* The refusals ported from oref0: its sensor checks, its reading-age limit, its jump cutoff and its low threshold on glucose.
* Largest, Max on board, and every pause in `Suggestions`. The 3-minute wait after a bolus is kept by check 6 above, since nothing outside oref0 held it.

### No shadow period

Connor decided on 2026-12-21 that there is none: these are not automated doses, since each one waits for his Deliver. Each suggestion is recorded with the forecast it read, so it can be scored later.

### What stays oref0's

Nothing in the running app. The Bolus panel's comparison column was the last to ask it, until issue #190 ("ADR 190", below).

## Evidence

All figures are aggregates from one person and one pump.

### The forecasts against the readings that followed

Six days, average miss in mg/dL, measured before the trend fade (above):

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
* It held oref0's insulin on board against Max on board. The rule holds the pump's On board, a larger figure, so Max on board stops or cuts a suggestion sooner than these tables show.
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

The replay required oref0 to have reached its decision. Over its 29,894 readings the only early exit was unchanged glucose (about 4%), which is ported; the basal-history exits never fired. With oref0's eventual-BG check kept instead of replaced, the rule suggests on 27.5% of readings against 30.9%, and 8.8% would go under 70 against 8.5%.

**Missing readings.** The replay behind these tables gave the model no cycle for a missing five minutes. Run again with an empty cycle for each, as the rule is built, it gives the same amount on 99.5% of readings in one stretch of the history and 99.7% in an earlier one:

| | Readings with a suggestion | Units a day if all taken |
|---|---|---|
| Later stretch | 31.7% became 32.2% | 22.2 became 22.5 |
| Earlier stretch | 28.9% became 29.1% | 20.3 became 20.4 |

The lowest point moved by more than 5 mg/dL on about 1% of readings, by 180 at the most. The tables keep the figures of the first run.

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

### The trend fades past 30 minutes

2026-12-22. Issue #207.

The line carried one reading's rise or fall on for the whole two hours. A reading 5 mg/dL above the smoothed value moved the two-hour point by 24, so a line could climb 40 to 60 mg/dL from level glucose, show no dip ahead, and leave Lowest at its first point. On the phone's own record, 32 of 51 recorded lines had their lowest point first and 24 ended more than 30 mg/dL above their start. The model's inputs there were right: its 15- and 30-minute points matched the pump's (median 0.08 mg/dL apart), and the suggestion run and the pump-match record, each feeding the model by its own builder, agreed within a typical 0.13 mg/dL per cycle. In the line that prompted this, from a reading of 122, the two-hour point stood 60 mg/dL above target: 35 from the trend, 16 from the model's constant, 9 from insulin and none from carbs (`docs/research/control-iq-forecast-model/split_line.py`).

Past the 30-minute point, each step's trend is now multiplied by the smoothing factor the model already applies to its trend between readings. The 15- and 30-minute points still equal the two pump forecasts. Fading from the first step was not chosen: it would move those two points.

On the 51-day replay, the line before the fade against the line with it:

| | Before | With the fade |
|---|---|---|
| Average miss at two hours | 51 mg/dL | 39 mg/dL |
| Average miss at two hours, level glucose with nothing acting | 19 mg/dL | 17 mg/dL |
| Suggested boluses, share of readings | 32.5% | 30.7% |
| Suggestions followed by a reading under 70 within three hours | 5.1% | 4.7% |
| Carbs needed asked, share of readings | 6.9% | 6.7% |
| Lows with Carbs needed asked in the hour before | 41 of 48 | 41 of 48 |
| Lowest is the line's first point | 32% | 24% |

The median suggestion is 0.30 U in both. The 279 suggestions the fade drops were followed by a reading under 70 within three hours 10.8% of the time, twice the share of suggestions overall. The fade works both ways: a falling trend levels off too, so fewer lines run on down. The cost is a line that runs low on average, by about 13 mg/dL at two hours. A low here is a run of readings under 70 with 30 minutes clear before the next.

A refit of the steps past 30 minutes against the readings that followed was measured and not taken. It missed by less on average (34 mg/dL at two hours) but gave insulin almost no effect, left the climb from level glucose in place, and asked for Carbs needed a third as often.

### What the history cannot say

Insulin's effect cannot be measured from Connor's history. Over carb-free stretches a unit appears to do a small part of what the correction factor says, and that figure is confounded. The rule does not need it.

## Costs and limits

* **Known miss.** The rule offers a dose before 61% of the corrections Connor then gives himself, against oref0's 66%. With oref0's low check it was 56%, and the 26 corrections with no offer first broke down as: 16 where oref0's low forecast stopped it, 5 where bolus insulin still acting covered the gap, 3 with no reading, and 2 in the model's warm-up. Moving the low check to Harmonic's line recovers part of the 16. The rest is not fixed by issue #177.
* **Size.** Both suggesters offer about a tenth of what he then gave, because Largest caps one suggestion.
* **Past 30 minutes the line is an assumption** with no pump value to check it, and the low check now rests on it. It misses later readings by an average 39 mg/dL at 120 minutes on the 51-day replay, and runs about 13 low there. After a carb entry it is further off than "glucose stays put" (issue #185).
* **A reading the pump has just rejected** reaches the phone about three minutes late, so a suggestion can have read one. When the rejection arrives, a live suggestion that read it is recorded as having read a rejected reading, and is worked out again at once, which ends it.
* **A history store that is behind** counts only the last of two boluses given since its last sync, as oref0's suggestions do today. This limit is carried over unchanged.

# ADR 190 — Carbs needed and carbs on board are Harmonic's own

2026-12-22. Issue #190.

## Context

ADR 177 left oref0 two jobs at a reading: Carbs needed, which also decides whether a bolus may be offered, and the carbs on board shown on Now. Both rested on oref0's forecast, which runs low on Connor's history.

## Decision

At each reading Harmonic works out Carbs needed, then the bolus, both from its own forecast. The Bolus panel's comparison column shows Harmonic's own figure too. Nothing asks oref0, and it is removed ("oref0 is removed", below).

### Carbs needed

Rewritten 2026-12-22, issue #214. `CarbsRequired` in `harmonic-suggestions` works Carbs needed from Harmonic's line and nothing else:

1. **Whether to ask:** glucose is under the low threshold now, or the line goes under it within 45 minutes. Low in is 0 or that many minutes.
2. **How many grams:** (low threshold − Lowest) × carb ratio ÷ correction factor, to a whole gram. Lowest is the lowest point of the line from 5 to 120 minutes, the figure the chart marks. Under 1 g asks for nothing.

The low threshold, correction factor and carb ratio are the profile's for the time of day, as the bolus rule reads them.

**Why it was replaced.** Until #214 this was oref0's carbs-required arithmetic on Harmonic's line. Its figure, Heading to, was glucose less On board times the correction factor: every unit acts in full and nothing else happens. On Connor's phone on 2026-12-22 the chart said Lowest 63 while the card said Heading to <40. Connor decided the same day that no arithmetic copied from oref0 belongs here: the pump acts and trims basal, and Harmonic has a forecast of its own.

**What the line already counts, and so is not counted again:** the insulin given, basal above or below the profile, and carbs entered with a bolus. Carbs on board is shown and takes nothing off the grams.

**Carbs he logs on their own are not in the line**, and take nothing off either. Taking all of them off lost 10 of the 101 lows caught from July to October. Taking off only those of the last 15 to 90 minutes caught no more lows and barely cut the asks. Logging carbs already dismisses the card.

**The correction factor turns the gap into grams, never the line**, as the forecast's own rule requires ("The line to two hours", `docs/research/control-iq-forecast-model`).

**The pump's On board is no longer needed for Carbs needed.** Without it the phone still asks for carbs and still offers no bolus.

**Carbs and a bolus are still never offered together.** A reading that asks for carbs has its Lowest under the low threshold, where the bolus rule offers nothing either; the check on carbs asked stays.

**The replay**, 2026-12-22, on Connor's history from 5 July to 22 December: 45,570 readings and 163 lows, open loop. The 45 minutes and what comes off the grams were compared on July to October, and checked on November and December.

| | Old rule, Jul to Oct | New rule, Jul to Oct | Old rule, Nov to Dec | New rule, Nov to Dec |
|---|---|---|---|---|
| Asked, share of readings | 5.1% | 8.4% | 6.1% | 8.9% |
| Runs of asks a day (one alert each) | 3.2 | 5.3 | 3.4 | 5.3 |
| Median grams | 11 | 4 | 12 | 4 |
| Lows asked about in the hour before | 69 of 115 | 101 of 115 | 39 of 48 | 46 of 48 |
| Lows missed | 46 | 14 | 9 | 2 |
| Lows asked about 15 minutes or more before | 61 | 96 | 37 | 42 |
| Runs followed by a reading under 70 within two hours | 30% | 25% | 35% | 30% |

* A low is a run of readings under 70 with 30 minutes clear before the next.
* **The old rule's figures rest on a stand-in.** The store holds the pump's On board for about one reading in 20. The rest used a curve fitted to those, a typical 0.4 U off. The new rule needs no On board, so its figures do not.
* **Were the grams enough?** In the lows the new rule caught, its largest ask in the hour before covered the actual drop under 70, at the correction factor and carb ratio, 93% of the time from July to October and every time after. The old rule's covered it 93% and 97%, with a median largest ask of 17 g and 12 g against 7 g. Carbs he ate meanwhile are in what followed, so this says the grams are the right order of size, no more.
* **Asking later was close.** With the low within 30 minutes instead of 45, it caught 100 and 46 lows with 4.1 runs a day. It gave 15 minutes' notice of 8 fewer of the 163 lows. 45 was kept for the notice.

`score_rules.py` in the research folder prints these from two replays by `ForecastReplayTest`.

**There is no Carbs needed when it cannot be worked out:** a value is missing, or the forecast is not warmed up, which lasts about 7.5 hours after a gap of over three hours in the readings. No bolus is offered then either. No answer keeps a dismissal; an answer of none clears it.

**A reading that does not say where glucose is asks for no carbs**, as for the bolus: a sensor's error value, a reading too old or too far ahead, and unchanged glucose. A newest reading with no value, and a lone 38 or a value of 10 or under, count here too, as they do for the bolus. That is an answer of none.

### Carbs on board

`CarbsOnBoard` uses the method issue #185 settled on. Each reading takes the rise in glucose that bolus insulin does not explain as carbs absorbed, at the correction factor over the carb ratio of that time of day, the oldest carbs first. Only bolus insulin counts. Since 2026-12-24 a digestion curve also runs every entry down by the clock, whether or not glucose rises ([ADR 185](#adr-185--carbs-on-board-run-out-on-a-digestion-curve), below).

None are counted when the readings of the last 45 minutes make fewer than four points five minutes apart, a gap between two filled in: with no reading in that time but the newest, for one. Nor are any when the newest is under 39. That is oref0's own guard against carbs nobody has seen absorb (`meal/total.js` lines 114 to 119, `determine-basal/cob.js` lines 43 to 122).

The same figure is on the Forecast row and page and in the record.

### The Bolus panel's comparison

The column's figure is the carbs entered over the carb ratio in force, plus a correction, worked out by the bolus rule when the step opens, with the pump's On board asked for then. The correction is step 1 of How much is suggested, with three differences. Only the bolus insulin acting that earlier carbs do not need comes off (below). And there is no floor: when more comes off than the lowest point calls for, the correction is under zero and comes off the carbs. The total stops at zero, and the correction shown is then cut to what the carbs leave, as the pump's calculator is shown. Third, the target is the pump calculator's (below).

**The target is the one the pump's calculator gave** for the quote on show (2026-12-28, #376), so both columns aim at one number. Until then it was the profile's. Connor, on leaving the step as it is during Exercise: "it should adjust its target same as the pump does". Then, asked whether Harmonic's column should use the target the pump's calculator gives: "Use the pump's target". It holds in Exercise and out of it. Whether the calculator changes its target in Exercise has not been seen. Suggested boluses, Carbs needed and the Forecast page keep the profile's target.

Until 2026-12-23 the correction was Still needed, which is never under zero. Connor, asked about that on #243: "Let it go negative". Only this column changed: Still needed, suggested boluses and Carbs needed keep their rules.

**Insulin that earlier carbs still need is not taken off** (2026-12-23, #295). Until then all the bolus insulin still acting came off, and the carbs it was given for were not counted. A snack minutes after a meal bolus could then show 0.00 U. Connor, shown a replay on his own history and asked "Should I build the middle option?", answered "Yes ... build it". In this column alone:

* Uncovered insulin = bolus insulin still acting, less carbs on board ÷ carb ratio, never under zero.
* Correction = (the lowest point of the line, less the calculator's target) ÷ correction factor, less uncovered insulin.

Made-up example, at 1 U per 10 g and with the lowest point at target: 4.50 U is acting and 45 g are still absorbing. The insulin is all for those carbs, so 15 g more shows 1.50 U, not 0.00 U. With 30 g still absorbing, 1.50 U is uncovered, and the 15 g more shows 0.00 U.

* **Carbs on board** is `CarbsOnBoard`'s figure, from earlier meals only. The grams just entered are never in it. If the meal was already logged and its grams are then entered again, they count twice: once as on board, and once as new.
* **A bolus the store does not have yet**: its carbs are read from the pump's own record until the store has them, so they count once. Until 2026-12-25 that was for this column alone, and the forecast, Carbs needed and Now's carbs on board waited for the store, up to about 11 minutes, while the insulin counted at once. Connor asked for the delay to go, so now all of them count the carbs with the insulin, and the phone asks the pump for the record of a bolus that has just ended. If it does not come within 3 seconds, the insulin counts alone, so too much comes off here, never too little.
* **A bolus stopped partway**: its carbs count here by the share delivered, since he may be entering the rest of them now. Until 2026-12-25 they counted in full once the store had them. `CarbsOnBoard`'s own figure, on Now, has them in full.
* **Not known**, when the forecast can answer and carbs on board cannot be worked out: all the insulin acting comes off.
* **A Finish** always takes off what is still acting of its own pre-bolus, in full. Only the other insulin acting is set against carbs on board. The coordinating session ruled this, not Connor: insulin counts against the food it was given for, and a pre-bolus was given for the meal being finished. Without it, carbs from an earlier meal, or the same meal logged before the Finish, used the pre-bolus up. The cost is a lower figure when an earlier meal does need that insulin. The pre-bolus is found by the number the pump gave it. Made-up example, at 1 U per 10 g and with the lowest point at target: 1.84 U of a 2.00 U pre-bolus is acting, with 0.50 U more and 30 g from an earlier meal. A Finish of 45 g shows 2.66 U, not 4.50 U.
* **Carbs on board that need more than is acting** add nothing: uncovered insulin stops at zero.

The carbs are only priced: they are not given to the forecast or to `CarbsOnBoard`. Its other figures are the blood sugar and the lowest point of the line that the rule used, and the uncovered insulin. The record also keeps all the bolus insulin acting and the carbs on board. With no reading in the last ten minutes, or no answer from the rule, the column gives the reason and no number.

The column is display only. It never fills, changes or sends a dose.

### oref0 is removed

oref0 v0.7.1, its libraries, the QuickJS engine that ran it, Harmonic's glue between them and oref0's own tests are out of the repository and the app. The module that held them, `harmonic-oref`, is now `harmonic-suggestions`.

**What was kept from it:** the formulas copied into `CarbsOnBoard`, `ForecastSuggestion`, `GlucoseStatus` and `Scheduled`, each beside its oref0 lines; the answers oref0 gave on the made-up inputs of the comparison tests, written into those tests after a last run against it; and its license, in `licenses/oref0-LICENSE.txt`. [`suggestions.md`](../suggestions.md) lists each formula with where it came from.

**The release app is 4.0 MB smaller:** 66.8 MB before, 62.8 MB after. QuickJS's native library for four kinds of processor was 3.7 MB of it.

### What is not carried over

Two details of how oref0 counts carbs on board:

* oref0's cap of 120 g on carbs on board: the method chosen has none.
* oref0's rule that drops an entry within two seconds of another. Two entries that close both count.

## Costs and limits

* After a long gap in the readings the phone warns of no low for hours, where oref0 needed only a few readings. The pump's and the sensor's own low alarms do not depend on this.
* **Carbs on board can read low for a large, slow meal**, which the digestion curve runs down faster than it digests (ADR 185, below). It changes no grams of Carbs needed (#214).
* **More alerts (#214):** about 5.3 runs of Carbs needed a day against 3.2, and about seven in ten are not followed by a reading under 70 within two hours.
* **A dismissed Carbs needed comes back at 5 g over what was dismissed (#214), Connor's choice.** It was 10 g while half the asks were over 11 g. Now half are 4 g or less and nine in ten are 9 g or less, so 10 g would almost never have been reached. How many more alerts 5 g brings was not measured.
* The record's lines for Carbs needed changed names: `bloodSugar`, `carbsOnBoard` and what else it used, in place of oref0's `eventualBg`, `bg`, `iob`, `cob` and `reason`. #214 put `lowest` in place of `headingTo`, and dropped `onBoard`, `carbsEntered` and `basalRate`.
* The line kept with a bolus sent from the Bolus panel carries Harmonic's figures under `harmonic`, in place of `oref0`.

# ADR 185 — Carbs on board run out on a digestion curve

2026-12-24. Issue #185.

## Context

Until now an entry shrank only when glucose rose above what the bolus insulin explains. When the carb count, the correction factor or the carb ratio is a little off, the difference had nowhere to go and stayed on board until the entry was six hours old. An evening of snacks against going low showed a large figure that was plainly wrong. Connor, 2026-12-23: "Carbs don't only digest if I rise more than the bolus called for."

This replaces the decision of the same day to leave the figure alone until a retest on December 31.

## Decision

What is left of an entry is never more than a share of it that falls with the time since it was eaten: `(1 + t / 30) × e^(−t / 30)`, `t` in minutes. A rise above what insulin explains still uses an entry up sooner, the oldest first. Connor, shown the comparison below: "Build it".

* **The shape** is Hovorka's gut model: two stages, stomach then intestine, with one time constant. It is a published model of how fast a meal's glucose appears.
* **The time constant is 30 minutes.** The published value is 40. Half an entry is left at 50 minutes, 9% at two hours and 2% at three. On the last two days of Connor's history 25 to 30 missed by the least, on the insulin curve used here, which is a fast one.
* **What the curve takes off is gone.** It is not counted as absorbed, so it comes off no other entry. A later rise is set against what the curve has left. The other way, where digested carbs could still soak up a later rise, read 15 g or more too high more often (12% against 7%).
* **An entry is still dropped at six hours**, when the curve has left next to nothing.

## What was compared

On two days, December 22 and 23, 2026. At each reading the figure is set against the carbs that seemed to show in glucose over the next two hours, in grams at the carb ratio.

| | Average miss | 15 g or more too high |
|---|---|---|
| Rises alone, as it was | 14 g | 22% |
| oref0's method | 12 g | 11% |
| Loop's method, 3 h | 14 g | 20% |
| A straight line to zero in 3 h | 12 g | 23% |
| The digestion curve alone | 10 g | 15% |
| **The digestion curve, or sooner with a rise** | 10 g | 7% |

* **Loop** gives each entry a least rate, so that it is gone after 1.5 times its set time. **oref0** gives one least rate to the person, not to each entry, so entries logged close together still pile up.
* **The curve alone** was turned down: it is sometimes above the old figure, and would have made Harmonic's column on the Bolus panel larger at about one reading in five.

## Costs and limits

* **Never more than before.** The new figure is at or under the old one at every reading, so Harmonic's column, which takes off the acting insulin that carbs on board do not need, is the same or smaller. Suggested boluses and Carbs needed do not read it.
* **It reads low for a large, slow meal.** In a tracer study of meals of 121 g, half the glucose had appeared after 100 minutes for a fast meal and 175 for a slow one (Elleri and others, Diabetologia 2013). The figure was at zero while glucose still rose above what insulin explains at about a quarter of such readings, against about one in seven before. On the Bolus panel that makes the column smaller, not larger.
* **Two days is little.** They do not tell a constant of 25 from one of 30. Nothing separates a wrong carb count from insulin that works harder than the profile says.
