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
