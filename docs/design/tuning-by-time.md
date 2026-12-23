# Tuning by time of day (issue #283) — design lock
Status: locked 2026-12-23 by Connor. Built (#283).
Embodiment: shipped (revise)
Stack: Jetpack Compose, the app's own components (plain-DOM path: screen-grain review, no sync)
Frames: 360x780, normal text size only
Button sizes: Done 40 dp, Start 36 dp, both with 48 dp to touch; the panel's button 56 dp

Replaces: in [tuning.md](tuning.md), what the Tuning tab lists and "A setting's page: its band and its Tests card"; in [tuning-rounds.md](tuning-rounds.md), what a setting's page draws, "held back" suggestions, and the band in the reports. The rounds themselves, their panels, Now and the notifications stay.

The pictures Connor locked are drawn from their own data, so they are not in the repository. The picture tests that ship with the build are the record.

## Job
Is this setting right at each time of day, how sure is that, and what is there to do.

## Navigation
- Insights, Tuning — lists the three settings; a tap opens one
- Basal, Carb ratio, Correction factor — a page each; Back returns to Tuning
- From a page: its readings, its test's page, a watched or earlier change; Back returns to the page

## Screens
- **Tuning** — owns: always the three settings, Basal, Carb ratio, Correction factor. Each has its name, the pump's values with their unit, a small drawing of the day on the scale its page uses, and one word of what waits. One hour axis at the bottom. Nothing is operated here. The count beside Tuning is suggestions and changes that can end.
- **What waits**, first that applies: "2 suggested", the suggestion, "Day 6 of 14", Snoozed, No data, nothing.
- **A setting's page** — owns, top to bottom:
  1. The day, midnight to midnight. Each pump value once, over a bar for each stretch it covers; the chosen one bright, the rest dimmed. Under it the measured range with its estimate, the wider possible range for carb ratio, the pump's value, and the suggestion as a dashed line. Readings are dots behind all of it, tests are rings in front. The suggestion's label is left off a stretch under 60 dp wide.
  2. The figures, which are the drawing's legend and open what is behind them. Carb ratio: Measured with Estimate, Possible with its carb-rise tests, Meals. Basal: Measured, Overnight tests (only where the stretch starts before 6 AM), Readings. Correction factor: Measured, Readings.
  3. For the chosen time of day: the suggestion with Snooze and Done, and the lows under it as a fact; or the change being watched; or what is snoozed, with Show.
  4. Its test, one row: the name opens the test's page; Start, the bedtime switch, or On Now. Correction factor has a second row, Overnight correction.
  5. Changes: earlier ones and their verdicts.
- **Correction factor's Readings** — owns: its three kinds with Count and mg/dL/U. Each opens its own list. After-test corrections that disagree with the tests are Not counted ([#222](tuning-rounds.md)).
- **A test's page** — owns: what it needs, asks and takes, For ±10 %, its last result and its readings.
- **A change** — owns: before and after, as shipped, with its hours in the title. End Trial comes when the trial can end; then the verdict, which stays under Changes.
- **A test's report** — as shipped, with the day drawn small for its band and only that test's ring.

## States
- Typical — one suggestion on one time of day
- Several suggestions — a dot beside each time of day that has one
- One value all day — no bars
- Few readings — the loose range, no suggestion
- Basal lowered on lows with too few nights — no Measured, the count of nights with lows
- Correction factor, Stronger factor — a row under the suggestion
- Never measured — the pump's value large, No data, the test's row
- Pump values unknown — "On pump Unknown", no pump line, no suggestion
- First load — names and pump values; each drawing as its answer arrives; the ring with Processing data under them

## Interaction map
- tap or drag on the day — chooses the time of day; basal, with many short stretches, also has arrows; a screen reader steps through them
- basal draws only the chosen stretch's dots
- the scale stays the same whatever is chosen
- after a report the app returns to where the test was started

## Glossary
- Basal — replaces "Overnight basal" as the setting's name, since the page covers the whole day
- Possible — the measured range, moved as far as the correction factor's own uncertainty moves these meals
- the rest as shipped

## Served vocabulary
- Stretches of the day — the pump profile's own, neighbours with the same value joined, also across midnight
- Carb ratio's Measured — `ic_blocks[].estimate`; Meals — `ic_blocks[].evidence.counted_runs`, each run counted by its share of a stretch, never twice
- Basal's Measured — the half-hour estimates of each stretch

## Tokens
- Source: harmonic-ui/src/main/java/com/harmonichq/ui/theme/Color.kt

## Bans
- No cards, no microcopy, no heading that writes out a time of day, no controls for the settings above the page.
- No wording about what the app used to do or would have done.
- Pump values are not joined to each other, and the pump's line is not brighter than the rest.
- No count of meals below the pump's value.
- Every absolute ban in ui-craft's design-rules.md.

## Must survive
- Suggestions keep Snooze, Done and Undo
- Start is dark while a round runs or a report is not answered
- Every list of readings there is today, and the way to it
- Everything in [tuning.md](tuning.md)'s "Must survive", above all that Control-IQ is never left off by accident
- Nothing changes on the pump

## Amendments
- 2026-12-23 Connor, shown a card with a dotted band for each time of day: "it's a good concept, but the dots for every meal and the way that they end up stacking up, it just looks like a brick wall"; "mixing in ... setting cards such as the tests carbs versus a readings card that says everyday meals. Like you there's no design happening here"; "showing the The time blocks as words, like six eleven AM is not not great".
- 2026-12-23 Connor, on the page as one chart of the day, left to right: a dot for each meal, the measured range, and the pump's value: "I think all of that is extremely valuable. I think representing it in a left-to-right time span, as we've done, is really good."
- 2026-12-23 Connor, layers: "the dots need to be background, not foreground". Then: "the layering is right".
- 2026-12-23 Connor, the card has no count of meals below the pump's value: "I don't think we need to mention to the user below 8.0 ... We just show measured, and then we show a suggested reading."
- 2026-12-23 Connor, the range from meals and the wider one until a carb-rise test: "yeah, draw both ranges".
- 2026-12-23 Connor, scale and outliers: "zoom in more to the grams per unit scale"; "we need to trim the extreme outliers"; "maybe we should discard them from the data analysis, too". Tried: left out beyond 1.5 times the middle half's spread, of the ratios' logs. The rule is not settled.
- 2026-12-23 Connor, the pump's values: "I don't love that the on-pump line is so ... HDR compared to the rest"; "Don't show the current pump values as connected, they're not."
- 2026-12-23 Connor, a low does not hold a suggestion back: "it's really hard to attribute a low to a carb ratio." Asked whether to show the lows on the card instead of holding back: "Yes, all these decisions should rely entirely on me. I think it's important to call out where safety would have previously held back a decision." Read as covering the correction factor's hold too; to be confirmed.
- 2026-12-23 Connor, shown "Safety would have held this back" on the card: "I still don't want to see that a prior decision has been reversed while looking at the current live version". The card says only what is true now, under "Caution": the lows after meals, and that no carb-rise test is done. Banned: any wording on screen about what the app used to do or would have done.
- 2026-12-23 Connor, on type, drill-downs, sizes and alignment: "topography mismatches everywhere, buttons that drill down in places that don't make sense, suggested values and buttons that are different sizes, like misalignment of text". Reviewed twice by a separate reviewer against published guidance and the shipped pages. (design) From it: the shipped type sizes only; one chart scale, whatever is tapped; Suggested straight under the measured figures; buttons as shipped, 40 dp and 36 dp drawn with 48 dp to touch, which replaces 44 dp above; Start test on a row named Carb ratio test; the wider range is "Possible range", with "No carb-rise test" under it, and opens Correction factor; Lows after meals has the amber triangle, read out as "Caution", in place of the "Caution" title.
- 2026-12-23 Connor, on which time of day is chosen: "it's not clear that a different time of day is selected. I say three values, but really one of them crosses midnight." (design, shown to Connor, not approved) The chart starts where a time of day starts, so none is cut in two at midnight; the chosen one's value is in the tab bar's selected pill, and the others are dimmed.
- 2026-12-23 Connor: "does everything need to be on a card here? I feel like we've really limited our abilities to represent data by making everything have to sit in a card"; "I'm also talking about the settings in the bottom." And on starting the day at 7 AM: "I don't think changing the time span across midnight to represent it differently was the answer." (design, not approved yet) No cards. Midnight to midnight, each pump value printed once, over a bar for each of its pieces; the chosen one's bars are Primary and the rest dimmed. Measured, Possible and Meals under the chart are its legend too. Start ratio test is in the top bar. The suggestion is a dashed line on the chart, with Snooze, Done and the lows under it. A small "Estimate" under Measured.
- 2026-12-23 Connor, on the open page without cards, asked whether to carry it over to basal and correction factor: "Ooh, yeah, this is starting to look a lot better". Taken as the direction for all three, not as "locked".
- 2026-12-23 Connor, for the whole flow: "take this chart design as heavy inspiration ... you need to work with the design process we have to design a comprehensive workflow."
- 2026-12-23 Connor, shown the three settings as strips at the top with the chosen one under them: "Having the controls for the three settings on the top looks really congested and messy here." Dropped.
- 2026-12-23 Connor, asked whether a plain list of the three settings, each opening its own page, feels right: "yep!"
- 2026-12-23 Connor, relayed by the coordinator: "Tell everyone to chill on large text fixes, this app is just for me, and it's pretty data dense." Normal text size only.
- 2026-12-23 Connor, on the six harder cases, after the layout: "Locked".
- 2026-12-23 Connor, again on lows: "I don't want lows to hold back". Settled. On a carb ratio before carb-rise tests, first "Suggest it", then "WAIT! I don't know": not settled.
- 2026-12-23 Connor, asked "Do we feel confident in the data that we have if we don't wait for those carbise tests?", and shown that a correction factor a third off moves the measured ratio by less than 1 %: "Yes, do that". A carb ratio is suggested without carb-rise tests, and Possible is worked out from how much the factor moves the meals, not from the factor's whole uncertainty.
- 2026-12-23, as built. (design)
  - A stretch is also cut where a suggestion begins or ends inside one pump value, so that it stands at its own hours.
  - An earlier change is a row with its verdict and opens nothing: the engine keeps the before and after of the running one only.
  - After a report the app returns to where the test was started, if Control-IQ is on by then. If not, it stays on Now, which asks for it.
  - A suggested lower basal's Lows opens the list of them, as before.
  - Basal's dots, one for each night, stand side by side across the stretch: a night has no one time in it.
  - The page also opens on a snoozed time of day, when that is what the tab says.
  - Snoozed, at the end of Insights' list, is there for patterns only. A setting's is on its page, with Show.
  - The grams for a test are chosen in its start panel, which keeps them.
  - A carb ratio no longer waits until every one on the pump has an estimate.
- 2026-12-23 Connor, on readings far outside the rest: "Keep counting them but drop them from the graph", so that they do not stretch its scale. Settled, and as built.

## Reviews
- As built, against the approved pictures: 7.5 of 10 for keeping to them and 7.5 for polish, before the fixes. Fixed: the count while Tuning is open, basal's dots at the chosen hours only, tests dimmed with their hours, the setting's name in the overnight report, right edges and bright hours. Left as shipped: the round's names in its panels, Start's colour, the height of the arrow between two values.
- The layout: newcomer 6.5 of 10, design reviewer 7, then 7.5. The harder cases: newcomer 7 before the fixes, design reviewer 7.5, then 8.
- Left: "Stronger factor / Only with overnight corrections", which the newcomer did not understand; "Unknown" with no reason; "Done"; a setting with too few readings differs from one that needs no change only by its count.
