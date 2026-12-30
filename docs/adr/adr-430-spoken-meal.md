# ADR 430 — A meal spoken into the watch

Status: accepted. Connor locked the design on 2026-12-30 ([design/watch-meal.md](../design/watch-meal.md)).

## Context

Connor wants to say what he is about to eat into his watch and dose for it there, with the phone in his pocket. The watch can record sound and send it, and can do nothing else with it. Meal on the phone already turns a sentence into foods, saves them and hands on their carbs.

## Decisions

1. **The phone's own speech recognizer reads the recording.** It is handed the sound through Android's interface for that (Android 13), at the speed of speech. No speech service or key of Harmonic's own is needed. The recognizer on the phone itself is asked first. When it does not read the whole recording, Android's default one is, which may send the sound to its maker, as his keyboard's microphone does.
2. **Words count only when the recognizer took the whole recording.** One that did not may have listened to the phone's microphone instead.
3. **The recording is in memory only,** and is let go once it is read, dropped or replaced.
4. **A second service holds Android's leave to listen.** With the screens closed, Android lets an app use a recognizer only while a service of the microphone kind runs, begun while the app was on screen. `ListeningService` is that alone, under the pump service's own notification. The pump's service does not take on the microphone kind itself: Android may refuse that, or take it back, and the pump's service must not stop for it. The cost is that the watch cannot listen until Harmonic was opened once since it started, and it says so.
5. **A spoken meal is a meal of Meal's.** It goes through the same steps as a typed sentence and the same save, and waits on the phone as Not finished. There is no second way to work out or save a meal.
6. **What is saved is what the watch showed.** The phone saves the meal only while its foods, name and mealtime are as they were sent, and he has given it no other time (#443). Otherwise the watch says that it was changed on the phone.
7. **A saved meal's carbs are taken once, by whoever asks first.** The watch's Deliver and Log carbs, and the phone's Deliver, Log and Try again, all take them at one place, on the phone's main thread. The second gets nothing, and sends nothing. They are given back only when it is known that nothing was sent or logged.
8. **The mealtime is fixed when the meal is worked out:** the one his words named, or the clock's. The watch does not show it, so it does not change after that, however long he takes.

## Consequences

- A meal is lost when the app is killed before it is saved. He says it again.
- A bolus given on the pump itself between the save and Deliver is not looked for. The dose screen's insulin on board has it, as for any bolus from the watch.
- When it is not known what was recorded since a slow save or a second try, the watch may still use the carbs. The phone's screens do not offer them then. The watch asked for them a moment ago, and the pump's records are often not known with the screens closed.
