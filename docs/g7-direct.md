# Reading the G7 directly

2026-12-20, for issue 124 (piece 4a). The app reads the Dexcom G7 over Bluetooth with xDrip+'s sign-on and messages, ported into `harmonic-g7` (see `docs/adr/adr-124-g7-port.md`). This page is what the port does and how it is known.

Each fact below is marked **confirmed**, with the xDrip+ file and line at commit 0c90cd2 that shows it, or **guess**. Paths are under xDrip's `app/src/main/java/com/eveningoutpost/dexdrip/` unless they start with `libkeks/`. Nothing here was ever sent to a real sensor; every test talks to a fake one with made-up keys.

## Getting the G7 keys

The sign-on needs three key values. They are never committed (docs/HARMONIC.md, "Never in this repo"). xDrip's G7 guide, https://navid200.github.io/xDrip/docs/Dexcom/G7.html, sends its users to https://navid200.github.io/xDrip/docs/G6-Recommended-Settings.html, which shows the key QR.

1. On a Mac, from the repository root, run `swift harmonic-g7/get-g7-keys.swift`. It downloads that QR, checks it, and writes its text to `harmonic-g7/g7-keys.txt`, which Git ignores. It prints the three values' lengths, the file's SHA-256 and its path, never a value.
2. If the download fails, save the QR image by hand and pass its path: `swift harmonic-g7/get-g7-keys.swift ~/Downloads/G7_keks_QR.png`.
3. If no image can be had, paste xDrip's `xdp2:` text into `harmonic-g7/g7-keys.txt` by hand. The app checks it the first time the direct link is used; a file that fails a check leaves the build with no keys.

The next build carries the keys. **A build with the keys must not be published.** CI has no key file, so every CI build, and every published APK, has none, and its direct link stays off.

## The key QR

- The text is `xdp2:`, then Base64 without padding, of gzip. Confirmed: utils/QRcodeUtils.java 37, 52–55.
- Inside: a big-endian 16-bit count, then per entry a 16-bit key length, the key in UTF-8, a 16-bit value length and the value. Confirmed: utils/QRcodeUtils.java 71–125.
- The three values are the entries `b__keks_p1`, `b__keks_p2` and `b__keks_p3`, raw bytes. Confirmed: utils/DisplayQRCode.java 164–172. The first two are the certificates the phone sends; the third is the private key, PKCS#8, that signs the sensor's challenge. Confirmed: libkeks Plugin.java (`expectMyCert`, `getPartA`/`getPartB`) and Calc.java `challenger`.
- Each must be over 100 bytes. Confirmed: libkeks Context.java `validateParts`.
- The loader refuses a file that is not `xdp2:`, lacks a value, or has one of 100 bytes or fewer, and the build then behaves as one with no keys.

## The sign-on

The phone writes commands to Authentication and long data to ExtraData in 20-byte pieces, data first. Confirmed: g5model/Ob1G5StateMachine.java 216–244.

1. **First sign-on (no saved key).** Three rounds of an elliptic-curve exchange (EC-JPAKE) with the 4-digit code: the phone asks for each of the sensor's round packets (`0a 00`, `0a 01`, `0a 02`), sending its own after each. Confirmed: libkeks Plugin.java `aNext` (Round1–Round3), `sequencePacket`.
2. **Auth request.** The phone sends an 8-byte token; the sensor answers with the token's hash under the shared key and its own 8-byte challenge. A hash that does not match means a wrong code or another sensor: the phone stops (CodeRefused). Confirmed: libkeks Plugin.java `receivedResponse` RequestAuth, `verifyChallenge`; Ob1G5StateMachine.java 315–320. The rounds' proofs do not involve the code, so the code is first tested here. Confirmed: libkeks Calc.java `validateRound3Packet`.
3. **Challenge answer and status.** The phone answers the sensor's challenge, and the sensor sends its status: authenticated, and bonded. Confirmed: libkeks Plugin.java ChallengeReply, message/AuthStatusRxMessage.java.
   - Authenticated and bonded: the phone is signed on (a reconnect).
   - Authenticated, not bonded: go on to the certificates.
   - Bonded, not authenticated: nothing more happens (NotAuthenticated). Confirmed: Ob1G5StateMachine.java 206–212.
   - Neither: the saved key is forgotten and Android's bond removed (BondRejected). Confirmed: Ob1G5StateMachine.java 250–261.
   - Bonded byte 3: the saved key must be refreshed. Confirmed: message/AuthStatusRxMessage.java `needsRefresh`.
4. **Certificates.** The phone announces and sends each certificate; the sensor answers with its own. A sensor that refuses one ends the sign-on (KeysRefused). Confirmed: libkeks Plugin.java SendCertificate states; Ob1G5StateMachine.java 315–320.
5. **Signed challenge.** The sensor sends a challenge; the phone signs bytes 2–17 with the third value (SHA-256 with ECDSA, P-256, raw r‖s) and sends it. A sensor that refuses to ask ends the sign-on (KeysRefused). Confirmed: libkeks Calc.java `challenger`, Plugin.java SendKeyChallenge.
6. **Bond.** The phone writes TIME_EXTENDED (`06 19`); the sensor's answer asks the phone to create Android's bond, and the phone is signed on once Android reports it bonded. Confirmed: libkeks Plugin.java 389–391 and `bondNow`; Ob1G5StateMachine.java 305–307; services/Ob1G5CollectionService.java 735–793, 1851–1853. Which of `06 19`, `ff 06 01` or `06 00` a real sensor sends: guess, `06 00`; the plugin accepts any of them.
7. **Reconnect (saved key).** The rounds and the code check are skipped: the auth request goes straight out, and a status of authenticated and bonded signs on. Confirmed: libkeks Plugin.java `aNext` RoundStart, `verifyChallenge` (533). A wrong saved key therefore shows as NotAuthenticated or BondRejected, never CodeRefused (guess: what a real sensor answers to a wrong key).
8. **Saved key.** On sign-on the phone keeps the 16-byte shared key per sensor for the next connection. Confirmed: services/Ob1G5CollectionService.java 1060–1065, 1664.

The plugin accepts any answer to the signed challenge and goes on to the bond. A sensor that rejects the third value shows only as a bond or sign-on that never comes. Confirmed: libkeks Plugin.java SendKeyChallengeOut.

## After sign-on

- The phone writes `4e` to Control and reads the current reading back (EGlucoseRxMessage2, 19 bytes or more). Confirmed: g5model/Ob1G5StateMachine.java 703; g5model/EGlucoseTxMessage.java; g5model/EGlucoseRxMessage2.java.
- A reading carries the sensor's seconds since start, its age in seconds, glucose in mg/dL (12 bits), the state byte and the rate in tenths of mg/dL per minute (127: none). Confirmed: g5model/EGlucoseRxMessage2.java, BaseGlucoseRxMessage.java `getTrend`. The glucose is used only in states Ok and NeedsCalibration. Confirmed: g5model/CalibrationState.java `usableGlucose`.
- A backfill is asked for with `59`, then the start and end in the sensor's seconds since start (little-endian 32-bit each). Confirmed: g5model/BackFillTxMessage2.java. The readings arrive on the Backfill characteristic, 9 bytes each: time (32-bit), glucose (12 bits of 16), state, one more byte, rate. Confirmed: g5model/BackFillStream.java (`pushNew` stream type 1, `decode`); Ob1G5StateMachine.java 1971–1990.
- xDrip hangs up once the backfill stream has been quiet for half a second, and reads the sensor's `59` on Control only as its request answered. Confirmed: Ob1G5StateMachine.java 928–935, 1041–1046, 1980–1983. Whether that `59` comes before or after the readings, xDrip's code cannot tell, so the session does not act on it. The session has no clock: it collects the readings until the caller, whose timer sees the stream go quiet, calls `finish()`; then it gives the readings collected and hangs up.
- The collected stream stops at 2800 bytes, as xDrip's BackFillStream does. Confirmed: g5model/BackFillStream.java 26 (the 2800-byte buffer) and 61 (the G7's stream is put into it).
- Hanging up is `09` on Control. Confirmed: g5model/DisconnectTxMessage.java; Ob1G5StateMachine.java 1050–1076.

## What the tests prove, and what only a sensor can show

The tests (`./gradlew :harmonic-g7:test`) prove, against `FakeG7` with made-up keys:

- xDrip's own crypto test passes, 16 of 16.
- The port sends what xDrip sends, in xDrip's order: the three rounds, both certificates byte for byte, a challenge signature the JDK verifies, TIME_EXTENDED, then the bond; a reconnect skips to the status.
- Each failure is told apart as xDrip tells it, and none signs on.
- The decoders read xDrip's layouts and refuse short and wrong-opcode packets.
- No log line, exception message or text form carries a key value, the shared key or the code.

Only a real G7 can show that it accepts what the port sends, that the readings decode as a sensor means them, which bond answer it sends, and how quiet its backfill stream goes before it is done. Connor's check on the phone after piece 4b settles that.

## Pairing on the phone

2026-12-20, piece 4b. `SensorDirect` in `harmonic-glucose` pairs a G7 from the phone: it finds a new sensor by its applicator code, gets Android's pairing approval, signs on with the build's keys and keeps that sensor as the paired one. It runs in the app's process on its own Bluetooth thread, "harmonic-g7", through blessed, the library the pump's link uses, with a central manager of its own. Piece 4c keeps the one reading its sign-on asks for, and reads the paired sensor when asked (below).

- **No keys, no radio.** A build made without the G7 keys reads "No keys" and never scans, connects or bonds.
- **Finding the sensor.** A low-latency scan filtered on the G7's advertised service, `FEBC` with mask `FFFF`, as xDrip scans with no saved address. Confirmed: services/Ob1G5CollectionService.java 591–595, 610–612; g5model/BluetoothServices.java 15, 36. A device found is taken when it has no name or its name starts DXCM, DX02, DX01 or DX04, xDrip's match (Ob1G5CollectionService 1314–1320), and it has not refused the code in this pairing. The scan stops and the phone connects to that one sensor; pairing connects to one sensor at a time.
- **Before the sign-on.** ExtraData notifications, then Authentication indications, are turned on, as xDrip does for a G7 (Ob1G5StateMachine 285–298). Control comes on right after sign-on, before the reading request is written (as xDrip's doGetData, 683, 696). A link not ready within 30 s is closed and the search goes on.
- **Checking code.** Every pairing is a first sign-on with no saved key, so the code is checked even when re-pairing the paired sensor. A sensor that refuses the code is skipped for the rest of the pairing and the search goes on: another sensor nearby may be the right one (xDrip's failure tally, Ob1G5StateMachine 316–320, Ob1G5CollectionService 2551–2559, 2576–2579). A sign-on that gets neither to Android's pairing prompt nor to signed on within 15 s of the link being ready ends "Couldn't pair"; 15 s is xDrip's timeout on the same channels (Ob1G5StateMachine 293–298), where xDrip rescans instead.
- **Waiting for approval.** When the sensor asks for Android's bond, the phone asks Android, which shows its pairing prompt. A declined or failed bond, or none within 60 s, ends "Couldn't pair", as do a refused certificate or signing request and any other failed sign-on (a refused key shows only this way, per 4a).
- **Paired.** Only a sign-on completed by this pairing, with its shared key, makes the sensor the paired one. Its address, code and shared key are then kept in `g7-sensor.bin`, sealed with a key that never leaves the phone, in the no-backup folder and excluded from backups and device transfers. A record that cannot be saved ends "Couldn't pair" and the earlier record stays. Once saved, the earlier sensor's bond is removed if it was another sensor. The link stays open up to 10 s for the reading the sign-on asked for; that reading is kept as a fetch keeps one (rule 5 below), with no backfill, then the phone hangs up.
- **The earlier sensor.** It stays paired until the new one is. A failed or stopped pairing never changes it, its record or its bond: a sign-on that asks to remove the bond of the paired sensor's own address is not obeyed. While a pairing runs it is not read; the pump and Dexcom Share still feed glucose.
- **Ends.** The search lasts 11 minutes, about two of the sensor's five-minute wakes, and a refusal does not end it early. At 11 minutes it ends "Code didn't work" if a sensor refused the code, "Couldn't pair" if the last scan could not start, and otherwise "Sensor not found". A pairing waiting for Android's approval at 11 minutes runs to its own end. A sensor that drops the link before sign-on is not counted as a refusal; the search goes on.
- **Bluetooth off and not allowed.** Pairing with Bluetooth off ends "Bluetooth off", and with Bluetooth not allowed "Bluetooth not allowed"; either way the code is kept. Pairing starts again by itself with that code when Android says Bluetooth is on, or, for permission, when the Pair sensor page comes back and finds it granted. Nothing polls in between. Bluetooth turned off mid-pairing ends it "Bluetooth off" the same way.
- **Stop and forget.** Stopping a pairing leaves the paired sensor as it was. Forget sensor removes its bond, in a build with the keys and when Bluetooth is allowed, and drops its record.

Bounds:

- Scans: the phone starts one no sooner than 10 s after its last, so its own starts stay at 3 in any 30 s, under Android's 5 shared with the pump's link. A scan that cannot start is tried again 30 s later. Every end stops the scan. blessed restarts a scan by itself 1000 ms after its own 180 s timeout, even one stopped in that second, so `BlessedSensorRadio` checks 1.5 s after each stop and stops such a scan again.
- Wake lock: a partial wake lock, "harmonic:g7", held from the start of a pairing until it ends, or until the paired sensor's link closes, with its own timeout of 11 min + 60 s + 10 s + 60 s.
- Logs: the app's own logs, Timber, the file log, harmonic-g7's log and so the problem report, name stages, results, counts and failure kinds only, never the code, an address, the shared key or a key value.

What the tests cannot show (`PairSensorTest`, against a fake radio and `FakeG7` with made-up keys):

- `BlessedSensorRadio` has no automated test: it needs a real Bluetooth stack. Every rule lives in `SensorDirect`, behind the fake. Its scan recheck rests on the bytecode of blessed's restart: a scan blessed restarts after a stop runs for up to 1.5 s before the recheck stops it.
- blessed's own logcat lines name the sensor's address and name, never the code or a key, which blessed never sees. The app does not collect logcat. blessed's logging is not switched off, since its logger is one static shared with the pump's link.
- Forget sensor with Bluetooth permission withdrawn leaves the bond in Android's list; the record is dropped, so the app never uses it, and it can be removed in Android's Bluetooth settings.
- If the pump's scans use up Android's 5 starts in 30 s, a pairing scan may find nothing until its next start; the 11-minute search absorbs that.
- An app or phone restart drops a pairing in progress; pair again. A pairing started while the background service is not running is not kept alive in the background.
- A paired sensor's "Bluetooth not allowed" is noticed only at a start, a pairing call, a Bluetooth change or the Pair sensor page coming back. Android ends the app when a permission is withdrawn, so the next start reads it.
- Not supported: Android 11 and earlier with Location off (scans find nothing; the pairing ends "Sensor not found"), and a G7 whose name starts with none of xDrip's four prefixes.
- Only Connor's check on the phone, with a build carrying the keys, can show that the filter finds his G7 with the screen off, that the sensor accepts the ported sign-on and Android's prompt appears, that the pump keeps its link and its readings while the phone pairs, and that a wrong code ends "Code didn't work" while the right one pairs.

## Reading the paired sensor

2026-12-20, piece 4c. `SensorDirect.fetch()` reads the paired sensor once: it finds it, takes its current reading and any readings missing from the last 24 hours, keeps them as the sensor's, and hangs up. Piece 6 calls it when the pump's reading is late; nothing in this piece calls it.

1. **Nothing to do.** In a build without the keys, with no sensor paired, without Bluetooth permission or with Bluetooth off, a fetch makes no radio call, and the Sensor row says which. While a pairing runs, or its reading window is open, a fetch does nothing: one scan and one link at a time. A fetch asked for while one runs joins it.
2. **Before any scan.** No saved key: "Couldn't connect", with no radio call. Android holding no bond with the paired address: "Couldn't connect", and the saved key is cleared, as xDrip clears a G7's once its bond is gone. Confirmed: services/Ob1G5CollectionService.java 1860–1862.
3. **When to scan.** The search lasts 11 minutes, about two of the sensor's wakes, as pairing's does, under a wake lock of 13 minutes. It scans by the paired address only, in low latency, as xDrip scans with a known address. Confirmed: services/Ob1G5CollectionService.java 585–588, 610–612, 1235. When the sensor's last reading time is known (set, not in the future, under a day old, and the last fetch did not end "Sensor not found"), its wakes are that time plus whole five-minute steps, and the phone scans only from 15 s before each to 45 s after, with the radio off between. xDrip times its wake the same way and wakes 15 s before it (g5model/DexSyncKeeper.java 17–18, 73–92; collector 1037); the 45 s after takes in xDrip's 5 s grace and is a guess. Otherwise it scans without a break until found or the deadline. At most three windows fit, so a fetch scans at most 3 minutes when the wake is known, and 11 after a miss. Scan starts keep pairing's 10 s gap, and every end stops the scan.
4. **The link.** Found, the scan stops and the phone connects. A link not ready within 30 s, or one that drops before the reading, is closed and the search goes on. On the link the phone signs on as a reconnect, with the saved key, and turns Control on at sign-on, as pairing does. It never asks Android for a bond: a sensor that asks for one is hung up, "Couldn't connect". Any failed sign-on, and Android dropping the bond during the fetch, end it "Couldn't connect"; the bond loss also clears the saved key. A sign-on that stalls 15 s, or no reading 10 s after sign-on, closes the link and the search goes on, as xDrip disconnects and tries again at its next wake (g5model/Ob1G5StateMachine.java 293–298, 722, 985–994). The deadline ends only the search: a link open then runs to its own end under its timers.
5. **The reading.** Its time is the phone's clock at arrival less the reading's age (g5model/EGlucoseRxMessage2.java 100–102), and that time becomes the sensor's last reading time whatever follows. The session started at arrival less the sensor's seconds since start (88–93). The value is kept, as the sensor's, when the state is usable and it is 1 or more: under 40 as LOW and over 400 as HIGH, with no number, as the pump's are, and the arrow from the sensor's rate on the pump's thresholds. Warming up stores nothing and reads "Warming up". A stopped, failed or expired state stores nothing and reads "Sensor ended"; SensorFailed11 and SensorFailedStart2, which xDrip counts as started, read "Sensor ended" too. Noise, calibration states, a transmitter problem and errors store nothing and leave the row on the last reading's age.
6. **Whether to backfill.** Not in the states xDrip's `readyForBackfill` excludes: warming up, stopped, unknown, needing a first or second calibration, errors (g5model/CalibrationState.java 152–154, called at Ob1G5StateMachine.java 1033). Otherwise the phone looks from 24 hours ago, no earlier than 5 minutes into the session, through the stored readings of every source to this reading, for the earliest step of more than 7 minutes, xDrip's gap (Ob1G5StateMachine.java 1096). With none, or when the lower bound is not before the reading (a session under about 5 minutes old, which xDrip also refuses to ask for, 1122–1125), it hangs up. Otherwise it turns Backfill on, then asks from 5 minutes before the gap, never before 5 minutes into the session, to this reading.
7. **The backfill.** The phone hangs up 500 ms after the latest Backfill notification, or 15 s after the request, whichever comes first, so a stream that keeps coming still ends: xDrip's re-armed hang-up and its 15 s timeout on the Backfill subscription (Ob1G5StateMachine.java 1041–1047, 1977). Each record is timed from this connection's session start plus its seconds (g5model/DexTimeKeeper.java 104–105), and kept when usable, 1 or more and no more than 24 hours old. A link that drops after the reading ends the fetch: the reading is kept, the backfill records collected on that link are lost, and the next fetch asks for them again, as the gap is still there.
8. **Ends.** Every end stops the scan, closes the link, cancels the timers and releases the wake lock. Past the deadline with no link open, a fetch ends "Sensor not found" if no link got ready, otherwise "Couldn't connect". Pairing, Forget sensor and Bluetooth turning off end a running fetch at once and store nothing more. The row's word survives a restart and stays until something changes it: the next fetch's end; a successful pairing, whose new record starts with none and whose reading then sets it as a fetch's would; or Forget sensor, which drops the record. A failed or stopped pairing leaves it. While a fetch runs the row shows the newest reading's age. Nothing schedules another fetch.

Where it differs from xDrip:

- **The link timers' outcome** is xDrip's: a stalled sign-on or no reading closes the link and the search goes on, rather than ending the fetch at once. A fetch that connected but got no reading ends "Couldn't connect", not "Sensor not found".
- **The backfill asks once, from the earliest gap.** xDrip asks for the newest gap only, per connection (Ob1G5StateMachine.java 1085–1125). Harmonic connects rarely, so it fills every gap in one ask. The window never reaches past 24 hours and 5 minutes, and a full day fits the 2800-byte cap: 288 records of 9 bytes are 2592 bytes, at most two more for the extra 5 minutes and the ends, 2610. Copies already held are dropped by the store's one-reading rule.

Why there is no timer on the phone: xDrip keeps a phone in step with the sensor, timing its next wake from the last reading and connecting 15 s before it (DexSyncKeeper.java 88–90; collector 1031–1038). Harmonic does not hold the sensor: the pump does, and the phone connects only when asked, so a fetch waits for the sensor's next advertisement, which comes with its next five-minute wake. A fetch can therefore take up to five minutes, or until the next wake, to find a sensor that is still talking to the pump.

Issue 124 cites xDrip's docs: a G7 that has gone about 15 minutes without a phone repeats each reading once a minute for up to 12 hours. Nothing in xDrip's G7 code or collector at 0c90cd2 mentions it (a search for "once a minute" and "repeat … minute" finds nothing), so it is **unconfirmed**, and nothing here relies on it.

The tests (`ReadSensorTest`, against the fake radio and `FakeG7` with made-up keys; the copy order in `PumpFirstTest`) pin each rule above with worked times. Only a real G7 can show:

- that the first fetch after pairing a new sensor finds it, and that a fetch finds the G7 inside its window with the screen off and reads it while the pump keeps its own link;
- that the stored value, time and arrow match the pump's own screen for the same reading;
- that a backfill after a gap fills it, and the sensor's stream goes quiet within 500 ms of its last record;
- that the G7 accepts a phone that connects only now and then, hours apart (issue 124's open risk);
- the once-a-minute repeat, if a fetch is tried after 15 minutes away;
- how long after its reading time a G7 stays connectable, which decides whether 15 s before and 45 s after is the right window. A G7 that always advertises later than that is missed in each window: a windowed fetch then ends "Sensor not found", the continuous one after it reads, and they alternate.
