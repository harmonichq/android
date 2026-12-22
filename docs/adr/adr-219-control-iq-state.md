# ADR 219 — Control-IQ's state is followed in the background

Status: accepted with the pull request for issue #219, 2026-12-22.

## Context

A tuning round (#226) starts when Control-IQ is turned off at the pump and ends when it comes back on. The app read that state only in the activity, so with no screen open it stayed at whatever it last was. The pump's history as the app reads it has no record of Control-IQ going on or off.

The pump service already received the answer. PumpX2 asks for it when the pump announces a change of its home screen or of Control-IQ, and `HarmonicSuggestions` asks at each new glucose reading. Only Sleep was kept from it.

## Decision

1. **One listener in the pump service, `ControlIqWatch`,** reads on or off from every such answer, whoever asked. It sends nothing.
2. **The service's five-minute refresh asks too.** Glucose readings stop while a sensor is changed or warms up, and an announcement can be lost with the connection. It is the read request the app already makes, once more every five minutes.
3. **An answer stands for 11 minutes, and only while the pump is connected.** Eleven is two refreshes missed and a minute for the answer, so one lost reply does not read as unknown. When the connection is lost the state is unknown at once. An answer dated ahead of the phone's clock, which was then set back, counts as none.
4. **Each change is a JSON line in `files/harmonic-control-iq/changes.jsonl`,** as suggestions and pre-boluses are kept. The first answer ever is a line too, so the record says where it starts. It is never trimmed: a line is under 80 bytes.
5. **A line has two times:** when the change was noticed, and when the pump last answered the opposite. The change came between them. After hours away from the pump the first alone would be wrong by hours. The second is left out when the app started in between, because it is not kept across a restart.
6. **Unknown is not recorded.** It is the lack of an answer: a process that has ended cannot write it.
7. **The record goes to a new phone** with the rest of the history ([ADR 187](adr-187-backup.md)): rounds are judged by it. Like everything else, it goes to no cloud backup.

## Not chosen

* **The activity's value, moved to the service.** It is ControlX2's, has no time, and never turns unknown.
* **The 15 minutes a Sleep answer stands for.** That one only decides whether a notification is quiet.
* **A table in a database.** It would need a schema change for a few lines a week.

## Limits

* After a connection lost and regained within 11 minutes, the last answer stands until the next one, at most about five minutes later.
* Android can delay the refresh while the phone sleeps. Then the state turns unknown rather than stale.
* Control-IQ turned off and on again between two answers, with the pump's announcements lost, leaves no line.
* That a real pump announces the change at once is PumpX2's reading of it, and was not tried on a pump here.
