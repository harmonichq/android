# ADR 124 — The G7 sign-on stays xDrip's Java; Harmonic's G7 code is Kotlin

2026-12-20. Issue #124, piece 4a.

## Context

Issue #124 has the app read the Dexcom G7 directly. xDrip+ (NightscoutFoundation/xDrip, GPLv3) already signs on to a G7 and reads it; `docs/adr/adr-124-gplv3.md` made the app GPLv3 so its code can be taken in. The G7 sign-on also needs three key values that xDrip does not keep in its source: it publishes them as a QR its users scan.

## Decision

**What was ported.** The `harmonic-g7` module takes xDrip's G7 sign-on, libkeks (package `jamorham.keks`, 22 files), and its crypto test, KeksCryptoTest, at commit 0c90cd2. They are edited only as far as Java and this app need: Lombok written out as plain Java; one call in DSAChallenger named by its class (BouncyCastle's jdk14 build hides the static import); the log forwarded to a settable sink that prints nothing by default, with no received bytes printed; and what the G7 phone path never runs removed from Plugin (the Dexcom ONE and Pairing paths, xDrip's plugin interface and singleton, unused persistence channels and states, and Config's unused keys). The test's Truth assertions became JUnit ones; its recorded vectors are unchanged.

**What was left behind.** libkeks' Umbilical (a coverage harness) and xDrip's IPluginDA interface; xDrip's plugin Loader, Registry and Download, which fetch plugins from the network; and every g5model file except the G7 messages G7Messages is derived from (BaseMessage, BaseGlucoseRxMessage, EGlucoseTxMessage, EGlucoseRxMessage2, BackFillTxMessage2, BackFillControlRxMessage, BackFillStream, DisconnectTxMessage, CalibrationState, BluetoothServices). G5, G6 and Dexcom ONE code stays behind.

**Java and Kotlin.** The sign-on stays Java, so it can be diffed against upstream file for file. Harmonic's own G7 code (the session, the messages, the key loader, the fake sensor) is Kotlin, like every other harmonic-* module.

**Packages.** Everything is under `com.harmonichq.g7`, as docs/HARMONIC.md puts Harmonic's code under `com.harmonichq`; xDrip's `jamorham.` prefix became `com.harmonichq.g7.`.

**Dependencies.** The module reuses `org.bouncycastle:bcprov-jdk14:1.77`, the artifact the app already ships. No Lombok, no Truth, no other BouncyCastle artifact. It is a plain Kotlin/JVM module, so its tests need no Android.

**Bluetooth.** The Bluetooth link (piece 4b) uses blessed-android 2.4.0, already in the app, not xDrip's RxAndroidBle. The session here has no I/O: bytes go in, and the writes to make come out.

**The G7 keys.** The three key values are never committed: not in code, tests, fixtures, pictures or logs. They are most likely Dexcom's own credential, and xDrip keeps them out of its source. A build gets them from the git-ignored `harmonic-g7/g7-keys.txt`, which `harmonic-g7/get-g7-keys.swift` writes from xDrip's published key QR; the build packages that file when it is there. There is no key import and no key screen. CI-built and published APKs have no key file, so they carry no keys and their direct link stays off. A build from a developer's Mac carries them and must not be published. Connor decided this on issue 124, 2026-12-20: "I want the same legal distancing, but without the shitty user experience".

## Consequences

- Tests use made-up keys only; CI, which has no key file, runs them all.
- The direct link works only in a build made with the key file. Piece 4b serves "no keys in this build" when `G7Keys.bundled()` is null.
- If xDrip moves its key QR or changes its format, the script fails with its reason, and the developer saves the image or pastes the text by hand. Builds already made are unaffected.
- Whether a real G7 accepts what the port sends is shown only on a real sensor, after 4b.
