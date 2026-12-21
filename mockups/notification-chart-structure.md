# Notification chart (#137) — structure

Status: approved and locked 2026-12-20 by the coordinator under Connor's delegation (see Questions, answered). No pixels are decided here beyond what the frames (`mockups/now/nc1-*.png`, drawn by `mockups/notification.py`) show. Every reading in them is made up.

Brief: "I need a dexcom-style glucose chart in the perma-notification now." Dexcom's notification showed the value and its arrow and, when expanded, the last 3 hours as dots between a low and a high line. He looks at it many times a day, on the lock screen and in the pulled shade, by day and at night.

Embodiment: shipped (revise). `StatusNotification` (mobile) builds the standing notification today. The chart is added to it in the running app. It is not rebuilt from these frames.

## What it is now (must survive)
- It has its own channel, "Harmonic", with no sound, vibration or badge. It alerts once, is local only, cannot be swiped away, and is category service. Its priority is below HIGH, so Garmin Connect never forwards it to the watch. Each of these is pinned in `StatusNotificationTest`.
- It is posted again when Harmonic's notifications are allowed again.
- A post that shows nothing new is skipped (`CommService.updateNotification` compares the title and text).
- Tapping it opens the app.
- What it shows today is ControlX2's: the title is the pump status with a clock time ("Connected to pump at 2:05 PM"), the reading is "123 mg/dL at 2:05 PM" (or "LOW"/"HIGH" at, or "No reading"), and then "Battery: 80%   IOB: 1.2u   Cartridge: 140u". That already differs from the page's locked line (harmonic-app.md, "Connection notification": "the reading, its arrow and age, then On board. The words match Now for old, missing and not connected."). This design brings it in line with that line.

## Collapsed (Android's standard template, in order)
1. The app icon.
2. Title: the number and Now's arrow, coloured as on Now. Android's own age follows it in the header row ("· 3m").
3. One line: "On board 2.45 U". When the pump is not connected, amber "Pump not connected" takes its place.
4. Android's expand chevron.

## Expanded (a decorated custom view under Android's header, in order)
1. Android's header: icon, "Harmonic · 3m", and the collapse chevron.
2. A row with the number and arrow on the left (34 sp, Now's colours) and On board (12 sp label over 17 sp value) on the right. When the pump is not connected, amber "Pump not connected" stands in On board's place.
3. The chart, the full content width (about 304 dp) and 116 dp tall, drawn as one bitmap. It is the same chart Now draws with dots in place of the line: the 70 and 180 lines dotted in target green with their numbers on the right, one dot per reading, and four times along the bottom with the last one at the time it was drawn.

The value, arrow and On board sit above the chart, as on Now and in Dexcom's own notification. Beside the chart, the chart would lose a third of its width at 304 dp.

## States and their words
Every word below is already in the page's vocabulary (Now, the Glossary, Served vocabulary). Nothing new is added.

| State | Rule (source) | Collapsed | Expanded |
|---|---|---|---|
| In range | 70–180 (`NowModel.rangeOf`) | `140` in Ink, arrow in InRangeLine | same; the newest dot ringed white in green |
| Low | under 70 | number and arrow in GlucoseLow | same; red dots below 70 |
| High | over 180 | number and arrow in GlucoseHigh | same; yellow dots above 180 |
| Urgent | none: Now has no urgent level (`Level` is InRange/Low/High/Old/None) | — | — |
| Under 40 / over 400 | `Bound` BELOW/ABOVE; Now prints `<40` and `>400` (`NowModel.numberOf`) | `<40` red or `>400` yellow | the dot is plotted at 40 or 400, and the y range widens to hold it |
| Old reading | 10 to 30 min (`OLD_AFTER_MS`) | number and arrow in Meta; Android's age reads "20m" | as on Now: the last dot is solid, then a dotted trail to a hollow ring at the right edge |
| No reading | over 30 min, or none (`NONE_AFTER_MS`) | amber "No reading"; On board stays; no age | amber dashes over amber "No reading"; the old dots and trail stay |
| Pump not connected | PumpLink's connection | amber "Pump not connected" in On board's place; the reading still shows (sensor or Share) | the same |
| Gap | readings more than 15 min apart (`GlucoseChart` `GAP_MS`) | — | nothing is drawn: no dots and no joining line |
| Few readings | fewer than the 3 hours | — | the dots there are, at their times; the empty span stays empty |
| Sensor warming up | Glucose's Sensor row says "Warming up"; Now shows nothing extra | as No reading once 30 min pass, otherwise the last reading | as No reading; the chart keeps its lines and times |

Today's notification says "LOW"/"HIGH". The page's rule that the words match Now gives `<40`/`>400` instead.

## Settled, with reasons
- **Time span: 3 hours, fixed.** That is Dexcom's span and Now's default segment (3h). A setting for it would be a new screen nobody asked for.
- **Y range: Now's rule exactly.** 50 to 220, widened to fit the lowest reading −10 and the highest +10, with LOW at 40 and HIGH at 400 (`GlucoseChart`). Sibling exactness with Now.
- **Low and high lines: 70 and 180.** These are the only thresholds the app holds and uses on every glucose surface (NowModel, GlucoseChart, Day's `TargetRange(70, 180)`, Overview, Insights). The pump's CGM alert limits are not read by Harmonic. No new value is needed.
- **Dot colours** come from the existing palette and are never shifted: InRangeLine #9BD98F in range, GlucoseHigh #EFCF4C, GlucoseLow #EE6457, Meta #A49C90 for the old trail. Dots are 2.6 dp in radius, so 36 readings across 274 dp sit about 7.6 dp apart.
- **Newest reading:** the ring Now draws, a white 4 dp dot with a 2.4 dp ring in its range colour over a 7.5 dp halo. Old: solid, then the trail.
- **Gap:** nothing drawn. Dots need no break, which is Dexcom's way.
- **Light and dark shades:** the notification is colorized in Surface #221E1B. Android allows colorize for a foreground service's notification (`Notification.Builder.setColorized`). So the card is dark in both shades, and the glucose colours keep their contrast and stay fixed, as the page requires ("Glucose colours stay fixed and are never shifted toward the wallpaper"). Yellow dots on a white card would fall below 3:1. If One UI ignores colorize, the expanded content sits on its own Surface tile inside the white card and the collapsed line takes the system's colours (`nc1-fallback.png`).
- **Age:** this is Android's own header time, set to the reading's time (`setWhen` plus `setShowWhen(true)`). SystemUI keeps it current with no post from the app. The repo's own shade screenshot shows it (`mockups/background/notification-after-swipe-away.png`: "Initializing... · 2m"). This is put to Connor, question 2.
- **Lock screen:** `setVisibility(VISIBILITY_PUBLIC)`, so the number and chart show on a secure lock screen too. Whether it shows there at all depends on the channel's importance and his lock-screen setting (question 1).
- **Redraw:**
  - The chart bitmap is drawn when a reading is kept, through the feed's `changes`, which already calls `updateNotification`. It is also drawn when the level crosses old (10 min) or no reading (30 min). Those crossings are posted at the next wake the app already makes: the feed's own late asks run every 30 s to 2 min once a reading is late (`ShareFeed` late steps, `Glucose.pumpFirstPlan`), and CommService's 5-minute pump refresh. The notification never sets an alarm of its own.
  - The "nothing new" check must key on the newest reading's time, the level, On board and the pump connection. Comparing title and text alone would miss a new chart whose number is unchanged.
- **Cost, estimated and not measured:**
  - One bitmap of 304 × 116 dp at the S22's 2.625 density is about 800 × 305 px ARGB, about 1 MB, drawn in software in a few milliseconds (about 37 circles, 2 dashed lines and 6 labels).
  - It is parcelled once per post, about once per 5 minutes, which is small beside the BLE pump read every 5 minutes.
  - Drawing at 2× density would halve the memory, for slightly softer dots. Settle that at the build, with a measurement.
- **Silent, local, never the watch:** unchanged. Same channel (or one equally silent, see question 1), `setLocalOnly`, priority below HIGH, alert once.

## What Android allows here (evidence)
Sure, from developer.android.com ("Create a custom notification layout", "Notification" reference, Android 12 behaviour changes):
- Custom content goes in through RemoteViews: `setCustomContentView` and `setCustomBigContentView` with `DecoratedCustomViewStyle`.
- From Android 12 (target 31+), custom content is always decorated: the system draws the icon, app name, time and expander, and the app's view fills the content area below.
- RemoteViews takes a restricted set of views (FrameLayout, LinearLayout, RelativeLayout, TextView, ImageView, Chronometer, ProgressBar and a few more). There is no custom drawing view, so the chart must be a bitmap in an ImageView (`setImageViewBitmap`).
- An expanded custom view is limited to 256 dp tall.
- `setColorized` applies only to foreground-service notifications (and media style), which this is.
- The shade sorts IMPORTANCE_LOW notifications into the "Silent" section, shown collapsed. The repo's screenshot shows this one there today.

To verify on the S22 (One UI, Android 16):
- The collapsed custom view's height: 64 dp before Android 12, and possibly smaller in the 12+ template. This is why collapsed uses the standard template, not a custom view.
- The content width One UI gives (304 dp assumed) and its card margins.
- Whether One UI honours `setColorized` for a foreground service.
- Whether One UI shows the header's relative time, and in what words ("3m", or "3 min ago").
- Whether a silent (LOW) notification shows on One UI's lock screen by default, and whether the lock screen can expand it.
- Whether an `@font` Inter in a RemoteViews layout is honoured. If not, the text falls back to the system font.
- Whether Android 14+ lets him swipe this ongoing foreground-service notification away (the page says it cannot be dismissed).
- Binder and bitmap size limits for notification RemoteViews, and whether 1 MB per post is accepted without being scaled.

## Interaction map
- Tap the notification: opens the app (Now). Unchanged.
- Tap the chevron or pull down: expands. Pull up or tap again: collapses. These are Android's, with no app gesture.
- There are no buttons in this notification.

## Glossary
No new terms. It uses: On board, No reading, Pump not connected, and the reading as Now prints it (`<40`, `>400`).

## Served vocabulary
- The number, arrow and level come from `Glucose.feed().latest()` through NowModel's rules (`numberOf`, `rangeOf`, `OLD_AFTER_MS`, `NONE_AFTER_MS`, `arrowDegrees`).
- The dots come from `GlucoseFeed.since(now − 3 h)`, one per stored reading at whatever source kept it (the store holds one row per sensor reading, `SAME_READING_MS`).
- The age is the newest reading's `timeMs`, which Android renders.
- On board is the pump's `ControlIQIOBResponse` (`pumpDisplayedIOB`), as Now prints it, in hundredths.
- Pump not connected comes from PumpLink's connection, as on Now.

## Questions, answered
Connor: "the notification thing is all your calls". The coordinator ruled under that delegation, 2026-12-20:
1. **Where it sits:** move it to a new channel that is silent (no sound, no vibration, no lights, no badge) and of default importance, so it sits near the top and may show on the lock screen. Delete the old channel, as the ControlX2 one is deleted today. Local only, below HIGH priority, and everything the existing test pins, still hold. Checks on the phone: default importance with no sound does not buzz or peek, and Garmin does not forward it.
2. **The age:** Android's own header time ("3m"), set to the reading's time. The page's "words match Now" rule is amended for the age only.

The One UI fallback (`nc1-fallback`) is the accepted look if colorize is ignored.

## Cold critique (one adversarial pass, 2026-12-20)
Read against the page's Bans, the Android rules it follows, design-rules.md and the frames. Each finding is listed with what was done about it.
1. Chart labels were 11 sp, below the page's 12 sp minimum for text. **Fixed:** 12 sp, with the chart's right margin widened to Now's 34 dp so "180" clears the line.
2. The fallback's collapsed card had no expand chevron, unlike every other collapsed frame. **Fixed.**
3. The chart is a picture, so a screen reader gets nothing from it. **Fixed in the lock:** the ImageView carries Now's description, "Glucose, 3 hours", and the number, arrow and On board stay real text.
4. Old reading: Now shows its age in amber, but here the age is Android's grey header text, so the old state shows only as the grey number plus the chart's trail. **Accepted** under ruling 2. Colour is still not the only signal: the trail and hollow ring show it.
5. "Low" and "Under 40" frames first drew in-range values (71, 42), so the frames claimed states they did not show. **Fixed** in the made-up data.
6. The light shade's quick-settings shapes were invisible, which broke the frames' honest scale. **Fixed.**
7. The fallback's expanded tile clipped the 70 and 180 labels. **Fixed:** the chart narrows to the tile.
8. The collapsed number's colour relies on colour spans in a standard template's title, which Android may adjust for contrast. **Rejected as a design change, carried to Not confirmed:** the number's words carry the value in any colour, so nothing is lost if the system adjusts it.
9. With the channel at default importance, the notification might peek or sound on first post. **Carried to Not confirmed** as a phone check. Alert once, no sound and no vibration are already pinned.
10. The frames are PNG sheets, not per-frame HTML, so `precheck.py` cannot read them. **Accepted:** this matches every earlier sheet in mockups/now. The only words are the page's existing vocabulary.
