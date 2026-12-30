# Food (#431) — design lock
Status: draft. The structure is being settled; nothing is drawn
Embodiment: shipped (revise). It amends [harmonic-app.md](harmonic-app.md) on the tab bar, Devices and Settings
Stack: Jetpack Compose with the app's own components. Frames: 360 x 780 dp, dark, normal text size

**What it is for.** Connor decides what he can still eat today: for dinner, for snacks, and after what he has burned.

What SparkyFitness serves for it was read from its source at v1.14.1. Harmonic shows the server's own `remaining` and works out none of its own.

## Navigation
- Tabs: Now, Day, Food, Insights, Overview. "Food" is a working name (design).
- Devices — opened from Settings, its first row. Tapping the reading or "Pump not connected" on Now still opens it.
- The red "!" for a pump alert or a pump that is not connected goes from the Devices tab to the gear.

## How the calories work
All of it is SparkyFitness's own, by the settings he has there. Harmonic adds no rule of its own.
- **Goal** follows the watch: the day's burn less the cut he set. A day with more exercise has a higher goal.
- **Remaining** is the goal less what he ate.
- **A meal's budget** is its share of the day's goal, so it moves with the goal, and the budgets add up to the day.
- **Deficit** is the day's burn less what he ate. Beside it stands the deficit he aims at, the burn less the goal.
- **While the day runs** the burn is SparkyFitness's estimate for the whole day: resting, workouts so far, and the larger of his other activity so far and his usual. So on a quiet day the goal stays too high until the day is over.

## Screens (not approved)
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
