# The other rounds and the weak readings (#222 to #225): structure draft
Status: draft, 2026-12-22. Not locked, and nothing here is approved. Structure questions and wireframes only.
Extends [tuning.md](tuning.md) and #238's new Now (`now.md`, not on main yet). Where this page says nothing, the carb-rise test's rule holds: End round, Control-IQ Off or Unknown, restart, badge, "Ends round", the second part under Carbs needed or a pre-bolus, bolus suggestions paused, the report's question and Done.
Pictures: drawn by `mockups/rounds.py`, kept outside the repo in `notes/tuning-design/rounds-*.png`. Every value is made up.

**Q1 to Q7** mark the choices that are Connor's; they are listed at the end, with the answers so far. **(D)** marks a designer's call.

## Shared by all three rounds
- **The last step** is always "Turn Control-IQ on", tagged On pump, with the carb-rise test's notification: again every 15 minutes until the pump says it is on, or Dismiss. **After an overnight round it waits for the morning; see below.** It is step 5 in Carb ratio, 3 in Overnight basal and 4 in Overnight correction (D: a round has only the steps it needs; Now's label already reads "Step N of M").
- **Names** are the setting or the act: Overnight basal, Carb ratio, Overnight correction (D: "Carb-ratio test" is too easily read as "Carb-rise test").
- **What stands in the way of Start** is as for the carb-rise test, with [ADR 221](../adr/adr-221-carb-rise-test.md)'s numbers: more than 0.30 U on board, carbs within 4 hours (D: "nothing on board" is then one fact in the whole app).
- **A low** never ends a round. Carbs needed comes first as today. Carbs logged for a low do end it, and then Control-IQ is asked for at once, whatever the hour.

## The end of an overnight round (#223, #225; Connor's answer to Q2)
- **No time is picked and nothing wakes the wearer.** The app stops measuring at 6 AM by itself. Turning Control-IQ back on is the wearer's, by hand, whenever they get to it.
- **From 6 AM, silently:** "Turn Control-IQ on" is on Now's card, and in the shade with no sound or vibration.
- **From the first bolus or logged carbs after 6 AM:** the notification sounds, again every 15 minutes, until the pump says Control-IQ is on, or Dismiss.
- **At that bolus:** the Bolus panel shows "Control-IQ Off" in amber beside its title (D: this is the reminder Connor described; tuning.md locks that panel as unchanged, so it needs an amendment).
- **A round ended before 6 AM** by a bolus, carbs or End round: the wearer is awake, so the notification sounds once then, and is silent until the first bolus or carbs after 6 AM (D, not yet put to Connor).

## The bedtime offer (#223, #225)
- **Where (Q1, answered):** a notification on the Rounds channel, and a card on Now.
- **When:** Ask to test at bedtime is on, it is bedtime, nothing stands in the way of Start, and no round, report or pre-bolus is open. Overnight basal needs 70 to 180 mg/dL; Overnight correction needs over 180. So the two are never offered together.
- **Bedtime** is from 1 hour before to 1 hour after the start of the pump's own Control-IQ sleep schedule, and 10 PM to midnight with none set (D: the app already receives the schedule, so there is no new setting).
- **It goes** when a condition stops holding, and comes back silently the same night. It alerts once a night.
- **Start** opens the start panel. Nothing starts from the notification itself (D: the panel says what spoils the round and how long Control-IQ is off).
- **Dismiss**, or X, ends it for that night. The next clean bedtime offers again: there is no other limit (D).
- **Notification:** "Overnight basal", then "118 · On board 0.00 U", then "Control-IQ off overnight"; Start and Dismiss.
- **On Now:** label "Overnight basal", "Test tonight", Start and X. Carbs needed comes first and the offer waits. Beside a Suggested bolus it is the second part of the same card (D: a high bedtime is just when a bolus is suggested, so an offer that waited would hardly ever show). `now.md` does not list that pair yet.

## 1. Overnight basal round (#223)
**Starts from** the bedtime offer only. It has no Start on Tuning.

**Start panel:** Measures, Overnight basal · Control-IQ, Off overnight · Ends on, Bolus, carbs, Control-IQ on · On board.

| Step | It reads | With it | Moves on when |
| --- | --- | --- | --- |
| 1 | Turn Control-IQ off | On pump | the pump says it is off |
| 2 | Waiting for morning | bar, "3 of 7 h · Drift +6 mg/dL" | 6 AM |
| 3 | Turn Control-IQ on | On pump · Report, New | the pump says it is on |

**What ends or spoils it.** A bolus, carbs, Control-IQ on or End round end it. The stretch before that is kept.
- With 3 hours or more it is **Counted**, over the hours it had. With less it is **Spoiled**, with the reason (D: 3 hours; under that a drift is mostly sensor wander).
- Not steady: glucose moved up and down with no one direction. No reading: too many gaps.
- A steady drift is a good reading, not a spoiled one. It says the basal is off.
- Only midnight to 6 AM counts, the hours the bar covers. Later is daytime basal, which has no rounds.

**Report:** Drift, +12 mg/dL · Over, 6 h · This night, 0.90 U/h · the Overnight basal bar growing · Other carbs eaten · Turn Control-IQ on. Figures only, no plot (D: the carb-rise report's shape; Day has the night's chart).
- This night is the programmed rate plus the drift per hour divided by the correction factor: the measured one, or the programmed one while there is none (D). An error in that factor passes into it.

**Notifications:** the offer, Turn Control-IQ off, Turn Control-IQ on. Silent all night, and until the first bolus or carbs of the morning.

**On Tuning:** Ask to test at bedtime (Q7), and nights from rounds in the bar and its count.

## 2. Carb ratio (#224)
**The bar** is there with no round run, from everyday meals.
- **Q4, answered:** a loosely known correction factor holds it back.
- **A suggestion waits until every programmed ratio has an estimate** (D, the ticket's open point: one measured ratio says nothing of the other).

**Starts from** Start on its card. It is never offered.

**Start panel:** Measures, Carb ratio · Checks, Fast carbs only · Takes, About 3 h 30 min · Fast carbs, 15 g or 20 g · Control-IQ, Off until the end · Ends on, Second bolus, other carbs, Control-IQ on · On board. It opens at 20 g (D: the bolus holds the rise down, and more carbs read better; 20 g is the app's most).

| Step | It reads | With it | Moves on when |
| --- | --- | --- | --- |
| 1 | Turn Control-IQ off | On pump | the pump says it is off |
| 2 | Waiting for steady glucose | bar, "12 of 30 min" | 30 minutes are steady |
| 3 | Bolus and eat 20 g | nothing | the pump has delivered a bolus with 20 g of carbs |
| 4 | Wait to level off | bar, "1 of 3 h · Change +22 mg/dL" | 3 hours after the bolus |
| 5 | Turn Control-IQ on | On pump · Report, New | the pump says it is on |

- **Step 3 has no button of its own.** The wearer uses Now's Bolus and types the grams; the pump's calculator gives the dose (D: tuning.md locks the Bolus panel as unchanged and one filled button on Now). Bolus carries no "Ends round" at this step; Log carbs does. The bolus logs the carbs, so there is no Done.
- **A bolus for other grams** at step 3 spoils it: Other carbs. Before step 3, any bolus ends it.
- Step 3 waits for what the carb-rise test's step 3 needs, and goes back to step 2 without it.

**What ends or spoils it:** a second bolus, other carbs, Control-IQ on, End round. Not level and No reading, at the 3 hours.

**Report:** Before, 118 mg/dL · After, 131 mg/dL · This test, 8.5 g/U · **Checks, Fast carbs only** · the Carb ratio bar · Other carbs eaten · Turn Control-IQ on.
- One round will hardly move the bar. By the ledger's own wander, about 33 mg/dL in 90 minutes, against the 80 to 120 mg/dL that 20 g raises, one round is good to about ±30 to 40 % at best.

**Notifications:** as the carb-rise test's, with "Bolus and eat 20 g" once for each steady stretch, and no Done.

**On Tuning:** Start on the Carb ratio card. The count reads "34 meals · 1 test" once there is one.

## 3. Overnight correction (#225)
**Starts from** the bedtime offer only. The Start already on Correction factor stays the carb-rise test's.
- **It is not offered until overnight basal is known to hold:** at least two counted Overnight basal rounds, and the pump's rate inside the measured range (D). Everyday history alone is not enough: the epic says it cannot show whether basal holds. If the rate falls outside the range, the offers stop.

**Start panel:** Measures, Correction factor · Correction, Pump's calculator · Control-IQ, Off overnight · **Low alert (Q3, answered): the pump's own setting, and Start is dark while it is off or unknown** · Ends on, Second bolus, carbs, Control-IQ on · On board.
- **The low alert is on the offer every time,** as the ticket asks: a line on the notification, on Now's card and on the start panel. It names the pump or the sensor's own app, never Harmonic.

| Step | It reads | With it | Moves on when |
| --- | --- | --- | --- |
| 1 | Bolus the correction | nothing | the pump has delivered a bolus with no carbs |
| 2 | Turn Control-IQ off | On pump | the pump says it is off |
| 3 | Waiting for morning | bar, "3 of 7 h · Drop 74 mg/dL" | 6 AM |
| 4 | Turn Control-IQ on | On pump · Report, New | the pump says it is on |

- **The bolus comes first,** in the ticket's order (D: an accepted offer dropped at step 1 leaves Control-IQ on, the safer half). Now's own Bolus, no amount on the card, as above.
- With no bolus within 30 minutes the round goes, with no report (D: the high has moved on).

**What ends or spoils it:** a second bolus, carbs, Control-IQ on, End round. Unlike Overnight basal, a part of the night does not count: it needs 5 hours after the bolus (D: before that the insulin is still working). Not level, No reading.

**Report:** Drop, 118 mg/dL · This night, 44 mg/dL/U · **Carb-rise tests, 38 mg/dL/U**, side by side · the Correction factor bar · Other carbs eaten · Turn Control-IQ on. With no carb-rise test yet the third reads No data.

**Notifications:** the offer with its low-alert line, Turn Control-IQ off, Turn Control-IQ on.

**On Tuning:** Ask to test at bedtime (Q7), and its own source row (Q6).

## 4. Rescue carbs and the follow-up correction (#222)
Neither is a round: no Start, steps, report or notification.

- **Rescue carbs:** Log carbs gains one row, **Rescue**, a switch. **Q5:** who sets it. Carbs logged in answer to Day's low prompt are rescue carbs already (ADR 220). Carbs logged from the watch are not marked (D: the watch has no place to ask).
- **Follow-up correction:** the first bolus with no carbs after a counted carb-rise test, once Control-IQ is on. The app works it out by itself. Other carbs before glucose settles drop it, silently.
- **Weight:** [ADR 229](../adr/adr-229-correction-factor-estimate.md)'s. A quarter of a test at most, together never more than the rounds, and nothing from them alone.
- **By source: Q6.** Each row is the source, how many readings, and their value: Carb-rise tests · Overnight corrections · Follow-up corrections · Rescue carbs. A source with no reading has no row.
- **When a source disagrees** with the clean tests in one direction it stays, greyed, as "Rescue carbs · Not counted". It counts again when it agrees again. No alert (D). Before any round, both weak sources read Not counted.

## The Tuning page's cards (Q7)
Connor rejected the shipped card: "Looks right" beside the bar, "Offer rounds", and a switch with no place of its own. **Those two terms are gone.** This changes a locked and shipped page, so tuning.md needs an amendment once a card is chosen.
- **No disagreement, no words.** Only a suggestion adds anything, in blue: Suggested, 9.0 g/U.
- **What was measured is a range,** never one number beside a ±%.
- **The switch reads "Ask to test at bedtime".**
- **A: range against pump.** The pump's value is a line at the middle of every card and the measured range is a band around it. Wide and faint is barely measured, narrow and solid is well measured, off the line is a disagreement. One bedtime switch for the page, in place of one per setting.
- **B: columns and rows.** On pump, Measured and Suggested side by side; a Data bar; then each action in its own full-width row.
- Readings by source (Q6) fit neither card, so they are not drawn on them.

## Connor's choices
**Answered 2026-12-22:** Q1, B. Q2, neither: see "The end of an overnight round". Q3, B. Q4, B, the coordinator's call. **Open:** Q5, Q6, Q7. The table keeps the questions as they were put.

| | Question | A | B | Recommended |
| --- | --- | --- | --- | --- |
| Q1 | Where does a bedtime offer appear? | Notification only. A missed one loses the night. | Also a card on Now. A card most clean evenings. | B, as a suggested bolus does |
| Q2 | When does an overnight round end? | Always 6 AM. The alert to turn Control-IQ on can wake the wearer, every 15 minutes. | 6, 7 or 8 AM, picked at Start. Control-IQ can stay off up to 2 hours longer with nothing more measured. | B, opening at 6 AM |
| Q3 | How does the correction round show that only the low alert protects the night? | Names who alerts. It reads the same with that alert switched off. | Shows the pump's own low alert, and Start is dark while it is off or unknown. The round is then refused to someone who relies on the sensor's app. | B |
| Q4 | Should a loosely known correction factor hold Carb ratio's bar back? | Meals alone. The ticket's "rises with the correction factor" goes. | Both together. The bar drops the day it ships. | B |
| Q5 | Who marks carbs as a rescue? | Off until tapped. One more tap in a low, so many go unmarked. | On by itself when glucose is low or Carbs needed is showing. A meal logged then counts wrongly unless switched off. | B |
| Q6 | Where are readings listed by source? | Rows on the Correction factor card. The page scrolls. | One row that opens a new page. A source no longer counted is out of sight. | A |
| Q7 | How does a Tuning card read? | Range against pump. The filling bar goes, and the band has to be learned. | Columns and rows. Taller: the page is full, and one more row scrolls. | A |

## Where the sources disagree
1. **A night cut short.** tuning.md: a round the wearer ends is Spoiled. #223: it keeps its flat stretch. Drawn as #223 has it, for Overnight basal only.
2. **"Flat stretch".** #223 keeps a "flat stretch" but also wants a drift reported. Read here as the clean stretch, drifting or not.
3. **Overnight basal from everyday history.** The shipped page counts it. The epic says history cannot show that basal holds. Not changed here; it is why Overnight correction asks for two counted rounds.
4. **A bar that rises.** The epic and #224 want Carb ratio's bar to rise with the correction factor's. The shipped bar can be full from meals alone, so it can only rise if it first falls (Q4). How the engine's ± treats the correction factor was not checked: the engine is not in this repo.
5. **A round with a bolus in it.** ADR 220: such a round has to start once the bolus is in. #224 needs Control-IQ off and 30 steady minutes before it, so its steps 1 to 3 would run before the recorded round does. tuning.md also says any bolus ends a round. Both need an exception, for #224 and #225.
6. **Step count.** Turn Control-IQ on was asked for as step 5 of every round. It is the last step here, with other numbers.
7. **The bedtime switch.** The epic gives every setting a switch; the ledger and tuning.md give Carb ratio none. tuning.md is followed.
8. **"About three hours"** in #224 leaves out the 30 steady minutes. The panel says 3 h 30 min.
9. **No limit on offers.** #223 says not rate-limited. Dismiss for the night is a small limit, and is flagged as such.

## New words
Ask to test at bedtime · Measured · Suggested · Start test (A) · Data, Test now (B) · Off overnight · Test tonight · Waiting for morning · Drift · Over · This night · Not steady · Checks · Fast carbs only · Bolus and eat 20 g · Before · After · Change · Second bolus · Overnight correction · Bolus the correction · Correction · Pump's calculator · Low alert · Pump, under 70 · Pump or sensor app · Drop · Rescue · Carb-rise tests · Overnight corrections · Follow-up corrections · Rescue carbs · Not counted · Readings

## Not here
The lock page, app code, and the numbers each ticket's build sets: what is steady overnight, and when a source disagrees.
