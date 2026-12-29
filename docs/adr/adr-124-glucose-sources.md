# ADR 124 — Glucose from the pump first, then the sensor, then Share

2026-12-20. Issue #124. Replaces the 2026-12-16 decision (issue 4) that Dexcom Share is the only source of glucose.

## Context

On 2026-12-16 Connor chose Dexcom Share as the only source of glucose (`docs/dexcom-source.md`, issue 4). Share reads the Dexcom app's uploads, so it needs the Dexcom app on the phone and the internet.

That changes now, for three reasons:

- Connor wants to uninstall the Dexcom app.
- Asking Share every five minutes over the internet uses more battery than asking the pump, which the phone already holds a Bluetooth link to.
- The pump already receives every G7 reading. It hands the current one over (`CurrentEGVGuiDataResponse`) and keeps each one in its history (`DexcomG7CGMHistoryLog`, and `DexcomG6CGMHistoryLog` for a G6), over the link Harmonic holds.

Before this change nothing asked the pump for its current reading in the background. `CommService`'s five-minute refresh asks for battery, insulin on board, insulin left, history status and the clock. Only Now's and Pump's refresh asked for the current reading. So in the background a pump reading reached the phone only through the history fetch, 0 to 5 minutes after its time, on a timer not lined up with the readings.

## Decision

### Where readings come from

1. **The pump first.** The phone asks the pump for its current reading just after each one is due, and keeps the G6/G7 readings from the pump's history.
2. **When the pump's reading is late: the sensor directly**, if a sensor is paired. It is off in a build made without the G7 keys, which are added when the app is built and never committed (issue 124 decision, https://github.com/harmonichq/android/issues/124#issuecomment-7893768324), and until a sensor is paired. The phone reads the sensor only when asked: it holds no link to it between asks, and the sensor link never schedules a read itself: Glucose's one alarm asks it (piece 6a), when the pump's reading is late and just before each of the sensor's readings when no pump is connected. Each ask searches for the paired sensor by its address alone, for up to 11 minutes, around the sensor's next five-minute wake when its last reading time is known; it then takes the current reading and any missing from the last 24 hours, and hangs up (`docs/g7-direct.md`, "Reading the paired sensor"). Another sensor is kept out by the paired address and Android's bond. On a reconnect the phone does not verify the sensor's key, as in xDrip.
3. **Dexcom Share too**, if Connor is signed in, while no sensor can be asked (none paired, no keys, a pairing running, Bluetooth off or not allowed) or the sensor's last read missed and no sensor reading has come since.

Share stays. Removing it is a later ticket. Holding the sensor directly all the time is not built.

### No glucose alarms

No glucose alarms are added. Once the Dexcom app is uninstalled, the pump's own alerts are the only glucose alarms.

### When the pump's reading is late

- A reading is due 5 minutes and 20 seconds after the newest one. That is the sensor's 5-minute interval plus the 20 seconds Share's schedule already allows for a reading to show up (`ShareFeed.SHARE_DELAY_MS`).
- At that time the phone asks the pump. With no new reading, it asks again on Share's existing late schedule (`ShareFeed.nextAsk`): every 30 seconds until 2 minutes late, every minute until 10, every 2 minutes until 30, then every 5. With no reading kept at all, it asks the pump at once and then every 5 minutes.
- **The sensor is asked first, once the pump's reading is 2 minutes late, or just before each of the sensor's readings when no pump is connected. Share is asked only while no sensor can be asked or after the sensor's last read missed**, until a sensor reading comes: once the pump's reading is 2 minutes late, or at once when no pump is connected, and from then on on its own late schedule and its backoff after errors. With no pump registered, only Share is asked, as before.
- Any new reading, from any source, moves the next ask to just after the reading after it is due.
- The wake lock after asking the pump is held at most 10 seconds, long enough for its answer. It is released as soon as the pump answers with nothing new; a new reading during the wait, from the answer or the pump's history, keeps the 10 seconds, for what follows from it (#408, 2026-12-29). A Share ask keeps its own, long enough for every request to time out.
- With a pump registered the asks keep running when Share is signed out or refused. With no pump registered, the timing is exactly what it was before.
- **No pump connected** (piece 6a, coordinator ruling of 2026-12-20): the sensor is read 30 seconds before each of its expected readings, so each reading arrives as it happens. The expected readings are 5 minutes apart from the newest sensor reading kept, or with none the newest reading of any source, under a day old; a call that would fall inside a reading's window (30 seconds before it to 45 seconds after) is made at once, and with no reading at all, at once. The pump is learned to be not connected 20 seconds after an expected reading, inside its window, so the first read is made then.
- **The pump coming back ends it.** A pump reading kept counts as the pump connected, whatever its last ask answered. While the pump is not connected, it is asked at each sensor read, first; if it answers connected, the read waits for the pump's reading to be late instead. This also ends Share being asked at every step after a pump that once answered "not connected" sends its readings through its history (a fault from piece 3).
- **The phone sleeps until the sensor's next reading** (#408, 2026-12-29). With the pump connected a read is asked for 2 min 25 s before its first scan. The phone was kept awake for that wait: 25 of 26 reads on Connor's phone held it about 2 min 43 s, and the scan and the link need about 20 s. Now an alarm ends the wait, and no ask or scan moved (`docs/g7-direct.md`, "Reading the paired sensor").
- **Sensor reads are spaced.** A read has succeeded once a sensor reading is kept after it. Otherwise its miss is counted when the sensor's state shows "not found", "could not connect" or "ended" after it, or 13 minutes after it at the latest; "warming up" or a plain paired state then is no miss. After a success, or a read seen cut short (Bluetooth off, a pairing) with no miss counted, the next read may come at once; otherwise 13 minutes after the last read plus a rest of 0, 15, 30 or 60 minutes after 0, 1, 2, or 3 or more misses. A new pairing, or a sensor reading, ends the back-off. After the app restarts, a stored miss counts as one: Share covers at once and the first read waits 15 minutes. The spacing is kept in memory only.
- **No saved key** (the sensor must be paired again): the phone cannot tell it from a sensor out of reach, so it counts as a miss like any other. Share covers until a new pairing, and the reads back off to one an hour, each making no radio call.
- **Scanning per hour, worst case.** Sensor never found: reads at 0, 28, 71, 144 and 217 minutes after the first, then every 73 minutes, with the pump connected and late; snapped to 30 seconds before an expected reading (0, 29 min 10 s, 74 min 10 s, 149 min 10 s, 224 min 10 s) with none connected. The first scans at most 3 minutes when the sensor's wake is known (11 when not), each later one 11: at most 22 minutes in any hour, about 9 an hour after the third miss. Sensor found at each reading with no pump connected: at most 12 minutes an hour, about 3 to 4 expected. The pump connected with one reading missed: one windowed read of about a minute at most, usually seconds. No saved key: no scanning.

### One sensor reading, kept once

- Two readings less than **150 seconds** apart, either side, are one sensor reading, whatever their sources: the pump, the sensor read directly, or Share. This applies to copies from two sources and to two copies from one.
- **A copy from a higher-ranked source replaces the one held**, so its time and values win: the pump's replaces the sensor's and Share's, and the sensor's replaces Share's. Any other second copy is dropped.
  - Pump over sensor: the pump's copy is the one the pump and Control-IQ acted on, timed on the corrected pump clock (ADR 86), and this decision puts the pump first.
  - Sensor over Share: the sensor's copy comes straight from the sensor, timed on the phone's clock from its own age to the second. Share's is relayed through Dexcom's servers and timed by Dexcom's clock.
- Each duplicate is logged with the seconds between the two copies and which copy was kept, never the value.
- Signing out of Share, or signing in to another account, deletes only Share's readings. The pump's are never deleted by Share. After either, the feed's newest reading is the newest one left.

Evidence for 150 seconds:

- ADR 11's amendment (#57, 2026-12-16) found Dexcom's time about three minutes after the pump's for one reading.
- That was before ADR 86 (2026-12-17) found the pump's clock 2.5 minutes slow and corrected it. The offset left after the correction has not been measured.
- oref0 already takes two readings within 150 seconds as one (`Oref0History.SAME_READING`).
- 150 seconds is half the 5-minute interval. Two readings 5 minutes apart, timed on the same corrected clock, are never merged.

The rule pairs a copy with the nearest reading held. If one source's times are 150 seconds or more off the other's, a copy is nearer the neighbouring reading's copy than its own, since readings are 300 seconds apart. Then it pairs with the wrong reading: one reading is lost and another is kept twice. That needs a clock off by 150 seconds or more. The pump's readings are timed only from a measured drift on (below), which closes it for them. An offset that large after the correction has not been seen and is not measured. The duplicate log line would not show it: it gives the seconds between paired copies without saying which came first, and a wrong pairing looks like a right one with a smaller offset.

### The trend arrow

- The pump passes the sensor's rate as a signed byte in **tenths of mg/dL per minute**, 127 meaning none. `Trend.fromRate` maps it to Dexcom's seven arrows on **xDrip's thresholds** (`Dex_Constants.TREND_ARROW_VALUES`), in mg/dL per minute:

  | Rate | Arrow |
  | --- | --- |
  | over 3.5 | double up |
  | over 2, up to 3.5 | up |
  | over 1, up to 2 | 45° up |
  | over −1, up to 1 | flat |
  | over −2, up to −1 | 45° down |
  | over −3.5, up to −2 | down |
  | −3.5 or lower | double down |

- 127 gives no arrow.

Evidence for the unit:

- xDrip reads the G7's own trend byte as a signed byte in tenths, 127 meaning none (xDrip 0c90cd2, `cgm/dex/g7/EGlucoseRxMessage.java:96`). It reads the G5/G6 message the same way (`g5model/BaseGlucoseRxMessage.java:62`).
- pumpX2 reads the pump's `trendRate` (byte 7 of `CurrentEGVGuiDataResponse`) and the history records' `rate` (byte 13) as signed bytes of the same name and width.
- pumpX2's two captured pump replies (`CurrentEGVGuiDataResponseTest` at pumpX2 5b7c28c5) read 123 then 122 mg/dL 298 seconds apart, both with `trendRate` −1. The fall is 0.2 mg/dL a minute. In tenths, −1 is −0.1, a flat arrow, matching the readings. In whole mg/dL per minute it would be −1, a 45° down arrow, which they do not show.
- ControlX2's own mapping (`XdripSgvPayload.directionFromTrendRate`) reads the byte as whole mg/dL per minute. It is not reused.

This is not yet checked on Connor's pump. After merge he compares Now's arrow with the arrow on the pump's own screen for several readings, rising, flat and falling, and records it on issue 124.

### The pump's clock and old history

- A pump reading's time is moved onto the phone's clock through the one `PumpClock` (ADR 86, `docs/adr/adr-86-pump-clock.md`).
- **No pump reading is taken that the pump dated before its clock was first measured** (`PumpClock.covers`). ADR 86 takes such times as the pump gave them, uncorrected, so a reading could be minutes off from Share's and pair with the wrong one. This holds for the current reading and the history alike. On a fresh install, the first history fetch would otherwise bring up to a day of uncorrected readings. The phone measures the clock at its first refresh, so readings from then on are taken.
- **A number of 0 or below is not taken**, as Share's are not. A reading the pump marks LOW or HIGH is kept as LOW or HIGH, with no number, whatever value comes with it: dropping a real low is worse than any oddity in that value.
- **No history reading more than 24 hours old is taken.** The history fetch can bring months of records after a move.

## Consequences

- The Dexcom Share page's Last reading is Share's own newest reading; Devices' Current source says which source gave the reading Now shows.
- Pump readings enter harmonic-data's store under the "Dexcom" kind, as Share's do, until the pump's history brings the same reading. Where it never does, they stay (ADR 11, amended 2026-12-22, #194).
- A reading the pump missed, while Share is signed out and no sensor is paired, is a gap until the pump's history fills it.
- Not covered: Libre through the pump, any sensor other than G6 and G7, mmol/L, and glucose alarms.
