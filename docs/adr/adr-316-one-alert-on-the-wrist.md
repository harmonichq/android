# ADR 316 — One alert on the wrist for each suggestion

2026-12-23, issue #316. Changed 2026-12-25, harmonichq/garmin#42. The messages are in `docs/system-spec.md` in `harmonichq/garmin`, "One screen".

## The problem

A suggested bolus or Carbs needed reached the watch as the phone's notification, which Garmin Connect copies there. The one-screen watch app then posted its own, which opened on the suggestion, and the phone's was held back so that he was not buzzed twice.

Connor, 2026-12-25: the watch app's is not in the Notification Center later, and shows Open, Dismiss, Dismiss. Garmin's simulator (SDK 9.3.1, Venu 4 45mm) shows why: a watch app's notification closes itself after 30 seconds, and Garmin adds a Dismiss of its own. The API has no option for either.

## Decision

1. **The phone's notification is the one on the watch.** The watch app posts none and does not vibrate, open or closed.
2. **On the watch it has buttons of its own:** Deliver, Open and Dismiss on a suggested bolus, Open and Dismiss on Carbs needed. The phone's stay Deliver and Dismiss. A tap on the phone's notification opens the app there, so it needs no Open.
3. **Open opens the watch app on that suggestion.** The phone asks Garmin Connect to open it (`ConnectIQ.openApplication`), and Garmin shows a prompt on the watch. The state that answers the app's first message names what to open on, once, within 60 seconds. Nothing is sent or logged by it.
4. **Dismiss means what it does on the phone:** a suggested bolus is hidden until the next reading (amended 2026-12-26, #381), Carbs needed until a reading asks for none or for 5 g more.
5. **A Deliver pressed on a copy that still shows another amount sends nothing.** The copy on the watch can be a moment behind. Every other check is as it was.
6. **An older watch app still posts its own**, and says so (`posts`, `posted`). For it the phone's is held back as before (`WristAlerts`): with no `posted` within 30 seconds the phone's goes to the watch after all. A lost message can give him two alerts, never none.

## What Garmin Connect does with it

Read in the code of Garmin Connect 5.31.1, as installed in December 2026. An update can change it, and only a real watch shows it.

- **Buttons.** The actions of Android's wearable extender are read apart from the notification's own (`GNCSNotificationParser.parseWearableActions`). The code that picks between the two lists was not read. If the watch shows Deliver and Dismiss without Open, it is not using ours.
- **Dismiss.** Garmin Connect adds its own to a notification that is not ongoing (`GenericDataMapper`). Ours is ongoing, so its only Dismiss is ours.
- **One buzz.** A notification whose words changed is sent as a new one, and buzzes, unless it is both ongoing and set to alert once, from its first post (`GenericDataMapper.mapStatus`). A suggestion's words change at most readings.
- **Reaching the watch.** An ongoing one is copied only at high priority. One that is ongoing and local only is never copied (`DefaultGlobalHandler.checkFlags`), which is how one is held back.
- **Letting one go.** One held back and then posted again in place is sent as new, and buzzes. After a cancel, the same words within a minute are sent silently. So it is posted in place, which makes no second sound on the phone.

**The cost:** an ongoing notification stays when he taps Clear all on the phone. From Android 14 he can still swipe it away; before that he cannot. It goes when the suggestion ends, or if the phone's service had stopped by then, when that starts again. This was so already with the watch app that posted its own.

## Where a button was pressed

Android does not say. `BroadcastReceiver.getSentFromPackage` names a sender only if the sender chose to share it. The watch's buttons can differ from the phone's only by being separate actions, as here. A button's receiver may not open an app screen either, from Android 12 on, so one Open for both places could not have opened the phone app.

## Rejected

- **Keeping the watch app's notification.** It cannot be made to stay.
- **Garmin's own Dismiss as the only one.** It is added only to a notification that is not ongoing, and that one buzzes at each change. Android would also tell the app the same for his swipe or Clear all on the phone as for that Dismiss.
- **A buzz from the watch app while it is open.** Garmin Connect's copy buzzes too, so he would get two.
- **Turning the phone's notifications off while the watch app is in use.** The phone would then be silent too, and a closed or uninstalled watch app would leave him with no alert.
