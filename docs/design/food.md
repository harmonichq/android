# Food (#431) — design lock
Status: draft. The structure is approved. The screens are drawn and with Connor
Embodiment: shipped (revise). It amends [harmonic-app.md](harmonic-app.md) on the tab bar, Devices and Settings
Stack: Jetpack Compose with the app's own components. Frames: 360 x 780 dp, dark, normal text size

**What it is for.** Connor decides what he can still eat today: for dinner, for snacks, and after what he has burned.

What SparkyFitness serves for it was read from its source at v1.14.1. Harmonic shows the server's own `remaining` and works out none of its own.

## Navigation
- Tabs: Home (was Now), Glucose (was Day), Food (new), Insights (unchanged), Trends (was Overview). Each tab's title follows its name. Home gets a house icon.
- Devices — opened from Settings, its first row. Tapping the reading or "Pump not connected" on Home still opens it.
- The red "!" for a pump alert or a pump that is not connected goes from the Devices tab to the gear.

## Only for someone who set it up
- Connecting SparkyFitness in Settings is what turns food on, and disconnecting it turns food off. There is no switch besides (design).
- Not connected: no Food tab, so four tabs. Devices stays in Settings either way, so it has one place (design).
- Meal and Candy are already hidden then, as [meal.md](meal.md) and [candy.md](candy.md) lock.
- Claude's row in Settings, shown today to everyone, is hidden too: it only reads meals. SparkyFitness's row is the one that stays, as the way in.

## How the calories work
All of it is SparkyFitness's own, by the settings he has there. Harmonic adds no rule of its own.
- **Goal** follows the watch: the day's burn less the cut he set. A day with more exercise has a higher goal.
- **Remaining** is the goal less what he ate.
- **A meal's budget** is its share of the day's goal, so it moves with the goal, and the budgets add up to the day.
- **Deficit** is the day's burn less what he ate. Beside it stands the deficit he aims at, the burn less the goal.
- **While the day runs** the burn is SparkyFitness's estimate for the whole day: resting, workouts so far, and the larger of his other activity so far and his usual. So on a quiet day the goal stays too high until the day is over.

## Screens (structure approved 2026-12-29)
- **Food** owns one day's food and calories, today first. From the top (`fd10`, `fd11`):
  - Calories left, the largest figure, with the deficit he aims at, one bar, and eaten, goal and estimated burn. The bar runs to the burn: eaten, then what is left up to the goal's line, then the deficit, hatched. This part stays on screen while the rest scrolls. (`fd13`)
  - Protein, carbs and fat as dials, each eaten of its goal. Carbs and fat over their goal show the excess in amber. Protein does not. (design)
  - Each meal in SparkyFitness's order, a row with its bar and what is left. A tap opens its foods in place, one meal at a time. (design)
  - Blood sugar, last and apart from snacks, with no bar and no budget. It counts in the day's calories.
  - Meal, which opens the shipped Meal.
- **Over the goal:** "253 calories over" in amber, and the deficit he still has of the one he aims at. Past the burn it says "Surplus". (`fd8`) (design)
- **An earlier day,** reached as on Glucose, leads with the day's deficit, says "burned", and has no Meal button. (`fd7`) (design)
- **A food,** opened by a tap on it, owns correcting its amount, figures and meal, and deleting it. (`fd4`)
- **A saved meal** is one row. Its panel owns its foods, its mealtime and deleting it whole. A food in it opens with Back to it and has no mealtime of its own. (`fd5`, `fd12`) (design)
- **Meal** also says what remains for the mealtime at its top, and for the day. (`fd6`)
- Correcting or deleting a food changes SparkyFitness only, never the carbs in Harmonic.

## Not in it
- A list of workouts, reports, habits, check-ins, meal plans.
- Changing goals, budgets or the cut. They stay in SparkyFitness, whose call for it replaces every goal at once.

## Amendments
- 2026-12-29 Connor, on the tab bar: "Yes, Food takes Devices' tab, Devices goes in Settings". He was told the cost: insulin left and battery take two taps instead of one, and the "!" is smaller on the gear.
- 2026-12-29 Connor, on the calorie goal: "I don't want to build anything too custom for calorie counting in our app". Then, offered a flat goal: "Why not just use the watch? I trust the watch. And on days where I exercise really heavily, I'll just happen to show a larger deficit. Which, you know, I may eat most of it back, I might not. But either way, I want to maintain that deficit."
- 2026-12-29 Connor, on the structure of the screens: "yes. One caveat is that this should be somethign the user can enable, and I think all five (six?) tabs need to be re-named considerign this new direction. And the user shoudl not see this tab if they haven't set it up, this is pretty niche. Same for the "meal" button and all these other sparky integrations".
- 2026-12-29 Connor, on the tab names: "should Now be Home?", then, to Home, Glucose, Food, Insights and Trends: "yes, use those names and draw the Food screen".
- 2026-12-29 Three directions were drawn: one bar with every food listed (`fd1`), meal by meal (`fd2`) and the next meal first (`fd3`). Both reviewers found that only the second shows each meal's budget and the day at once. It was drawn again with the first one's bar.
- 2026-12-29 Connor, before seeing it: "Keep them tight, always visible calorie number, but keep it sleek. Dials for the other macros. This screenn might end up a bit dense, that's okay."
- 2026-12-29 Two reviews of the merged screen. The design reviewer: flow 9, hierarchy 9, type 8, alignment 7, controls 8, drill-downs 8, chart 7, wording 8. The newcomer: flow 8, hierarchy 9, type 8, alignment 7, controls 7, drill-downs 8, chart 6, wording 7. Fixed since: excess shown on the dials and meal bars, "Surplus", no mealtime on a part of a saved meal, spacing and edges. It has not been scored again.
- 2026-12-29 Not taken: another name for Blood sugar, which is his category's; an explanation of why the meals' budgets left can be more than the day has left, which is no microcopy; calories on Meal's lists, whose lock leaves figures out.
- Not drawn yet: SparkyFitness not reached, no goal set, Settings with Devices, and the "!" on the gear.
