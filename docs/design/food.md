# Food (#431) — design lock
Status: draft. The screens' structure is approved; nothing is drawn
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
- **Food** owns one day's food and calories, today first. From the top:
  - Remaining, the largest figure, with goal, eaten and burned.
  - Deficit against the one he aims at.
  - Protein, carbs and fat, each eaten against its goal.
  - Each meal in SparkyFitness's order: eaten against its budget, then its foods.
  - Blood sugar, last and apart from snacks, with no budget. It counts in the day's calories.
  - Earlier days, reached as on Day.
  - Meal, which opens the shipped Meal.
- **A food,** opened by a tap on it, owns correcting its amount, figures and meal, and deleting it.
- **Meal** also says what remains for the mealtime at its top, and for the day.
- Correcting or deleting a food changes SparkyFitness only, never the carbs in Harmonic.

## Not in it
- A list of workouts, reports, habits, check-ins, meal plans.
- Changing goals, budgets or the cut. They stay in SparkyFitness, whose call for it replaces every goal at once.

## Amendments
- 2026-12-29 Connor, on the tab bar: "Yes, Food takes Devices' tab, Devices goes in Settings". He was told the cost: insulin left and battery take two taps instead of one, and the "!" is smaller on the gear.
- 2026-12-29 Connor, on the calorie goal: "I don't want to build anything too custom for calorie counting in our app". Then, offered a flat goal: "Why not just use the watch? I trust the watch. And on days where I exercise really heavily, I'll just happen to show a larger deficit. Which, you know, I may eat most of it back, I might not. But either way, I want to maintain that deficit."
- 2026-12-29 Connor, on the structure of the screens: "yes. One caveat is that this should be somethign the user can enable, and I think all five (six?) tabs need to be re-named considerign this new direction. And the user shoudl not see this tab if they haven't set it up, this is pretty niche. Same for the "meal" button and all these other sparky integrations".
- 2026-12-29 Connor, on the tab names: "should Now be Home?", then, to Home, Glucose, Food, Insights and Trends: "yes, use those names and draw the Food screen".
