# Meals and candy in SparkyFitness (#410, #416, #419, #427, #430, #434, #456)

Meal, on Home and in Bolus and Log carbs, is where he puts together what he is about to eat. Each food is a row: something he has eaten before, tapped or found by Claude in his words, a share of a recipe of his, a food he has saved, words his own SparkyFitness server estimates, a restaurant's dish from a food database or the web, a product by its barcode, or figures he enters himself. He approves the whole, and it is saved there once. The screens are in [design/meal.md](design/meal.md), and the decisions in [ADR 410](adr/adr-410-describe-meal.md), [ADR 419](adr/adr-419-meal.md), [ADR 434](adr/adr-434-one-row-a-food.md) and [ADR 456](adr/adr-456-saved-foods.md).

## The order

1. He adds rows, from `estimate`, `past`, `foods`, `recipes`, `library`, `product`, `Claude.sort` or his own figures. Nothing is kept in SparkyFitness, and no carbs go anywhere. While a row has no figures the meal cannot be saved.
2. He approves the figures. `add` saves all rows as one meal in his diary, at the mealtime he sees.
3. Once SparkyFitness says it is saved, the carbs are in Carbs, or from Home he says what they are for: Bolus, Log carbs or Done. If the save fails, Meal says so and a tap of its own can use them all the same.
4. Next and Deliver, or Log, are the panels' own steps, as before. `MealEntry` has no way to the pump.

## When a saved meal's carbs are offered (#419)

A saved meal whose carbs he has not used is first in Meal's list, as "Saved, carbs not used". It is offered only while all of these hold:

- He ate it less than 2 hours ago, also across midnight: when he saved it, or the time he gave. A meal he opened for an earlier day in Food is never offered. If the phone's clock has been set back to before the save, it is not offered.
- He has not tapped Deliver or Log since, for any bolus, a suggested one included. The offer ends at the tap. It comes back only when the answer is that nothing was sent or logged.
- It is known that no bolus and no carbs were recorded since. An automatic bolus does not count. One given on the pump itself does.
- The pump is connected.
- Its carbs were not changed on Food, nor any of it deleted there or put on another day, tried or done (#443). Undo on a delete does not bring the offer back. The meal is found by its name and day. The watch cannot take them either.

`NowLink.recordedSince` is that third line, and is asked again each time the carbs are about to be shown or used, with the one exception below. It sends the pump two reads, its history status and its current bolus, and waits up to 3 seconds. It says no only when the pump answered, the phone has every pump record from before the save up to the newest one, no bolus or request is running, and the carb log could be read. A record up to a minute from before the save counts as since, because the two clocks are not read closer than that. The later part of an extended bolus is let pass, if its part at once was over before the save ([ADR 324](adr/adr-324-extended-boluses.md)). Anything else is not known, and then Meal shows Done alone and he types the carbs. When he types exactly the carbs of a meal saved in the last 2 hours, other than one opened for an earlier day, in Log carbs, on the phone or the watch, they are logged and add no entry to his diary, which has the meal (#443). That holds once for each meal, and not after a bolus or a log of those carbs, nor after he changed them on Food or deleted the meal there. What Carbs needed asks for is new food and has its entry.

From Bolus or Log carbs, the first save puts the carbs in Carbs at once, without asking, if SparkyFitness answers within a minute. After a later answer, for a meal he gave another time, or a Try again, the same conditions hold: he may have dosed on the pump in between. If they do not hold, Meal shows Done alone.

When the save fails, "Meal not saved" has Use under Try again, or Bolus and Log carbs from Home (#443). The same conditions hold, counted from when he approved the meal, or from the time he gave. When they do not, Try again stands alone. The panel the carbs go to says "Not in your diary" before the meal's name. The meal stays, and Try again saves it later. If its carbs were dosed or logged by then, it shows Done alone. A bolus not sent or carbs not logged gives them back. If he goes back to change the meal while they are in Carbs, or after a bolus or carbs since, it is saved without offering any. Carbs logged this way add no entry to his diary, since the meal is still to be saved there. The watch cannot use them before the save. No category for lows is not such a failure: nothing was sent, and the meal is his to change.

A meal he left before Save, or whose save failed and SparkyFitness does not have, stands first in Meal's list as Not finished for 2 hours from its first food. A tap opens it again. Clear ends it, and so does removing its last food: what he adds then is another meal, of the day Meal was opened on, with no time given. So does anything he adds from the opening page when he had typed it. One he spoke into the watch waits on. All of this is in memory only, so it is gone when the app is killed.

## The calls

All go to the address in Settings, over https only, with the key in the `X-API-Key` header. Redirects are not followed, so the key goes nowhere else.

| Call | For | Costs |
| --- | --- | --- |
| `POST /api/foods/estimate-food-photo` with `{"description": ""}` | Connect: whether the key is taken, and is not read-only. An empty description is refused before any model runs. | nothing |
| the same with his words | the estimate | one call of the model he set up |
| `GET /api/food-entries/range/{from}/{to}` | what he ate in the last 30 days, with each entry's own figures | nothing |
| `GET /api/meals?filter=mine` | his own recipes with their foods, all in one call, each time Meal opens, beside the diary: either can fail without the other | nothing |
| `GET /api/foods/foods-paginated?foodFilter=mine&currentPage=1&itemsPerPage=1000&sortBy=name:asc` | all of his own saved foods (#456), 1000 to a page, each time Meal opens with a Claude key. One with a figure missing is left out, and so is one from a product database with 0 g of carbs, which may be a figure it does not have. Not yet tried on his server | nothing |
| `GET /api/external-providers` | which food databases he has on there, for a dish of a restaurant or maker he names (#456). Only their ids and types are read | nothing |
| `GET /api/v2/foods/search/{type}?query=&providerId=&pageSize=10` | what FatSecret, USDA and Open Food Facts list for that dish, all at once. One that fails is passed over | nothing |
| `GET /api/foods?broadMatch=true&name=` | his foods with the words he types, 0.4 s after he stops | nothing |
| `GET /api/foods/food-variants/{id}` | before a food from the diary or a search is saved: whether it still has the figures he approved | nothing |
| `PUT /api/foods/food-variants/{id}` | gives a saved food the figures he corrected in Meal (#456), after the call above and before the meal is saved | nothing |
| `GET /api/foods/barcode/{digits}` | the product with a barcode, from the foods saved there (his own and his family's), the barcode provider he set there, or Open Food Facts. At most 60 a minute, SparkyFitness's own limit | nothing |
| `GET /api/daily-summary?date=` | a day's food for Food and for what Meal says is left (#431), below | nothing |
| `GET /api/daily-summary/range?startDate=&endDate=` | the calories of up to 366 days, for the dots of Food's calendar (#443), below | nothing |
| `PUT /api/food-entries/{id}` | corrects a food in the diary (#431), below | nothing |
| `GET /api/meal-types`, then `POST /api/food-entries/move` | puts a food or a saved meal under another mealtime or on another day | nothing |
| `PUT /api/food-entries/{id}`, `PUT /api/food-entry-meals/{id}`, with `entry_time` alone | gives a food or a saved meal another time of day | nothing |
| `DELETE /api/food-entries/{id}`, `DELETE /api/food-entry-meals/{id}` | deletes a food, or a saved meal with its foods | nothing |
| `GET /api/food-entry-meals/{id}` | after a food of a saved meal is deleted: whether the meal has any left | nothing |
| `POST /api/food-entry-meals/from-photo-estimate` | saves the meal and its foods, all or none | nothing |
| `GET /api/food-entry-meals/by-date/{day}` | after a save that failed, before it is tried again or another meal is started: whether the first one was kept after all. Also the names of a day's saved meals on Food, only on a day with one, and of past meals: a day is asked for while it has a meal to offer with no name yet, so once while the app runs, or again when its call failed | nothing |

- Figures are whole numbers, as he sees them, and the meal's is their sum. What is saved is what he approved.
- An estimate is one row and one food in his diary, under his name for it (#434). Its figures are the sums of its ingredients' whole figures, and its amount is their grams together. Another nutrient is saved only when every ingredient lists it. A tap on the row shows the ingredients, each to change or remove.
- He can have some of an estimated food (#443): each ingredient's amount and figures are taken times the share, rounded once each, from the whole ones the estimate gave or he typed.
- A single ingredient the server chose from his own foods by the same name, kept in grams, uses that food's figures, and is saved as that food when he calls it by its name. When he named a restaurant or maker, that food has to be of the same one (#456). Any other is saved as a new food, per 100 g or, in another unit, per amount eaten.
- A new food is saved with the restaurant or maker he named for it as its brand (#456).
- A new food is saved as an estimate (`ai_confidence`) only when its figures are a model's: SparkyFitness's estimate or one from the web, or when it cannot be told that they are not. The diary and the recipes do not say whether a food's figures were estimated, so a food of a past meal under another name and every share of a recipe count as estimates. A food from a food database, a scanned one and one he typed the figures of do not (#456).
- Every description he typed is saved with the meal, within 1000 characters, as its description (SparkyFitness puts long ones in its notes). The words that found a past meal are not, nor those for one that was not found, nor those Claude gave no answer for and he filled in himself: tomorrow "same as lunch yesterday" would find this meal by them. Those the past meal was saved with are. So the same words find it again, whatever the model named it.
- Meal opens with at most three past meals, all logged under the mealtime at its top. Yesterday's is first and is all he had then; it is not there when some of it cannot be offered. The rest are what he had on most of the last 10 days with something under that mealtime, then the last eaten.
- Matches, while he types, has all of the last 30 days, with one line for the same meal, which is the same name: a dish estimated anew has other figures each time (#443). The line gives the last one he ate. A saved food is one line for the same name, serving and carbs. First is what he ate most often within 2 hours of the present time of day, also across midnight, then the last eaten. A meal the diary has no time for counts only as last eaten.
- The same words, added again before the meal is saved, bring back the answer already paid for. Claude's is used again only on the same day and while his diary is the same.
- A meal has 25 foods at most, SparkyFitness's own limit.
- A saved food is found by its name or its brand.
- Restaurants' published menus are kept in [`restaurants/`](../restaurants/README.md), and a script loads them into SparkyFitness as saved foods (#473).
- A past meal is found by its name, its ingredients, those words, or when he ate it ("lunch yesterday"). Every word he types must start one of them. This is not a reading of the sentence: "same as lunch yesterday" finds nothing in Matches. Add gives it to Claude, below.
- **A figure he corrects of a saved food** goes to that food, for its own serving, just before the meal is saved. It is then no estimate there any more. If that fails, the meal is not saved. A food that is gone, in another unit now or not his is saved as a new food with his figures, and so is one he gives another name. Changing only the amount corrects nothing (#456).
- SparkyFitness logs a food with the figures it has now. When a food from the diary has changed or is gone, the figures he approved are saved as a new food.
- A past entry with a figure missing is not offered. Nor is one whose amount is in another unit than its serving, such as 2 cups by a serving of 100 g, which SparkyFitness can keep: its source has no way to compare them, and the figures would be wrong.
- The names of days, and the foods checked before a save, are asked for 6 at a time (#443). When one fails no more are begun. The meals read by then are offered, with why the others are not.
- An API key may make 100 calls a minute, SparkyFitness's own limit.
- Carbs are total carbs: fiber is not taken off.
- The mealtime is his pick, else the one his words named to Claude, else Blood sugar when Meal was opened from Log carbs (#427), else that of the time he ate: 4 to 11 breakfast, 11 to 16 lunch, 16 to 22 dinner, else snack.
- He ate now, unless he gives a time, or opens Meal on an earlier day in Food (#443). The meal is saved with that day and time, and a try again looks for it there. The carbs of a meal opened for an earlier day are never offered. With a time given today, the 2 hours and what was recorded since both count from that time, and Bolus gets the carbs only after that look, never at once.
- An answer with a figure missing is no estimate. Nothing is taken as 0 g.

Read from SparkyFitness's source at v1.14.1. On 2026-12-29, with Connor's go-ahead, these calls were made once on the real server with a made-up meal: the key check, one estimate (7 s), one save, and the look before a second save, which found the first. That save had no description, and each of its foods was new, in grams and per 100 g.

**Not tried on the real server**, only read from the source and tested against a fake one: the call for his recipes, and a save of a share of one; the barcode call; a food matched from his own; the three calls for past meals and foods (#416); and what #416 adds to a save, which are the description, a food the diary already has, and a new food in another unit than grams with a serving other than 100. Nor were the call for all of his saved foods, the correction of one, and the two calls for the food databases (#456). The save refuses a field it does not know. Its schema at v1.14.1 (`foodPhotoLogRequestSchema`) has `description`, up to 1000 characters, and takes any serving above 0 in any unit.

## A day's food (#431)

Food, and the line at the top of Meal, show one day of his diary. The screens are in [design/food.md](design/food.md), and the decisions in [ADR 431](adr/adr-431-food.md). Harmonic works out no goal and no burn. Every figure is SparkyFitness's own, by the settings he has there, and none reaches a dose.

| On screen | In the answer |
| --- | --- |
| Eaten | `calorieBalance.eaten`, supplements with calories included |
| Left, or over | `calorieBalance.remaining` |
| Goal | eaten plus left, so that the three always add up |
| Burn, estimated or burned | `calorieBalance.maintenance.calories`, the whole day's. Left out by SparkyFitness when it knows none, and then a dash. `calorieBalance.burned` is another figure and is not used |
| Deficit | `calorieBalance.maintenance.remaining`. It is rounded by itself, so it can be 1 off burn less eaten |
| Goals for protein, carbs and fat | `adjustedGoals`, or `goals` when that is null |
| Meals and foods | `foodEntries`, in his order. What he ate of a figure is the figure times `quantity` over `serving_size` |

- The grams on the dials and the meals are the foods' own sum. A figure a food lacks is a dash and adds nothing.
- A bar splits calories by 4 a gram of protein and carbs and 9 of fat.
- A day is read when Food is opened, when the app comes back to it, when another day is chosen, and after a meal is saved, a candy written or a food changed. Meal reads today each time it opens. There is no timer. The day before the one on screen is read after it, for a swipe, unless it is held already.
- The calendar's dots come from one call for each year that comes into view, each time the calendar opens. It gives the same figures for each day, without its meals. A day has a dot when `eaten` is over 0.
- The figures are kept in memory only. Disconnecting forgets them.

**Changing it.** A tap on a food or a saved meal opens it. What he changes there is changed in SparkyFitness only, never the carbs in Harmonic. If Meal still offers that meal's carbs, a change to them ends the offer.

- **Correcting** sends the amount with the entry's own name, brand, serving and figures for a serving, fiber among them. With the amount alone SparkyFitness would take what the food has now. A figure he typed is sent as the figure for a serving that makes the entry come to it. Nutrients the app does not show become the food's present ones.
- **Moving** puts it under another mealtime, on another day, or both in one call, and keeps every figure. The mealtime is his first category with its name. A food inside a saved meal cannot be moved by itself.
- **Another time** of a saved meal is the meal's own. Its foods keep theirs in SparkyFitness, because foods sent with it would be made again.
- **A share of a saved meal** corrects each of its foods to that share of the amount it had when he opened it. Sent again after a failure it is the same, not a share of a share.
- **Deleting** the last food of a saved meal deletes the meal, which SparkyFitness would keep empty. The app asks what is left in the meal first, so a food added to it since is not lost. An entry that is already gone counts as deleted. SparkyFitness is asked 10 seconds after the tap, once Undo is over. A second delete sends the first at once.
- **Eat again** changes nothing in SparkyFitness. It puts the foods of a saved meal in Meal's rows, as a tap on a past meal in Meal's list does, and Meal saves them as a new meal.
- **When a change fails** it may have been made all the same, so Save sends all of it again. The end is the same. SparkyFitness moves an entry only from the day it is on, so before a move to a third day the failed one goes again.

It is read from the source at v1.14.1 and tested against a fake server. **None of it was tried on the real server.**

## Spoken into the watch (#430)

He says what he is about to eat into the watch, and Meal works it out as a sentence he typed. The screens are in [design/watch-meal.md](design/watch-meal.md), and the decisions in [ADR 430](adr/adr-430-spoken-meal.md).

1. **The sound** comes in pieces while he talks (`sound`, Ogg Opus, 16 kHz, one channel). `WatchSound` in `harmonic-watch` decodes each as it comes. It is held in memory only: no file has it, no log says what was in it, and it is let go once it is read, when he drops it or starts another, or when its end has not come after two and a half minutes. With a piece missing nothing was heard. The phone is kept awake from the first piece until the meal has gone to the watch, four minutes at most.
2. **Who reads it:** a speech recognizer on the phone, handed the recording in place of the microphone (`AndroidRecognizer`). The one that works on the phone itself is first. If that gives nothing, Android's default one reads it again from the beginning, and that one may send the sound to its maker. Words from one that did not read the whole recording, or failed partway, do not count. One that takes none of it within ten seconds is given up, since it may be listening to the microphone. Harmonic never opens the phone's microphone.
3. **The meal** is worked out as after Add (`SpokenMeals`), in a meal of its own. It stands in Meal as Not finished, in place of an earlier spoken one. A meal he typed and left has a place of its own: Meal shows the one he started last, and the other once that is saved, cleared, opened again or two hours old. The foods go to the watch in Meal's order with Meal's line under each. Claude and SparkyFitness get his words as if he had typed them, and never the sound.
4. **Bolus or Log carbs on the watch** saves it first, if its foods, name and mealtime are still as they were sent, and he has given it no other time on the phone (#443). A try again asks SparkyFitness first whether it has it. A meal he has open on the phone becomes Not finished, in the place of its kind, typed or spoken. The mealtime is the one his words named, or else the clock's when it was worked out.
5. **Its carbs are used once.** Deliver and Log carbs on the watch, and Deliver, Log and Try again on the phone, take them from the same place. Whoever is second gets nothing: the watch says so, and the phone's panel closes. A bolus not sent or carbs not logged gives them back. Logged on the watch, they are one entry in the carb log. The diary has them as the meal.

**What it needs:** Android 13, SparkyFitness set up, the microphone allowed, and Harmonic opened once since it last started. Android's prompt for the microphone comes once, when Harmonic is opened with SparkyFitness set up, and once more after he tapped the watch's microphone while the phone's was off (`askMic`). `ListeningService` then keeps the leave to listen while the screens are closed, under the pump service's notification. If Android refuses it, only this stops working.

**When the microphone is taken back** while the pump service runs, Android ends the app. Seen on an emulator (Android 17, no pump paired) with the screen off: Android started the pump service again by itself after one second, and it was in the foreground within two. `ListeningService` stays down, and `speak` says `mic`. An "Only this time" leave did not run out in five minutes with the screen off, nor when the app was crashed and the pump service started again: Android counts a foreground service as use.

## The record of each meal (#453)

The phone keeps what a later model would need and nothing else has: which bolus or carb entry a meal fed, where each figure came from, which earlier meal it repeats, and when he ate. Nothing reads it yet. The decisions are in [ADR 453](adr/adr-453-meal-record.md).

It is `files/harmonic-meals/runs.jsonl`, one JSON line for each event (`MealRecord`). It moves to a new phone with the app's other files. Every line has its `kind`, the `meal` (Harmonic's own id, made at the first Save) and `t`, when it was.

| `kind` | When | What else it has |
| --- | --- | --- |
| `approved` | he taps Save, or Bolus or Log carbs on the watch | `ate`, `name`, `mealtime` and `foods` |
| `inDiary` | SparkyFitness has it, at once or after Try again | `diary`, its id there, if SparkyFitness gave one |
| `fed` | a bolus or a log with its carbs, unless it is known that nothing was sent or logged | `to` (`bolus` or `carbs`), `request`, `entry`, `carbs`, `sent` and `typed` |

- **A food** has its name, amount, unit and figures, and `from`: `estimate`, `barcode`, `saved food`, `past meal`, `recipe`, `database`, `web estimate`, or `own` once he gave the figures himself. `barcode`, `recipe` (its name) and `pastMeal` (that meal's id in his diary) stay when he changes a figure. An estimate of several ingredients has them in `parts`. `estimate` is what the model said, and is there only when the figures are others now.
- **From a meal to its insulin:** `request` is the id in the log of requests (`harmonic-bolus/requests.log`), which has the pump's own bolus id. Carbs logged on the phone have `entry`, their row in `carb_entries`. After a [restore](adr/adr-452-drive-backup.md) that row can be a later entry, so check its `created_at` against the line's `t`. Those logged on the watch have their `request` in the log of requests.
- **`carbs` and `sent`:** the meal's own carbs, and all the carbs of the bolus or the log. They differ when two meals went together, or when he typed another number over the meal's.
- **`typed`** is true when Carbs never held the meal's and he typed exactly its grams.

A meal has no `fed` line in these cases:

- He changed its carbs to 0, or logged candy in their place.
- He typed another number on the watch. Its message then names no meal.
- He dosed on the pump itself.

A line is also lost when the app is killed at that moment or the phone is full. A Save refused because he has no category for lows leaves an `approved` line with nothing after it, and his next Save is a new meal. When a save fails, he doses with Use, goes Back and saves anew, the record has two meals with nothing that joins them. What he corrects later on Food is only in SparkyFitness.

## Candy and what he logs (#427)

Log carbs counts candy, and everything logged there, on Carbs needed or on the watch is also written to his food diary, under his own meal category for lows. The screens are in [design/candy.md](design/candy.md), and the decisions in [ADR 427](adr/adr-427-candy.md).

- **Harmonic comes first.** The carbs go in the carb log. Then the entry goes on a waiting list, a file on the phone, and Log is answered. SparkyFitness is never waited for.
- **The waiting list** (`Diary`) is tried at once, at each later log, when the app starts, when the SparkyFitness page is opened, and by itself after 1 minute, 2, 4 and so on, up to an hour apart. An entry leaves it only when SparkyFitness says it has it. One that fails holds back no other. Nothing goes on it while SparkyFitness is not set up.
- **An entry is written once.** SparkyFitness takes an id with an entry and gives back the first one when it comes again. The id is made from the log's own.
- **The category** is his first whose name contains "blood sugar", in any case. With none, entries wait, the page says Not found, and Meal does not offer Blood sugar.
- **The amount** in Harmonic is the count times the carbs of one, to the nearest whole gram. The diary gets the count and the candy's own figures, so 12 at 0.9 g are 11 g in Harmonic and 10.8 g there.
- **Plain grams** are a food named Carbs, 100 g with 100 g of carbs and 400 calories, made there the first time.
- **A candy** (`Candies`, a file on the phone) is one of his foods there or a new one, made the first time it is logged. Changing its name or figures changes the entries from then on and never the food. If the food is gone, it is made again.
- **A saved meal's carbs** add no entry: the meal is there already, also when he [types them himself](#when-a-saved-meals-carbs-are-offered-419). Another number in the box is his own and is written.
- **Changing or removing** carbs in Harmonic does not change the diary.

If the app is killed between the carb log and the waiting list, the carbs are in Harmonic and the entry is not in SparkyFitness.

| Call | For |
| --- | --- |
| `GET /api/meal-types` | his categories, before each entry and when the page opens |
| `POST /api/foods` with a `client_id` | a food he does not have there: a new candy, or Carbs |
| `POST /api/food-entries` with a `client_id` | the entry: food, amount, category, time, and the candy's own name and figures |

None costs anything. They are read from the source at v1.14.1 and tested against a fake server. **None was tried on the real server.**

The watch gets the candies in its `state` message as `candies`, each an id, a name and the thousandths of a gram of carbs in one. Its `carbs` message may carry `candy` and `count` beside `grams`. The grams are what Harmonic logs. A candy the phone no longer has is written as Carbs.

## Recipes (#419)

He makes his recipes in SparkyFitness. Meal reads them and takes a share of one.

- **The whole** is the sum of the recipe's foods, each worked out from its own figures and amount, and is not rounded. **A share** is that times the share, rounded once, at the end. So 1/8 of 99.6 g of carbs is 12 g.
- **A recipe that was not split** makes 1 serving, the whole batch, so Meal asks how much of the whole recipe. One that makes more asks how many servings. More than there is of it cannot be added.
- **Not offered:** a recipe with no foods, with a food whose figure is missing or whose amount is in no unit or another than its serving's, with another recipe in it, or with a number of servings that is not above 0. A share would be of the wrong whole.
- **It is saved** as one new food under the recipe's name, with the figures he approved and the unit "recipe" or "serving", never g: 0.125 recipe. It reads back from the diary as "1/8 of the recipe".
- **He finds one by typing its name** or one of its foods, or by naming it in a sentence. Nothing lists them as Meal opens (#472). "Cooked yesterday" goes by the day he entered the recipe, since SparkyFitness has no day it was cooked. A recipe made again keeps its first day.
- A nutrient beyond the four, such as fiber, goes with the share only when every food of the recipe lists it.

A scanned product goes the same way: How much asks for a count of what its label counts, or else for servings, and works the figures out from the product's own. Other takes a fraction, a mixed number or a decimal. Anything else is no amount.

## Barcodes (#419)

The barcode mark opens Google Play services' own scanner (`play-services-code-scanner`), a screen of theirs. It reads EAN-8, EAN-13, UPC-A, UPC-E and ITF, and gives the app the number and no picture. The app needs no camera permission for it. Google's library sends Google figures about its own use, and adds the permission to see whether the phone is online (`ACCESS_NETWORK_STATE`), which Android grants without asking. The manifest asks Google Play to fetch the scanner when the app is installed. An app installed over ADB may get it only at the first tap, which then says Scanner not ready.

8, 12, 13 or 14 digits typed in the box are looked up too. Any other number is words.

SparkyFitness answers 0 for a figure it does not have, so its answer is not taken as it stands (`SparkyFitness.product`):

- **From Open Food Facts,** a figure counts only when the product itself, which comes with the answer, lists it per 100 g, or per serving with the serving's size. Calories may be listed in kJ.
- **From any other outside source,** carbs of 0 count as not listed. A food that truly has none, such as water, then needs his 0. Those sources' other figures are not checked.
- **From the foods saved in SparkyFitness,** his own and those his family shares with him, the figures are as saved. Carbs of 0 count only in a food made by hand: one that came from a product database, or was imported from one, may hold the 0 of a figure that was never listed.
- **A figure that is not listed** leaves the row with no figures: "No carbs listed", or the same for calories, protein or fat. Its panel has the others in and that one empty.
- **The amount** is the product's serving, in g or ml. When Open Food Facts also counts it, Meal asks how many bars, and the row says both, "1 bar, 40 g". It is saved as 1 bar. With a count that covers several, such as 2 slices, it asks for slices, and 2 slices are one serving. With none it asks how many servings, and says how many g or ml one is. Once he has said, a tap on the row opens the food's panel, with its amount and four figures to correct. Another amount there takes the figures along, those he corrected too. A unit of more than 16 letters is left out, and the amount is then in g or ml. One that states none says "No amount": its figures are for 100 g or ml, and are worked out from the amount he gives. A figure he types before the amount is for that amount. It goes with a later one: one typed over the first, or given after he has left the field. Keys he rubs out before that only correct the first.
- **A very small serving is less exact.** SparkyFitness rounds carbs, protein and fat to 0.1 g a serving, so a figure for many small servings can be off by a gram or so.
- **UK and EU products have their fiber added to the carbs** by SparkyFitness, since labels there leave it out. So the carbs can be over the label's.

## "Same as lunch yesterday" (#416)

What SparkyFitness offers for a sentence that points at a past meal, read from its source at v1.14.1:

- **Its estimator cannot.** `estimate-food-photo` gets the description and nothing of the diary. Its prompt says that the description is the only source of information. Harmonic could put yesterday's meals into the description, but the model would estimate their figures afresh.
- **Its chat can read the diary**, with tools for the diary and for food search (`POST /api/chat`). It answers in prose, not in figures by ingredient, and the same tools can write to the diary, before he approves anything. So it does not fit Meal.
- **Its diary can be read by day**, with each meal's type, name and figures and no model. That is enough for picking lunch yesterday from the list, or finding it with the words "lunch yesterday". It is what the app does.

To take the whole sentence, something has to turn it into a day and a meal. That is either fixed rules for a few phrasings, or a model call of Harmonic's own. Connor chose the second ("AI call", 2026-12-29).

## Claude (#419, #456)

With a Claude API key in Settings, Add sends his words to Claude first (`Claude.sort`). It says which part of them is a meal he has eaten before, a recipe of his or a food he has saved, how much of it he has, and how he changes it. It gives no carbs or other figure of these. The app works those out from SparkyFitness's:

- **A past meal** becomes rows with the diary's own figures. "Lunch yesterday" is all he had at that mealtime, also when he logged it food by food. "The soup from Monday" is that alone.
- **"My usual"** means the meal he had most often of those that fit, and the latest of the same.
- **A recipe,** or some of one, becomes a row with the recipe's figures ("1/4 of the recipe, cooked yesterday"). A share of something he made means the recipe, and not a helping of it in his diary, unless he names that meal.
- **A food he has saved** is used whenever it is what he names, in other words too, with its own figures scaled to the amount. No estimate is asked for. When he names a restaurant, the food has to be of that one. A meal he points back at, and a recipe, come first.
- **Not every saved food goes with his words** (#471). Whole menus are saved under their restaurants, and each sentence would pay for all of them. SparkyFitness keeps no source for a food typed in there, and a loaded menu looks the same. Such a food with a brand goes only when its id is in his diary of the last 30 days. Of the others Claude gets the names of the restaurants and makers alone. Foods with no brand, and those from a barcode, a database or Meal itself, always go. When he names one of those restaurants, in whatever spelling, Claude says which it is, and [the look-up](#a-dish-looked-up-456) has the foods he has saved under that name. **The limits:** a food he typed in with its maker, has not eaten in 30 days and names without the maker is not matched. It is under Matches as he types. A restaurant saved under two spellings is two to the app: the look-up has only the foods under the one Claude picked.
- **A dish that many restaurants have,** such as a medium fry, is new food when he names no restaurant. It is not taken from the one restaurant whose fry he has saved.
- **How much of a saved food** is a weight or measure in the food's own unit: what he says, else what the diary has for one of it, else Claude's guess at what one is. A guessed amount says "unsure" until he gives one himself.
- **A restaurant or maker he names once** goes for every food it covers. "Burger Barn spicy deluxe, half a medium fry" is two foods of Burger Barn. Each estimate is asked for with it, the row leaves it out of the name, and the new food is saved with it.
- **An amount** of a past meal, of one food in it or of a recipe is a number from Claude, which reads "one and a half", "all but a quarter" and "x3". It has one of three kinds (`Much`):
  - *Servings.* Of a recipe they go by those it makes. "1/4 serving" of one that makes 6 is 1/24 of it, and of one he did not split a quarter of the batch.
  - *A share* is of the whole recipe, or of every food of a past meal.
  - *A weight or measure* counts for one food of a past meal, in that food's own unit. Grams, kilograms, ounces and pounds convert into each other. Volumes convert into nothing.
- **One food's own amount,** as in "yesterday's lunch with half the rice", stands in place of the amount of the meal for that food.
- **A food left out of a past meal, or swapped for another,** is gone from the rows and stands under them after "Left out". The new food is a row like any other. It can be a recipe or a past meal, with that one's figures and an amount of its own. A share of the meal is of the foods he kept, and does not change the new one.
- **No amount** is what a row says only when the figures cannot be worked out: a measure in a unit that does not convert to the food's, anything but a measure of a saved food, a measure of a recipe or of a past meal with several foods, servings of a food that is not counted in servings, more servings than the recipe makes, or a recipe with no amount said. For a past meal he gives each food's amount in its panel, and for a recipe he picks a share.
- **Another amount of a past meal** says how much of it that is: "75 g, 1/2 of yesterday’s", or in percent when it is no simple fraction.
- **A past meal or a recipe that is not there** is a row that says Not found. So is a recipe that is [not offered](#recipes-419). It is estimated only when he taps Estimate on it, which sends those words to SparkyFitness. So is a whole mealtime when something he had then is not offered, since a figure or a name of it is missing: the rest would look like all of it.
- **Other food,** a new one in a swap too, goes to SparkyFitness, each food he names as an estimate of its own (or is looked up, [below](#a-dish-looked-up-456), when he names its restaurant or maker) and all of them at the same time. Claude also says what he calls it, without the amount: "turkey sandwich" for "a turkey sandwich with cheddar and mayo". A dish he describes with what is in it is one food. Without a Claude key all he typed is one food.
- **Words that name no food,** such as "dinner today was", are left out.
- **The mealtime of today**, when his words name it, is used unless he has picked one.

With no key, all words go to SparkyFitness, as before.

**What Anthropic gets,** once for each Add (a look-up sends [less](#a-dish-looked-up-456)): his words, the day and time, and for each meal of the last 30 days its name, foods, amounts, the words he used, day, time and mealtime, and whether something he had at that mealtime is missing. For each of his recipes, however old, it gets the name, the day he entered it, how many servings it makes, and its foods with their amounts; of one that is not offered, only the name. For each food he has saved it gets the name, brand and serving, but of a food typed in with a brand that he has not eaten in 30 days only the brand. It gets no carbs or other figure, no id, address or key of SparkyFitness's, and nothing about glucose or insulin. Amounts are sent as the app words them. One counted in servings or as a share of a recipe is in fractions, "1/2 serving" where it used to be "0.5 serving", so that is what Claude reads for such a diary entry. An added barcode or a tap in the list sends nothing.

**What the app checks** of an answer is short, since Claude's reading of his words is trusted ([ADR 419](adr/adr-419-meal.md), 16):

- It has the shape the app asks for, which has no place for carbs or another figure.
- Every number in it stands for something that was sent. A past meal, a recipe or a saved food that was not is Not found. A food has to be one of the meal its part points at.
- No past meal is in it twice, and no food is changed twice, such as both left out and swapped.
- An amount is a number above 0, and a share is 1 at most.
- A figure SparkyFitness does not have keeps Save dark, and is never 0.

Any other answer is a failed one, as is one that stopped early or was refused. A failed answer is a row that says "Can't reach Claude" or "Claude refused the key", with Try again and Estimate. Nothing is asked twice unless he taps, and his words are estimated only when he taps Estimate (#443). The food then goes by SparkyFitness's name, and his words are not saved with it, since they may point at another meal. When the diary, his recipes or his saved foods cannot be read, Claude is not asked, and the row says why with the same two buttons.

**What the app does not check** is whether Claude read him right: the meal, recipe or food it picked, the amount, or a part of his words it passed over. Each row says which meal or recipe it is from and how much of it, or its panel does while it has no amount. Left out names what is gone. He approves the rows before anything is saved. For words such as "a bit less" the amount is Claude's guess, and the row says what it took them for.

| Call | For | Costs |
| --- | --- | --- |
| `GET /v1/models/claude-opus-5-6` | Connect: whether the key is taken | nothing |
| `POST /v1/messages` | sorting his words | tokens: $4 per million in, $20 per million out |
| `POST /v1/messages` with web search and web fetch | looking up one dish (#456), below | the same, and $10 per 1,000 searches |

Both go to `https://api.anthropic.com` alone, with the key in the `x-api-key` header, and redirects are not followed. The request for his words asks for effort low, at most 8000 tokens and an answer by a JSON schema, and waits 60 s. If Claude's safety check stops it, Anthropic may have another model answer (`fallbacks`, a beta). It does not for every reason: never for `general_harms` or `reasoning_extraction`, and a request with a schema may get none. A request that stays stopped is a failed answer. Confirmed in Anthropic's documentation on 2026-12-29: the model, its prices, the headers, that thinking cannot be turned off, and that the model needs an account whose data may be kept for 30 days. An account without that is refused, and the row says Can't reach Claude. Whether Connect already refuses it is not known.

**Not measured:** the tokens and the time of a real call, and how well Claude picks. No real call has been made, so it is not confirmed either that Anthropic takes this exact request, or that the call for Connect may carry the header of the `fallbacks` beta.

### A dish looked up (#456)

A food that Claude sorted out with a restaurant or maker, and that is none of the saved foods it was given, is looked up (`Claude.look`):

1. SparkyFitness is asked which food databases he has on, and FatSecret, USDA and Open Food Facts among them are searched for the restaurant and the dish. The search has the dish's plain name on the menu, which Claude gives as it sorts the words: "with grilled peppers" or "no onion" is not in it. His own name for the food stays. A serving with no carbs or calories, or 0 of them, is left out.
2. Claude gets the foods he has saved under that restaurant's name, and then what they list (#471). If one he has saved is that menu item, it is that saved food, with its own name and figures, and the row says "saved food". Its amount says "unsure" when Claude had to guess what one weighs. When his saved foods cannot be read, nothing is looked up, and the row says why with Try again and Estimate. If one is that menu item, Claude says which and how much he has, and the app scales the database's figures. Something small he adds or leaves off, such as peppers or onion, does not change that, and its figures are not in the row. A change that plainly changes the figures, such as an extra patty or no bun, sends it to the web. The row says "from FatSecret".
3. Else Claude searches the web. It asks for effort high, and each request allows 10 searches and 15 pages (#471). A long look-up can stop on the way and go on in up to 8 more requests, and whether the 10 and 15 hold across them is not known, so they are no firm limit. It is told to look for the restaurant's own menu, nutrition page or ordering page first, and a PDF that one links to, and to use the calories there as published (#469). The published figure is for the whole dish as served: bread or a side that the menu lists apart is not added to it (Connor, 2027-01-01). What he himself adds or leaves off and plainly changes the figures, such as "no bun" or "double rice", is added or taken off. Of a dish listed as a side and as a dish of its own, it takes the one he names, else it gives both. When they come without carbs, as on most menus, Claude estimates the carbs, protein and fat to fit that dish at those calories, less those from alcohol in a drink, and the source says "Its own calories, carbs estimated". Only when the restaurant publishes no calories for the dish does it go by comparable dishes. It answers with one order's amount and figures, and at most 3 pages it took figures from. The app keeps only the pages that Anthropic's web fetch returned in that look-up, and drops an address that Claude only typed or only saw in search results. The row says "web estimate", or "unsure" in its place (4). Its panel lists the pages under Sources, and opens them in the browser. With no page left it has no Sources, and the figures stand.
4. An estimate from the web is checked cold (#471). A second request has his words, the dish, the restaurant and the addresses of the pages that were read. It is told nothing of the first answer, nor that there was one. The app compares the two for what he has: they agree when the calories are within 5% and the carbs within 5 g or 15%, whichever is more. Then the first answer stands. When they differ, a third request gets both answers and the pages and decides, and the row says "unsure". When the check or the third request fails, the first answer stands, and the row says "unsure". No figure is an average of two. On the row "unsure" stands in place of "web estimate", and the panel still has the pages under Sources. It goes when he changes a figure or the amount. It is not saved with the food: the next time the row says "saved estimate", also when the two looks differed. A food from a database or of his own is not checked.

- **Which dish (#471):** when his words fit two or three of the restaurant's dishes about as well, or one dish in several sizes and he said none, Claude works out each. They are all from the web, from one database or saved ones. Dishes from the web are checked together, and the check gets the menu's names of them and no figure. When two are more than 5 g of carbs or 10% of the calories apart, for what he has, the row says "Which one? 2 dishes fit" or "Which size?", with no figures, and Save is dark until he taps one. Else Meal takes the best fit. On the watch the food has no carbs, and he chooses on the phone. See `docs/design/meal-which.md`.
- **Which dish it took:** when his words fit more than one of the restaurant's dishes, or none exactly, the row has the menu's own name for the one Claude took, in place of his, and the food is saved by that name. A wrong one is then seen before he approves. When his words plainly mean one dish, his name for it stays (#469).
- **What Anthropic gets:** the words for that dish, its name and restaurant, and the database, name, brand and serving of each food listed, and of each food saved under the brand name Claude picked. It gets no figure of theirs, nothing of his diary, and nothing about glucose or insulin. What Claude searches for goes to the web search Anthropic uses.
- **What the app checks:** the shape of the answer, that a food picked was listed, that each figure is a number from 0 to 10,000 and each amount above 0, and that a page is https and was fetched. It cannot tell whether the figures are right, or whether a page says what Claude says. Two looks can make the same mistake. A page that only says it is gone can count as fetched: Claude is told not to list one.
- **The wait** is 5 minutes at most for the look-up, then the row says "Can't reach Claude", with Try again and Estimate. The check takes up to 3 minutes more, and a third request up to 3 more. The same dish is looked up once in a meal. A failed look-up can cost money too, and so does Try again.
- **Nothing found on the web** is for words Claude can make no food of. He fills in the numbers, or taps Estimate, which asks SparkyFitness.
- **Web search must be on** in the Claude Console. When it is off, the row says so.
- **With no Claude key,** or for food with no restaurant, SparkyFitness estimates as before.
- **On the watch** a dish is looked up in the same way. Whether the watch waits long enough has not been checked.

**Not tried:** no real look-up has been made. The request is from Anthropic's documentation of 2026-12-30 and the calls for the databases from SparkyFitness's source, and both are tested against a fake server. By the list prices a look-up should cost about 40 cents to $1, its check 20 to 50 cents more, and a third request 20 to 50 cents more. Those are estimates too, and a request at its limits costs more. One that ends with a food he has saved or a database lists runs at the same settings, and is not checked.

## The address and keys

`SparkyFitnessLogin` keeps both in `sparky-fitness-login.bin` in the app's no-backup folder, encrypted with a key in the Android Keystore (`SealedFile`). They go neither to a backup nor to a new phone. Neither is logged, and a problem report removes both. `ClaudeKey` keeps the Claude key in the same way, in `claude-key.bin`.
