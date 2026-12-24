# ADR 316 — One alert on the wrist for each suggestion

2026-12-23. Issue #316, the phone's part of the one-screen watch app. The messages are in `docs/system-spec.md` in `harmonichq/garmin`, "One screen".

## The problem

A suggested bolus or Carbs needed reaches the watch as the phone's notification, which Garmin Connect copies there. The one-screen watch app posts its own, which opens on the suggestion. With both, he is buzzed twice.

## Decision

1. **The phone's notification stays on the phone only while the watch app has said that it posts its own** (`posts` in a `refresh`). The phone keeps what it last heard over restarts. An older watch app and the activity data field never say it, so with them nothing changes: the phone's notification is copied, Deliver included.
2. **The watch app says so again for each suggestion** (`posted`). With no word 30 seconds after the phone's notification came, the phone's goes to the watch after all, alerting. He can get two alerts when a message is lost; he is never left with none.
3. **The phone alerts when it always did.** Only its copy on the watch is held back (`WristAlerts`). When that copy is let go after 30 seconds, the phone alerts once more with it.

## How a notification is held back

A notification held back is local only and ongoing. This was read in the code of Garmin Connect 5.31.1, as installed on 2026-12-23 (`DefaultGlobalHandler.checkFlags`, `GNCSNotificationManager.postNotification`):

- Local only by itself is not honoured: Garmin Connect copies such a notification.
- Local only and ongoing together are never copied, whatever the priority.
- A notification posted again so that it no longer qualifies is taken off the watch.
- One posted again under the same id counts as an update and does not alert on the watch. So the phone cancels its notification and posts a new one when the watch app has not spoken up.

A Garmin Connect update can change this, and only a real watch shows it.

**The cost:** an ongoing notification stays when he taps Clear all on the phone. From Android 14 he can still swipe it away; before that he cannot. It goes when the suggestion ends, or if the phone's service had stopped by then, when that starts again.

## Rejected

- **Turning the phone's notifications off while the watch app is in use.** The phone would then be silent too, and a closed or uninstalled watch app would leave him with no alert.
- **Trusting `posts` without `posted`.** The permission can be taken away, the app removed, or the watch out of range, and the phone would not know.
