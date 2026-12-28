# Correction switch on the Bolus panel (issue #165) — design lock
Status: locked 2026-12-21 by Connor
Embodiment: shipped (revise). It changes the Bolus panel in [harmonic-app.md](harmonic-app.md), whose rules hold for everything not named here.
Stack: Jetpack Compose, the app's own components. Frame: 360 x 780 dp, dark.
Pictures: `mockups/now/cr1-correction.png` (the set, as locked); each state of the built panel at full size in `harmonic-ui/src/test/snapshots/roborazzi/BolusCorrectionPictureTests/`. Every value is made up: 45 g, 1 U per 10 g, target 110, 1 U per 34, 0.80 U on board (3.40 U for Finish).

## What it does
Correction off gives carbs ÷ carb ratio. The blood sugar part and On board go together; the pump's calculator cannot drop one alone.

## Entry
- **Correction** sits under Carbs and Blood sugar: name, amount, switch. It is on each time the panel opens.
- **On**, the row shows what the correction does to the dose, live: Blood sugar plus On board, exactly as the recap shows them (`+ 2.20 U`, `− 1.22 U`, or `0.00 U` when on board covers it). **Off**, no amount.
- **Below 70 and off:** a red line with a warning icon says how much more he gets than with it on: "Below 70, 2.22 U not taken off". No line when that is 0.00 U, as with 0 g. Dexcom's LOW counts as below 70. Above 70 there is no line.
- **No blood sugar**, whether missing or cleared: the switch is off, dimmed and takes no tap. A blood sugar typed later brings it back as he left it.
- **Pre-bolus on:** no Correction row, because a pre-bolus is all correction. **Finish:** the row is there.

## Compare
With Correction off, the pump's Blood sugar and On board keep their numbers over "not used", and Insulin is the carb dose. Below 70, "not used" is red. oref0's column does not change: it still counts both, so the two differ on purpose. The switch and the red line are not here: this step is already 428 dp tall and has the keyboard up. The build checks that entry, 24 dp taller below 70, clears Connor's keyboard.

## Recap
- The same lines in the same order. With Correction off, Blood sugar reads "62, target 110, − 1.42 U not used" and On board "− 0.80 U not used". Both amounts are a grey 0.00 U, so the lines still add up to the dose.
- Below 70, the red line shows again above Deliver.
- A typed dose stays his when the switch changes. Adjusted is that dose less the carb dose.
- Finish: the Pre-bolus line still comes off, because that insulin was already given for this meal. It is the smaller of the pre-bolus's Below target and the pump's whole insulin on board, so it never takes off insulin that is no longer working. The Suggested line (#399) comes off by the same rule, after it.
- No blood sugar: Carbs only, as today.

## What the pump records
Correction off sends the whole dose as food, with the carbs; correction, blood sugar and on board are 0. Every bolus already records this ([ADR 7](../adr/adr-7-bolus-requests.md)), so what is sent does not change. The phone keeps, with the bolus, that Correction was off and the two amounts not used. Splitting food and correction on ordinary boluses is separate work.

## Words
Correction · not used · Below 70, 2.22 U not taken off

## Must survive
- Correction off is never remembered: each opening starts with it on.
- The calculator's answers are the pump's own; Harmonic does no new dose math. The carbs-only answer is the one a cleared Blood sugar already gives.
- The recap's lines add up to the dose. Only Deliver sends.
- oref0's answer never fills, changes or sends the dose.
- No Next below 0.05 U on compare; the typed-dose rules (#117); Pre-bolus and Finish otherwise as locked.

## Replaces in harmonic-app.md
- "Entry: the Pre-bolus switch, then Carbs (0 is valid) and Blood sugar, filled in and editable as today": Correction is added after them. "No dose on this step" stands: the row shows the correction, not the dose.
- "Blood sugar: the blood sugar in the box, over "target" and the target the dose aims at": over "not used" with Correction off, and the same under On board.
- "Confirm: today's recap, unchanged": the two lines above, with Correction off.

## Amendments
- 2026-12-21 Connor, relayed by the coordinator: the switch works below 70 mg/dL, with a red warning line.
- 2026-12-21 The coordinator approved the structure, standing in for Connor. The red line's words changed after that: "dose not reduced" is untrue once he types a lower dose, and a cold critique found that no wording said how much more insulin he gets.
- 2026-12-21 Connor, shown the entry step on, off and below 70 and the recap below 70: "Looks right".
- 2026-12-21 Connor, on Finish with Correction off still taking off what the pre-bolus gave: "yes, still take it off".
- 2026-12-21 Not put to Connor in chat: the compare step's "not used", and recording these boluses as all food, which is what every bolus does today.
- 2026-12-22 (#190) oref0 is removed from the app. The module that held it, `harmonic-oref`, is now `harmonic-suggestions`, and `docs/oref0.md` is now [suggestions.md](../suggestions.md).
- 2026-12-23 (#243) For a bolus, Compare above is replaced by [How a bolus adds up](harmonic-app.md#how-a-bolus-adds-up-issue-243-locked-2026-12-23): with Correction off, the pump's Correction is 0.00 U over "off", red below 70. A Finish reads the same.
