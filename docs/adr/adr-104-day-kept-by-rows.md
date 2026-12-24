# ADR 104 — Day keeps each day and month by the rows it reads

Status: accepted, 2026-12-17. Amends `adr-11-engine-answers.md` points 2, 3 and 6 for Day's days and months; the Overview, the frame and Insights are unchanged. Points 2, 3 and 5 are replaced by `adr-152-engine-runs-once.md`: a finished day no longer follows new readings, and the digest is made from one digest per date. Since #230 no day or month is kept: Kotlin works each out from the store whenever it is shown, in a fraction of a second.

## Decision

1. **A day and a month of the date picker are kept by a digest of the rows they read**, in the phone's own file beside the store (`harmonic.sqlite.kept.sqlite`, `harmonic_data/answers.py`'s `_Pass.kept`), not by the store's revision. While the digest is unchanged, the kept answer is current and the engine computes nothing.
2. **The digest follows the engine's reads**, as the pinned engine makes them:
   * **A day:** every reading, bolus, basal, pump event and carb entry from three days before it to three days after, which covers the findings' two days of context and the timeline's padding. Then the last programmed basal before that, the prompts' answers, and the pump settings' capture count and newest stamp (captures are only ever added).
   * **A day in the engine's last 31 days:** the store's revision as well. Its findings are attributed over the 30 days up to the newest reading, so any new reading changes them.
   * **A month:** its days and nine days either side, which covers the navigator's week of pad and the low reads' margin, plus the same prompts and settings.
   * **A low across an edge:** where the window's first or last reading is at or under 70, the store's revision is added, because the engine's low reads grow past their edge.
3. **The digest is taken before the computation**, so a write landing during it leaves the kept answer older, never newer.
4. **Day shows what is kept the moment it asks** for a day or a month, beside whatever the engine is computing (`EngineDay.open`, `month`). Before this, the kept day was read only after the frame had been computed in its turn.
5. **A kept answer that is current is not computed again.** Before Day opens a day, the latest day and its month are worked out at each ask (at start, and after each write while Harmonic is on screen), so the default view is current when Day opens.
6. A new engine version deletes the kept file along with the derived-results file (`Engine.forgetOtherEngines`). Since #230 Kotlin keeps the answers, each under a number that changes with the way it is worked out (`Analysis`).

## Why

Every new reading, every five minutes, advanced the store's revision. So every kept day and month went out of date, and each was recomputed when opened. Measured on a snapshot of Connor's own history on the Mac, through `answers.day` and `answers.navigator`:

* After one new reading, 41 of the last 75 days and 2 of 3 months stay current.
* None of the 43 kept answers differs from a fresh computation.
* Opening a day older than 31 days after a new reading takes 23 ms instead of 347 ms.
* Opening last month takes 32 ms instead of 66 ms.

## Costs and limits

* Today and the last 31 days are still computed again after every new reading: about 0.56 s each on the Mac. That is the engine's attribution window. Making it cheaper is the engine's to change (harmonichq/harmonic), for example by sharing the 30-day evaluation across days.
* Reading a kept answer now takes a digest: about 20 ms on the Mac, against 7 ms before.
* The digest's windows mirror the pinned engine's reads. An engine update that widens a read needs these windows widened too. The Python test `test_a_kept_day_equals_the_engines_after_writes_elsewhere` checks one such case on the synthetic store.
* Nothing is computed while Harmonic is off screen, as in ADR 11.
