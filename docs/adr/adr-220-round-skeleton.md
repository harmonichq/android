# ADR 220 — A round ends at the first thing on record, and is judged once the pump's history confirms it

Status: accepted with the pull request for issue #220, 2026-12-22.

## Context

Four kinds of tuning round are to come (#226). [ADR 228](adr-228-measured-correction-factor.md) has the words. All of them start, end at something the wearer does, and may give readings. The app can be closed, killed or out of the pump's reach while a round runs, and what it missed comes back at different times: logged carbs at once, Control-IQ's state at the pump's next answer, boluses with the next fetch of the pump's history.

## Decision

1. **One module, `TuningRounds`, runs rounds of every kind.** A kind is a name to it. It has no rules of any kind's: a kind starts a round, has it log carbs, and judges it.
2. **A round starts only while the pump says Control-IQ is off.** With it on or unknown the start is refused, with the reason.
3. **What ends a round is worked out from records that last**, never only from what was seen live: the pump's history, both carb logs, and `ControlIqWatch`'s changes and gaps ([ADR 219](adr-219-control-iq-state.md)). A restart is then no special case. A bolus seen while it is delivered ends the round at once; the pump's history says the same later. A bolus ends a round at the time it began. The pump writes a record then and another when it is over (type 280, status 1 and 0 in tconnectsync's list of the pump's records), and only the second says how much went in.
4. **The earliest ending wins, and can be corrected until the round is settled.** After an absence, carbs from 04:00 are known before a bolus from 03:00. The round ends at 04:00 at once, so nothing takes it as running, and at 03:00 when the history comes. It is settled at the end of a fetch, when all of these hold: every record was read; no record of the pump's is missing between the last one before the round and the newest; the newest is from after the ending, and no bolus begun before it is still being given; and the pump has said since the ending what Control-IQ is. So a bolus or a change to on that the pump's history shows late can still end it earlier. A record the pump failed to give in three fetches is not waited for: the round settles, and the time it may be from is kept with the round as missing, so its kind can call it spoiled for that. Only a settled round can be judged. That takes up to about ten minutes after the ending, and longer while the pump is away.
5. **The kind judges, not this module.** A bolus can spoil one round and be the expected end of another. This module gives what ended it, when, its own carbs, and the gaps in it. The kind answers counted, or spoiled with one of a fixed list of reasons.
6. **A gap in what is known of Control-IQ never ends a round.** The gaps `ControlIqWatch` has in the round are kept with it when it is settled, so its kind can call it spoiled for one. This module does not follow Control-IQ itself. When Control-IQ is found on after a gap, the round ends when it was found, and the gap says how much earlier it can have been. A round that runs while the pump says Control-IQ is on ends, whatever the phone's clock did meanwhile.
7. **A round's own carbs carry its id in the entry's note.** The source stays `manual`. The engine takes a manual entry as the wearer's own word that carbs were eaten, so with a new source Day would ask about the rise they caused. The note is in the same write as the entry, so an app that ends right after it still knows whose they are.
8. **Carbs count from when they were eaten, not when they were logged.** Carbs logged in answer to Day's low prompt are rescue carbs.
9. **Rounds and readings are lines in one file, `files/harmonic-tuning/rounds.jsonl`,** only ever added to. A verdict and its readings are one line, so a crash cannot keep one without the other. A reading marked as not counted stays.
10. **A round keeps when the pump first said that Control-IQ is on after it.** The screen asks for Control-IQ back from the ending until then ([the design](../design/tuning.md), step 5), and turning it off again next week must not bring that back. It comes from the pump's own answers alone, never from its history, and does not wait for the round to be settled.
11. **The file goes to a new phone and to no cloud backup** ([ADR 187](adr-187-backup.md)). It is history that cannot be made again, and the records it is worked out from go too, so a running round goes on there.

## Not chosen

* **Settling when only old records are missing,** as the app does for insulin on board. An old record can still be a bolus in the round.
* **Holding an ending back until it is certain.** With the pump out of reach the round would look like it still runs for hours after the wearer ate.
* **A callback that each kind registers to judge its rounds.** A kind may need the wearer's answer first (that no carbs were eaten), or glucose that comes later. An ended round without a verdict waits, also across a restart.
* **A table in a database.** It would need a schema for a few lines a day.

## Limits

* The watch's carbs go in the bolus request log first and in the engine's carb log a moment later (#316), so both are read. Once the carb log has taken an entry, only the carb log says what became of it. The watch sends no signal when it logs some: they are noticed at the pump's next answer about Control-IQ, within about five minutes, and dated right.
* Carbs that are logged after a round is settled do not reopen it. A kind can mark its reading as not counted.
* A bolus still being delivered when a round starts ends it. A carb-ratio round, which has a bolus of its own, has to start once that is in.
* The pump's records are those of the pump connected now. A pump replaced during a round leaves its boluses out.
* A phone clock set back to before a round's start hides boluses and carbs until it is past the start again, and holds the round open until it is past the ending. One set back shortly before a start can let Control-IQ turned on before that end the round. Both are in the round as a time not confirmed.
* A bolus whose second record the pump never writes, or fails to give, does not end a round: it may have been canceled with nothing given. It holds the round open until the next bolus, and the time from its start until that one is then kept with the round as missing.
* Nothing here was tried on a real pump.
