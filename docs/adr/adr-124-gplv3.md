# ADR 124 — The app is GPLv3, to take in xDrip's G7 code

2026-12-20. Issue #124.

## Context

Issue #124 has the app read the Dexcom G7 directly, so the Dexcom app can be uninstalled. That code is ported from xDrip+ (NightscoutFoundation/xDrip), which is licensed under the GNU General Public License, version 3. Taking xDrip's code and the app becoming GPLv3 were accepted on the ticket. Until this record, this repository had no license.

## Decision

**Harmonic's code in this repository is licensed under the GNU General Public License, version 3** (`LICENSE`, the FSF's text unaltered). **The app as built and published is distributed under the GNU General Public License, version 3**, because it will contain xDrip+ code.

Version 3 only. Connor granted GPLv3, and xDrip+ states no later version, so neither this record nor `NOTICE` extends the license to any later version of the GPL.

**ControlX2's files.** This repository is a fork of ControlX2 (jwoglom/controlX2), whose author states no license for it. Its issue asking about licensing for forks, jwoglom/controlX2#165, is open and unanswered. On 2026-12-20, told both, Connor accepted that risk: the work goes ahead using ControlX2's code without waiting for an answer. This record does not claim that ControlX2's author licensed his code, under GPLv3 or anything else.

**Harmonic's engine.** The app carries a copy of Harmonic's engine (harmonichq/harmonic). Connor, its copyright holder, offers that copy under GPLv3 as well. Asked on 2026-12-20 "Do you grant GPLv3 on the engine copy that ships inside the app?", he answered "Grant GPLv3". harmonichq/harmonic itself stays PolyForm Noncommercial 1.0.0.

**Third-party parts named in `NOTICE`** are under licenses compatible with GPLv3: oref0, lodash, Moment and Moment Timezone (MIT), quickjs-kt (Apache 2.0), and should.js (MIT, tests only, not in the app). This record makes no claim about the rest of what the app carries.

Amended 2026-12-22 (#190): of these, only oref0 (MIT) remains, for the parts of it copied in Kotlin into Harmonic's code; lodash, Moment, Moment Timezone, quickjs-kt and should.js are removed from the repository and the app.

**Google Play Services.** The app links Google Play Services (wearable), a proprietary library that came with ControlX2's service. xDrip+ itself links the same library. This record does not settle whether a GPLv3 app may link it, and removing it is not part of this ticket.

## Consequences

- Anyone who receives the APK may use, change and pass it on under GPLv3, the engine's copy included. This cannot be withdrawn from copies already taken.
- xDrip's line in `NOTICE` arrives with xDrip's code, naming the files taken and the xDrip commit they came from.
- If ControlX2's author later states a license, it is recorded in `NOTICE`, and upstream's license file is kept beside this repository's `LICENSE` rather than replacing it.
- If ControlX2's author objects to this fork's distribution, that is a takedown request to handle then. Connor accepted this on 2026-12-20.
