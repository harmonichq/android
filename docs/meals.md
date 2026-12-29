# Meals from SparkyFitness (#410)

Describe meal, in Bolus and Log carbs, sends his words to his own SparkyFitness server, shows him the estimate, and saves the meal he approves there. The screens are in [design/describe-meal.md](design/describe-meal.md), and the decisions in [ADR 410](adr/adr-410-describe-meal.md).

## The order

1. `estimate`: nothing is kept in SparkyFitness, and no carbs go anywhere.
2. He approves the figures. `add` saves the meal in his diary.
3. Once SparkyFitness says it is saved, the carbs are in Carbs. If it is not saved, they are not, and he types them himself.
4. Next and Deliver, or Log, are the panels' own steps, as before. `MealEntry` has no way to the pump.

## The calls

All go to the address in Settings, over https only, with the key in the `X-API-Key` header. Redirects are not followed, so the key goes nowhere else.

| Call | For | Costs |
| --- | --- | --- |
| `POST /api/foods/estimate-food-photo` with `{"description": ""}` | Connect: whether the key is taken, and is not read-only. An empty description is refused before any model runs. | nothing |
| the same with his words | the estimate | one call of the model he set up |
| `POST /api/food-entry-meals/from-photo-estimate` | saves the meal and its foods, all or none | nothing |
| `GET /api/food-entry-meals/by-date/{day}` | after a save that failed, before it is tried again or other words are estimated: whether the first one was kept after all | nothing |

- Figures are whole numbers, as he sees them, and the meal's is their sum. What is saved is what he approved.
- An ingredient the server chose from his own foods by the same name, kept in grams, uses that food's figures and is saved as that food. Any other is saved as a new food per 100 g.
- Carbs are total carbs: fiber is not taken off.
- The meal goes by the phone's clock: 4 to 11 breakfast, 11 to 16 lunch, 16 to 22 dinner, else snacks.
- An answer with a figure missing is no estimate. Nothing is taken as 0 g.

Read from SparkyFitness's source at v1.14.1. On 2026-12-29, with Connor's go-ahead, each call was made once on the real server with a made-up meal: the key check, one estimate (7 s), one save, and the look before a second save, which found the first. A food matched from his own was not tried for real.

## The address and key

`SparkyFitnessLogin` keeps both in `sparky-fitness-login.bin` in the app's no-backup folder, encrypted with a key in the Android Keystore (`SealedFile`). They go neither to a backup nor to a new phone. Neither is logged, and a problem report removes both.
