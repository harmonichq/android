# Meals from SparkyFitness (#410, #416)

Describe meal, in Bolus and Log carbs, sends his words to his own SparkyFitness server, shows him the estimate, and saves the meal he approves there. A meal he has eaten before needs no estimate: he picks it, and approves its own figures. The screens are in [design/describe-meal.md](design/describe-meal.md), and the decisions in [ADR 410](adr/adr-410-describe-meal.md).

## The order

1. `estimate`, or a meal from `past` or `foods`: nothing is kept in SparkyFitness, and no carbs go anywhere.
2. He approves the figures. `add` saves the meal in his diary.
3. Once SparkyFitness says it is saved, the carbs are in Carbs. If it is not saved, they are not, and he types them himself.
4. Next and Deliver, or Log, are the panels' own steps, as before. `MealEntry` has no way to the pump.

## The calls

All go to the address in Settings, over https only, with the key in the `X-API-Key` header. Redirects are not followed, so the key goes nowhere else.

| Call | For | Costs |
| --- | --- | --- |
| `POST /api/foods/estimate-food-photo` with `{"description": ""}` | Connect: whether the key is taken, and is not read-only. An empty description is refused before any model runs. | nothing |
| the same with his words | the estimate | one call of the model he set up |
| `GET /api/food-entries/range/{from}/{to}` | what he ate in the last 30 days, with each entry's own figures | nothing |
| `GET /api/foods?broadMatch=true&name=` | his foods with the words he types, 0.4 s after he stops | nothing |
| `GET /api/foods/food-variants/{id}` | before a food from the diary or a search is saved: whether it still has the figures he approved | nothing |
| `POST /api/food-entry-meals/from-photo-estimate` | saves the meal and its foods, all or none | nothing |
| `GET /api/food-entry-meals/by-date/{day}` | after a save that failed, before it is tried again or other words are estimated: whether the first one was kept after all. Also the names of past meals: a day is asked for while it has a meal to offer with no name yet, so once while the app runs, or again when its call failed | nothing |

- Figures are whole numbers, as he sees them, and the meal's is their sum. What is saved is what he approved.
- An ingredient the server chose from his own foods by the same name, kept in grams, uses that food's figures and is saved as that food. Any other is saved as a new food, per 100 g or, in another unit, per amount eaten.
- The words he typed are saved with the meal, as its description (SparkyFitness puts long ones in its notes). So the same words find it again, whatever the model named it.
- A past meal is found by its name, its ingredients, those words, or when he ate it ("lunch yesterday"). Every word he types must start one of them. This is not a reading of the sentence: "same as lunch yesterday" finds nothing.
- SparkyFitness logs a food with the figures it has now. When a food from the diary has changed or is gone, the figures he approved are saved as a new food.
- A past entry with a figure missing is not offered. Nor is one whose amount is in another unit than its serving, such as 2 cups by a serving of 100 g, which SparkyFitness can keep: its source has no way to compare them, and the figures would be wrong.
- When a day's names cannot be read, the days after it are not asked for. The meals read by then are offered, with why the others are not.
- An API key may make 100 calls a minute, SparkyFitness's own limit.
- Carbs are total carbs: fiber is not taken off.
- The meal goes by the phone's clock: 4 to 11 breakfast, 11 to 16 lunch, 16 to 22 dinner, else snacks.
- An answer with a figure missing is no estimate. Nothing is taken as 0 g.

Read from SparkyFitness's source at v1.14.1. On 2026-12-29, with Connor's go-ahead, these calls were made once on the real server with a made-up meal: the key check, one estimate (7 s), one save, and the look before a second save, which found the first. That save had no description, and each of its foods was new, in grams and per 100 g.

**Not tried on the real server**, only read from the source and tested against a fake one: a food matched from his own; the three calls for past meals and foods (#416); and what #416 adds to a save, which are the description, a food the diary already has, and a new food in another unit than grams with a serving other than 100. The save refuses a field it does not know. Its schema at v1.14.1 (`foodPhotoLogRequestSchema`) has `description`, up to 1000 characters, and takes any serving above 0 in any unit.

## "Same as lunch yesterday" (#416)

What SparkyFitness offers for a sentence that points at a past meal, read from its source at v1.14.1:

- **Its estimator cannot.** `estimate-food-photo` gets the description and nothing of the diary. Its prompt says that the description is the only source of information. Harmonic could put yesterday's meals into the description, but the model would estimate their figures afresh.
- **Its chat can read the diary**, with tools for the diary and for food search (`POST /api/chat`). It answers in prose, not in figures by ingredient, and the same tools can write to the diary, before he approves anything. So it does not fit Describe meal.
- **Its diary can be read by day**, with each meal's type, name and figures and no model. That is enough for picking lunch yesterday from the list, or finding it with the words "lunch yesterday". It is what the app does.

To take the whole sentence, something has to turn it into a day and a meal. That is either fixed rules for a few phrasings, or a model call of Harmonic's own. The second is Connor's decision and is not built.

## The address and key

`SparkyFitnessLogin` keeps both in `sparky-fitness-login.bin` in the app's no-backup folder, encrypted with a key in the Android Keystore (`SealedFile`). They go neither to a backup nor to a new phone. Neither is logged, and a problem report removes both.
