# ADR 219 — Control-IQ's state is followed in the background

Status: accepted with the pull request for issue #219, 2026-12-22.

## Context

A tuning round (#226) starts when Control-IQ is turned off at the pump and ends when it comes back on. The app read that state only in the activity, so with no screen open it stayed at whatever it last was.

The pump service already received the answer. PumpX2 asks for it when the pump announces a change of its home screen or of Control-IQ, and `HarmonicSuggestions` asks at each new glucose reading. Only Sleep was kept from it.

## Decision

1. **One listener in the pump service, `ControlIqWatch`,** reads on or off from every such answer, whoever asked.
2. **The service's five-minute refresh asks too, and so does each new connection.** Glucose readings stop while a sensor is changed or warms up, and an announcement can be lost with the connection. Both are the read request the app already makes.
3. **An answer stands for 11 minutes, only while the pump is connected, and only on the connection it came on.** Eleven is two refreshes missed and a minute for the answer, so one lost reply does not read as unknown. Its age is measured by the time since the phone started, which nobody can set. After a reconnection the state is unknown until the pump answers again, because Control-IQ can have been switched meanwhile.
4. **A stretch of over 11 minutes with no answer is recorded as a gap,** also when the state is the same after it. Off before and off after does not mean off all through. The time of the last answer is kept in a file of its own (`confirmed`), by the clock and since the phone started, so a gap is found after the app was not running too. `gaps(since)` gives them, the one there is now included. Whoever relies on a stretch being off asks for the state, the changes and the gaps.
   A phone clock set back by over a minute between two answers is recorded as a gap too, from what it would have read until what it read. What happened after it can be dated before the round it belongs to, so `gaps` gives it for any time before the first of the two. A round started just after the clock was set back is therefore not vouched for either, until the clock reads again what it had.
5. **A change has two times:** when it was noticed, and when Control-IQ was last known to be the opposite. The change came between them.
6. **Changes and gaps are JSON lines in `files/harmonic-control-iq/changes.jsonl`,** as suggestions and pre-boluses are kept. The first answer ever is a line too, so the record says where it starts. It is never trimmed: a line is about 80 bytes. A change is told to whoever listens before it is written. One that could not be written keeps its time and is written at the next answer. The lines are forced to the disk before the last answer's time is moved on. So if the app ends before they are written, the next start still counts from the last answer that was, and finds a gap once that is over 11 minutes ago.
7. **The pump's history fills a gap in one direction only:** a record of the closed loop starting proves that Control-IQ was on then. See below.
8. **The record goes to a new phone** with the rest of the history ([ADR 187](adr-187-backup.md)): rounds are judged by it. The last answer's time (`confirmed`) stays behind: it is kept in part by the time since the old phone started, which on another phone can read as a clock set back by days. The new phone counts from the record's last line instead, so it has a gap from then until the pump's first answer there. Like everything else, the record goes to no cloud backup.

## What the pump's history shows

The pump writes a type 230 record at each change of its control mode: the new mode, the one before (no control, open loop, no sensor, closed loop) and its own time. The history fetch stores every record, so these arrive after time away with no request of their own.

Looked at in 2,000 records (10 hours) read from Connor's pump on 2026-12-21, with Control-IQ on throughout: 14 of them were type 230. Six times the pump went to "no sensor" and six times back from it to the closed loop; the other two are one suspend and its end.

* **It can show that Control-IQ was on.** The closed loop does not run with Control-IQ off. So when Control-IQ was off before and after a gap and a record in the gap enters the closed loop, that is a change to on at the pump's time, and one back to off by the gap's end. The gap stays, with that time in it.
* **It cannot show when Control-IQ was turned on.** In that sample every entry into the closed loop was a sensor or a suspend ending. With no sensor at the time, the first such record comes later than the switch.
* **It cannot show that Control-IQ was turned off.** The pump leaves the closed loop for a lost sensor and for a suspend too. What it writes when the wearer turns Control-IQ off has not been seen. So leaving the closed loop is not read as anything.
* **No such record is no proof of off.** One may be missing, or there was no sensor. So a gap with nothing in it stays a gap.

The times are moved onto the phone's clock by `PumpClock.inSequence` ([ADR 181](adr-181-advisor-instants.md)). It is given the bolus and basal records as well, so that it sees whether the pump's records run on: the longest without either was 7 minutes in the sample. A record is used only when the first and the last moment it can be from are both in the gap, and not within a minute of the last answer before it. A gap is looked at after each fetch for a day.

PumpX2 also names a type 244 record, "AA Enable Setting Change", with one byte for on or off. That would be the wearer's own switch. The sample has none, as nothing was switched in it, so it is not used. Look for it, and at what type 230 says, in the history after the first round: with both confirmed, history could date the switch itself.

## Not chosen

* **The activity's value, moved to the service.** It is ControlX2's, has no time, and never turns unknown.
* **The 15 minutes a Sleep answer stands for.** That one only decides whether a notification is quiet. (It is gone since 2026-12-28, #377: Mute's own hours decide that.)
* **A table in a database.** It would need a schema change for a few lines a week.
* **Telling a gap in the stream of changes.** A gap has no moment to tell it at: it grows until the pump answers.

## Limits

* Control-IQ switched and switched back between two answers up to 11 minutes apart, with the pump's announcements lost, leaves no trace.
* Android can delay the refresh while the phone sleeps. Then the state turns unknown and a gap is recorded, rather than a stale state kept.
* A phone clock set back and the phone started again, both while the app was not running, can hide a gap: when the clock then reads later than the last answer but within 11 minutes of it, and the phone has been on for less than 11 minutes longer than it had been at the last answer.
* Control-IQ switched and switched back while the phone could not write either, with the app ending within 11 minutes of the last answer it did write and starting again in that time, leaves no trace.
* A pump clock set twice while the phone was away can put a closed loop up to 15 minutes from its time, where the pump's records do not show it (ADR 181).
* A gap that ends with Control-IQ on keeps its one change, at the time it was noticed. Only the gap says when the loop ran.
* That a real pump announces the change at once is PumpX2's reading of it, and was not tried on a pump here. That Control-IQ off stops the closed loop records is taken from what the modes mean, and was not tried either.
