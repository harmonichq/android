# A pattern opened (issue #367)
Status: LOCKED 2026-12-25. Connor, relayed by the coordinating session: "for insights I pick A, the rest looks great."
Embodiment: shipped (revise). It adds two pages to Insights in [harmonic-app.md](harmonic-app.md) and [tuning.md](tuning.md), whose rules hold for everything not named here.
Stack: Jetpack Compose, the app's own components. Frame: 360 x 780 dp, dark.
Pictures: `mockups/patterns/`, drawn by `mockups/patterns.py`. Every value in them is made up.

Connor, 2026-12-25: "On the insights tab we have pattern detection with no drill-downs to actually see the patterns and link to days etc, you know what I mean? "Highs after meals" has patterns behind it right, like under-counted carbs or whatever, plus the actual events?"

**What it is for:** Connor decides which habit to change. That takes the causes, how often each came up, and the days themselves. The rest was the design's own until Connor locked it.

## The way in and back
Insights → the pattern's page → the event's day. Back goes one step each time, to the place and the cause that were left. The Insights tab stays selected throughout, and the day that the Day tab shows does not change.

## Screens
- **Insights, Patterns** (`1-insights`). The list, its order, the open card, the swipe to Snooze and the chevrons stay. The open card gains a row for each cause under the chart, 48 dp with its count and a chevron, the most frequent first. A tap opens the pattern's page with that cause selected. With one cause there is one row.
- **The pattern's page** (`2-pattern`, `3-one-cause`, `5-corrections`, `6-few`, `7-missed-meal`). A title too long for the bar at 22 is at 20, on one line. It has no Updating mark; Insights has it.
  - **Causes:** All and each cause with its count, 48 dp each, one of them selected, as the app's tab switch looks. A tap changes the chart and the list under it. With one cause there is no choice to make: the card's own count stands there.
  - **Chart:** the card's, against Typical, with Peak or Nadir above it at the right as on the card. With a cause selected its line is that cause's events, its key has the cause's name, and Peak or Nadir is that line's. The scale stays. Under three events there is no line and no Peak or Nadir, as today.
  - **Events:** newest first, all of them. Each has its date and time, a meal's grams, its causes one to a line (16 dp more for a second), and glucose at the chart's Meal, Low or Correction mark → its highest or lowest. The last number is yellow above 180, red below 70 and plain between.
- **The event's day** (`4-day`). Day as it is, with Back in place of the gear, no Lows and Rises questions, and the event marked: a line and a ring on the chart with its time, and its row in the list filled with the date picker's blue. It opens at the top. The dates, the swipe and the full chart work as on Day; the mark stays on its own day, and the full chart has it too.
- **A row in Day's list that has a cause** has it under the name, one to a line, here and on the Day tab. Today it follows "Meal · " on one line and is cut off.

## States
- **No answers yet, or the day still being worked out:** the turning ring, as on Insights and Day.
- **Newer answers land:** the page takes them and keeps its place. If the pattern is gone, it goes back to Insights.
- **Missed / unannounced meal** (`7-missed-meal`), the one habit that Insights lists as a pattern: it is its own only cause. Its card ends in one row, "Events" and the count. Its rows have no cause and no grams.
- **An event whose cause Day names on another day** (an over-treated low late in the evening): the line and the ring only, and no row is filled.

## What the engine knows
| Pattern | Causes that can stand behind it | An event is | Counted out of |
| --- | --- | --- | --- |
| Highs after meals | Carb undercount, Late bolus | the meal, at its first bolus | meals |
| Lows after meals | Meal over-delivery | the meal | meals |
| Highs after treating lows | Over-treated low | the low, at its lowest | lows |
| Lows after correcting highs | Correction stacking, Correction on active insulin | the low, at its lowest | lows |

- **The count and the list agree.** The card's count is the size of a list the engine already builds (`broughtOn` in `Patterns.kt`): one entry for each event, with every cause found for it. So each has a cause; one without would read "unexplained". The app is given that same list, with each event's causes and its two glucose values, and a line and band for each cause from the same events as its count. No rule changes.
- **The website's** last phone version opened a pattern with more than one cause to a card for each cause: its count out of the pattern's, and its own chart against Typical. It had no list of events. Its earlier desktop version had each cause's share, and each event opened its day with the moment ringed.

## Where the numbers do not agree
- **Causes can add up to more than All.** The engine gives a meal one cause for its own count, Carb undercount before Late bolus. Day names both. Here a meal with both counts under both, so the counts agree with the rows and with Day: 31 and 19 of 43.
- **Highs and lows with no cause found are not in any count.** "43 of 137 meals" is the meals with a cause, not every meal that ran high.
- **"High" and "low" are the rules' own.** A high after a low counts from 160, and a low after a meal from 75, so some last numbers are plain.
- **The chart can have fewer events than the list.** One with no reading near its start is not drawn, and two lows after the same correction are drawn once.
- **Day can differ on the oldest day of the 30,** which it works out from other days than Insights does. The event is marked at its time all the same.
- **Day names some causes at another moment.** It has a missed meal at its peak, not its start, and can have an over-treated low at the high after it. The ring is at the event's time; the filled row is the one with the cause, if it is on that day.
- **A missed meal's first number is high already.** Its chart starts where the high does, at 250 or over, and not at a level before the meal. `7-missed-meal` was drawn with lower ones.
- **A pattern can ask for a new carb ratio** instead of a habit. The page does not say so; Tuning does.

## The choice
Connor chose A (`1-insights`): the open card stays, so the first pattern's chart and causes need no tap. B (`b1-insights-rows`), where every pattern was a row that opened its page, is not built.

## The two reviews
Fresh and read-only, on the pictures before the fixes. The fixed pictures have not been scored again.

| | Flow | Hierarchy | Type | Alignment | Controls | Drill-downs | Chart | Wording |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Design reviewer | 8 | 7 | 8 | 7 | 6 | 7 | 7 | 8 |
| Newcomer | 9 | 7 | 8 | 7 | 6 | 8 | 7 | 8 |

Both would keep the open card. Fixed: a chevron for each cause, two causes that did not fit on one line, what the first number is, Peak above the chart, 48 dp choices, grams beside the time and not the cause, the missing states.
Left: ▲ 73 on the open card, and "Correction" close to "1h" (both are the shipped card); radio dots on the causes (they look like the app's tab switch); a faint All line behind a cause's (a third line on a small chart).

## Words
All · Events · unexplained · Pattern · Typical · Peak · Nadir, and the causes' shipped names. No new word but All, Events and unexplained.

## Must survive
The order of the patterns, the first open, one open at a time, Snooze by swipe with its bar and Undo, Snoozed at the end, the chart with no line under three events, and Day as it is on its own tab but for the cause's second line.
