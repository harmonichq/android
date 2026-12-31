# Extended boluses on screen (#324)
Status: locked 2026-12-31 by the coordinator, on Connor's instruction: "I don't want to lock anything just do it following the design process".
Embodiment: shipped (revise). [harmonic-app.md](harmonic-app.md), [now.md](now.md) and [oref0-on-now.md](oref0-on-now.md) hold for everything not named here.
Pictures: `mockups/now/eb1-day.png` and `eb2-forecast.png`, drawn by the app. Every value in them is made up.

## The screens
- **Day, the list:** a bolus with a later part has one more small line under its name, in the style of a habit's line. Its units are the whole of what it gave. The time is when it began.
  - Finished: `Extended, 2 h`. The time is the one it took, so one stopped early has its own: `Extended, 45 min`.
  - Running: `Extended, so far`.
  - The later part is not known: `Extended, part missing`.
- **Forecast page, Used:** while one runs, a row `Extended bolus to come`, `1.20 U`, under Bolus insulin acting. Bolus insulin acting is then without it, so the figures still add up. No row at any other time.
- **Now's chart:** one dot, at the time it began, with the units given so far. It moved along as it grew before.
- **The watch:** one past bolus, at the time it began. It had one for every five minutes.
- **The Bolus panel's comparison:** "acting" includes the part to come. No new words.

## Times
Under an hour in minutes, `45 min`. From an hour in hours and minutes, `2 h`, `1 h 30 min`. Whole minutes.

## Where nothing changes
Day's chart and Insulin card, Overview, Insights, Tuning, Now's cards and the notifications have the right numbers from piece 1 and no new words.

## Must survive
- A bolus without a later part looks as it did, on every screen.
- An event's habits stay under it, after the new line.
- Suggested, Deliver and what is needed do not change. This moves a figure from one row to another.
- Day opens with no wait it did not have.

## Glossary
- **Extended:** the bolus gave part of its insulin over a time, as the pump calls it.
- **Extended bolus to come:** what a running one is still to give.

## Amendments
* 2026-12-31, from the review of the code: the time on Day is by the clock on the wall. A change of the clock while the bolus runs makes it wrong by that change, and one that would be less than nothing says `Extended` alone. Left so on purpose.
