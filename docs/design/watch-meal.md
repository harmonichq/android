# Speak a meal into the watch (#430) — design lock
Status: locked 2026-12-30 by Connor: "Yeah, looks good. Locked." Built: the phone here, the watch in harmonichq/garmin#48
Embodiment: shipped (revise). It amends the watch's `watch-app-one-screen.md` (harmonichq/garmin) on its home screen, and [meal.md](meal.md) on "Not in it: the watch"
Stack: Monkey C on the watch, with the app's own parts. Frame: 454 px round
Pictures: `mockups/now/wm*.png`, drawn by `mockups/watch_meal.py`, which also writes `build/watch-meal-page.html` to tap through. Every food and figure is made up

**What it is for.** Connor says what he is about to eat into his watch, and decides whether the carbs are right before they reach his diary and his dose. The phone stays in his pocket.

Lines marked (design) are the design's own, for him to overrule.

## Screens
- **Home** gains one thing: a microphone under Bolus and Log carbs. (design: the place)
- **Listening** owns when to talk and when to stop.
- **Working** owns the wait while the phone works the meal out.
- **The meal** owns the figures: total carbs, the words the phone heard, each food with its amount and carbs, what was left out, and Bolus and Log carbs. It changes no food.
- **Dose, Logged, Not logged** are the shipped screens.
- **On the phone,** Meal owns every correction. There is no new screen there.

## Flow
1. **He taps the microphone.** The watch needs about 3 seconds before it has any sound. It says Starting until the first sound has come, then buzzes once and says Talk now. (design: the buzz) Words spoken before that may be lost. (`wm3`, `wm4`)
2. **He talks,** then taps Done. It ends by itself after 60 seconds, which the ring counts, and buzzes then too. (design) The sound goes to the phone while he talks.
3. **The phone works it out as Meal does** with a typed sentence: Claude reads it, the app does the sums, and SparkyFitness estimates only what is new food.
4. **The meal** comes back to the watch, and he scrolls it. It is also on the phone, first on Meal, as "Not finished".
5. **Right:** he taps Bolus or Log carbs. Either tap is the approval, so the meal is saved in SparkyFitness first.
   - **Bolus** opens the shipped dose screen with the carbs in. Deliver is a tap of its own.
   - **Log carbs** logs them and says Logged.
6. **Wrong:** he goes back and says it again, which replaces it, or corrects it on the phone and finishes there.

## States
- **A pre-bolus waits:** the button says Finish, as on Home, and opens the shipped Finish.
- **The pump is not connected, or a bolus is running:** Bolus is dark, as on Home. Log carbs is not.
- **A food has no figures:** its row says Fix on phone, the total is a dash, and both buttons are dark. He corrects it on the phone. Nothing is taken as 0 g.
- **The meal is not saved:** it says Meal not saved and why, with Try again. The carbs are not used.
- **He has changed or finished it on the phone:** the watch's buttons no longer act on it, and it says Changed on phone and closes by itself. The carbs are never used twice.
- **No words were heard, or the phone gave no answer:** it says so, with Try again, which listens again.
- **The phone cannot listen:** Android lets Harmonic do this only once it has been opened on the phone since it last started, and with the microphone allowed. The watch says which.
- **SparkyFitness is not set up, or the phone app is older:** no microphone on Home, which is as it is now.

- **Back (a swipe):** from Starting and Talk now, Home, and the recording is dropped. From Working, Home; the meal still comes to the phone. From The meal, Home. From the dose, The meal again, already saved, so that the grams stay the diary's. While it saves, nothing, as shipped. (design)

## The meal, as drawn
- The total and the two buttons stay, where the keypad and Home have them. The foods scroll between them and stop at a whole line. An arc at the right edge shows there is more. (design) (`wm7` to `wm9`)
- What was left out, then the words the phone heard, stand under the foods. The words also show while the phone works. (design) (`wm6`, `wm8`)

## Words
Starting, Talk now, Done, Working, Meal, estimated, as yesterday, unsure, Fix on phone, Left out, Bolus, Finish, Log carbs, Saving, Meal not saved, Try again, Nothing heard, No answer from phone, Open Harmonic on phone, Microphone off, Allow it on phone, Changed on phone, and the reasons in `MealFailure`.

## Must survive
- Nothing here sends a pump command but his Deliver.
- The meal is saved before its carbs are used, and one meal is never saved or used twice, however often a message is sent again.
- Home, the keypads, the candy list, the dose and the result screens keep what they show and do.
- An older watch app works with a newer phone app, and the other way round.
- The recording is not kept once it has been read.

## Not in it
- Correcting a food, its amount or the mealtime on the watch.
- Adding a second sentence to a meal on the watch.
- Speaking into the phone.

## Amendments
- 2026-12-29 (#430) Connor, as the ticket has it: he opens Harmonic on the watch, taps a microphone, and says what he is eating as he would type it into Meal. The table of foods comes back, he scrolls it, and accepts it or goes to the phone to edit it. Accepting it is then "all the normal food stuff".
- 2026-12-30 (#430) Connor, on the test on his own watch, relayed by the coordinator: "it works good, but does have a 3 sec delay" and "I have to wait 3 sec after tapping dictate before it records."
- 2026-12-30 (#430) Connor, asked whether a meal spoken into the watch can go straight to a bolus there, with Deliver still his tap: "Yeah."
- 2026-12-30 (#430) Connor, shown the structure and asked whether it is right to draw: "yeah, draw the screens".
- 2026-12-30 (#430) Two ways of showing the meal were drawn: the total and buttons stay (taken), or everything scrolls with the buttons at the end (`wm7-meal-a`, `wm8-meal-end-a`). Both reviewers picked the first. (design)
- 2026-12-30 (#430) Two reviews of the first pictures, in the order flow, hierarchy, type, alignment, controls, drill-downs, wording. Design reviewer: 7 7 7 7 7 8 7. Newcomer: 8 7 7 6 7 6 6. Fixed after them, and not scored again: Try again repeats the button he tapped; Back is settled; Starting is quieter than Talk now; no line is sliced and the arc shows there is more; Changed on phone closes; Fix on phone on a food with no figures; one-line messages; the microphone's tap clear of the buttons. (design)
- 2026-12-30 (#430) Not taken: why Bolus is dark on The meal, since Home says it and there is no room; a microphone on a meal with a food not found, since a swipe and a tap on Home do it. (design)
- 2026-12-30 (#430) Connor, shown the pages to tap through, both reviews' scores, what they changed and what was left: "Yeah, looks good. Locked."
- 2026-12-30 (#430) A meal he typed on the phone and left, and one he spoke, each wait in a place of their own. A new spoken one takes the place of a spoken one only, and a typed one of a typed one. Meal still has one Not finished row: the one he started last, then the other. Clear ends the one that shows. Before this either could push the other out unseen. (design)
