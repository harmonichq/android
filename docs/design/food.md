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

## Not in it
- A list of workouts, reports, habits, check-ins, meal plans.

## Amendments
- 2026-12-29 Connor, on the tab bar: "Yes, Food takes Devices' tab, Devices goes in Settings". He was told the cost: insulin left and battery take two taps instead of one, and the "!" is smaller on the gear.
