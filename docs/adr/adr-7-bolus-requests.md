# ADR 7 — Bolus requests: sent once, judged late, read back

2026-12-16. Issue #7 (A5). The rules come from the system spec's "Phone and watch messages" in `harmonichq/garmin`. This page records how the phone keeps them, in `harmonic-bolus` (`com.harmonichq.bolus.BolusRequests`). Every Harmonic bolus path uses it: the Bolus panel, the watch's messages, the notification.

## What can happen to a bolus

- A bolus goes to the pump at most once per request id, in hundredths of a unit exactly as asked (tenths until 2026-12-17; see the last section).
- `sent` only when the pump said it accepted the bolus, or later shows its number running or as its last bolus. `notSent` only for a request that stopped before the bolus message could leave. Anything else is `noAnswer`, and it never becomes `notSent`.
- One bolus at a time, on the whole pump. A new Harmonic bolus is refused while another is sending, running, unanswered, canceling or cancel-unanswered, while ControlX2 has a bolus of its own in flight, and while the pump reports any bolus running.
- A check reads the pump and never sends anything.

## Decisions

1. **Sixty seconds on two clocks.** A request's age is the phone's clock minus its `sentAt`. It is late when its age is over 60 seconds, or when `sentAt` is more than 10 seconds ahead of the phone's clock. A late bolus answers `notSent`, late carbs `notLogged`, a late cancel `cancelNoAnswer`.
   - Why 10 seconds ahead: the watch gives up after 70 seconds (rule 8). If its clock runs ahead of the phone's by up to 10 seconds, a request the phone still takes is at most 70 seconds old, so the phone never starts a bolus the watch has already shown as No answer.
   - A watch clock ahead by more than 10 seconds makes fresh requests refused, which shows at once as Not sent. A watch clock behind the phone's only shortens the 60 seconds. Garmin Connect sets the watch's clock from the phone, so in practice they agree within a second or two.
   - The phone judges the age twice: when the request arrives, and again just before the message that delivers insulin. A bolus that turns late while the pump grants permission is not sent, and the phone cancels that permission (decision 6).
2. **Storage.** One append-only file, `files/harmonic-bolus/requests.log`, one line per write, flushed to disk before the next step runs. Every id is kept for good. A line cut off by a crash is dropped when the file is read again; its write never finished, so nothing acted on it.
   - When the file is created, its folder is flushed to disk too, and when the folder is created, the app's files folder, so both survive a crash.
   - Every field is checked before a line is written, and each line goes out in one write. An id the log cannot hold is never written.
   - If the file cannot be read, Harmonic boluses stay off.
   - If a write fails, the log takes no more writes in this process, rather than add a line after a broken one. Harmonic boluses stop: a bolus answers `notSent`, or `noAnswer` if its bolus message may have gone; carbs answer `notLogged`; a check `noAnswer`. A cancel is still sent to the pump, because a cancel cannot deliver insulin; it answers `cancelNoAnswer` and is not stored, so the same id again sends it again. `available` reads false, so a screen can say so. A restart reads the file again.
3. **The steps of a bolus, and a restart at each.**
   1. The request is stored as `sending` before the pump is asked anything.
   2. The phone reads the pump's current and last bolus. It goes no further if the pump does not answer, is running any bolus, or an earlier Harmonic bolus is still unresolved (decision 12). Nor does a Finish go further when a suggested bolus since makes its dose out of date ([ADR 399](adr-399-pre-bolus-target.md)); that is looked at again just before step 4.
   3. The pump grants permission and gives the bolus a number. With carbs, the carbs entry is sent first, as ControlX2's Bolus window does.
   4. The phone stores the pump's number and marks that the bolus message may now reach the pump, then sends it.
   5. The pump's answer is stored: `sent`, or `notSent` if it refused.

   A restart before step 4 leaves the bolus `notSent`: the message that delivers insulin was never sent. A restart after step 4 leaves it `noAnswer` until a check finds out. A restart after step 5 keeps the answer.

   A request that stops mid-step for any other reason, an error or a cancellation included, is settled the same way at once: `notSent` before step 4, `noAnswer` after, and a cancel `cancelNoAnswer`. Then the bolus in flight is handed back if nothing else is in progress.
4. **Waiting for the pump.** Each message waits up to 10 seconds for its answer. A dropped connection ends the wait within a fifth of a second. Either way the answer is `noAnswer` once the bolus message may have gone, and `notSent` before.
5. **Check.** It reads the pump's current bolus and its last finished bolus. Every bolus status the pump sends counts the same way, whoever asked for it: Harmonic's check, cancel and watcher (decision 13), and ControlX2's own status reads. A current-bolus status alone or a last-bolus status alone counts for what it shows.
   - A `noAnswer` bolus becomes `sent` only when the pump shows its number running, or as its last bolus.
   - A `cancelNoAnswer` bolus becomes `canceled` only when the pump shows its number as its last bolus, with what that report says was delivered.
   - Otherwise it stays as it was. It never becomes `notSent`. The pump's last-bolus report can lag a bolus that has just finished, so a bolus that is not running and not yet the last one may still have delivered insulin. (The first version inferred `notSent` from a lower last-bolus number; review found that lag could make a delivered bolus read as never sent.)
   - A `sent` bolus reports `running` while the pump runs it, and what was delivered once the last-bolus report shows it. If the pump cannot be read, nothing changes.
   - A bolus number means something only on its own pump. Each bolus stores the serial of the pump that gave its number, and a status from any other pump never moves it on. Such a status still counts toward whether the connected pump is idle (decision 12).
   - Once a pump with another serial is connected, a bolus from the old pump stops counting as in progress: it blocks neither Harmonic's next bolus nor ControlX2's, before or after a restart. Its stored outcome stays, `sent` included, and its delivered units stay unknown unless the old pump reconnects and reports them.
6. **Cancel.**
   - A bolus the pump was never asked for is stopped on the phone and answers `canceled`, with delivered empty: only the pump reports a number.
   - Otherwise the phone asks the pump to cancel it, then reads the pump. Delivered is reported only from the pump's last-bolus report for this bolus's number, in thousandths of a unit, exactly as the pump reports it. It is never 0, or any other number, by inference.
   - If the pump shows the bolus not running but its last-bolus report has not caught up, the phone reads again every second for up to 10 seconds on its monotonic clock, the reads included, so slow reads cannot stretch it.
   - Then: the last-bolus report shows it, `canceled` with that number; the pump shows it not running, `canceled` with delivered empty, which a later last-bolus report that shows it fills in (#399); no answer, or the bolus still running, `cancelNoAnswer`, and a cancel can be tried again.
   - A bolus the pump finished before the cancel answers `canceled` with everything delivered.
   - A cancel that stops mid-step, an error or a cancellation included, stores both the cancel and its bolus as `cancelNoAnswer`, so the same id again answers that rather than `canceling`.
   - A cancel never waits behind reads: a check's reads and the reads that watch a Harmonic bolus (decision 13) give the pump up as soon as a cancel is waiting. ControlX2's own cancel never passes through this layer, so nothing of Harmonic's stands in front of it either.
   - A bolus whose number belongs to another pump than the one connected is not cancelled on this one; the cancel answers `cancelNoAnswer`.
   - A permission the bolus will not use (carbs refused, or the bolus late or stopped before its message) is cancelled with the pump's cancel message. This is Harmonic's own choice: ControlX2's Bolus window never hands back an unused permission. (The first version of this record said it followed ControlX2 here; it does not.)
7. **A check or cancel naming a bolus the phone never got** records that bolus as `notSent`. If the bolus arrives later, it is not sent.
8. **The message the pump gets.**
   - Total = hundredths × 10 milliunits.
   - Type is standard (8), plus 1 with the whole amount as food when there are carbs. In numbers, because PumpX2 1.9.3 gave its labels for them other values.
   - Correction, blood sugar and insulin on board are all 0, because this layer has no calculator.
   - The Bolus panel's calculator (A4) may add the correction split and blood sugar later.
9. **The path to the pump is ControlX2's.**
   - Messages go through CommService's handler, and the bolus through ControlX2's signed bolus path. The phone writes a fresh signing secret into the same setting ControlX2's confirmation uses.
   - ControlX2's connection check and its "actions affecting insulin delivery" setting still stand in front of the pump, and this layer refuses up front when either is off.
   - ControlX2's phone confirmation is skipped for these requests, as decided. It stays for ControlX2's own screens.
10. **Ids** are any printable characters without spaces, up to 64. A request with another id is answered (`notSent`, `noAnswer`, `cancelNoAnswer` or `notLogged`) and not stored.
11. **Logged carbs** are stored in the same file, timed at their `sentAt`, for the engine's carb log to read.
12. **An unresolved bolus stops holding the pump once the pump is idle.** A `noAnswer` or `cancelNoAnswer` bolus counts as in progress until the pump reports no bolus running on two reads at least 10 seconds apart. A read showing any bolus running starts the count again. The 10 seconds are measured on the phone's monotonic clock (time since boot), which a wall-clock change cannot move, and the count is kept in memory: after a restart it starts over. After that it is no longer the phone's current bolus, and a new one may be sent. Its stored outcome stays as it was, and a later read can still move it to `sent` or `canceled` if the pump shows its number. Without this, one unanswered bolus would block every Harmonic bolus for good.
13. **One bolus in flight between Harmonic and ControlX2.** Pump replies carry no request id, so the two must never wait on bolus replies at once. One record per process (`BolusOwner.process`) says who owns the bolus in flight: nobody, ControlX2 or Harmonic.
    - Harmonic owns it from the moment a bolus is accepted for sending until none of its boluses is in progress. While ControlX2 owns it, a Harmonic bolus answers `notSent` before the pump is asked anything.
    - While Harmonic owns it, the phone reads the pump's bolus status every 10 seconds until nothing Harmonic sent is running or unresolved, then hands it back. A bolus nobody checks still hands it back when it ends.
    - After a restart, a bolus stored as running owns nothing until a pump read shows it running. A bolus stored as unresolved owns again at once, and the reads above settle it.
    - A ControlX2 bolus stored in its settings as waiting for confirmation (`initiateBolusRequest`, `initiateBolusTime`) counts as ControlX2's until its window ends: 60 seconds, or the watch auto-approve time plus 30. That holds across a restart. The window is judged as ControlX2 judges it: still open while the stored time is less than the window ago, so a time ahead of the clock (the clock moved back) still counts. While it does, a Harmonic bolus answers `notSent`.
    - ControlX2 owns it for each of its own bolus steps: a bolus request from its phone or watch screens, a confirmed bolus, and a pump message carrying a bolus permission, carbs entry or bolus. Each step holds it for ControlX2's confirmation time (60 seconds, or its watch auto-approve time plus 30 seconds) plus 30 seconds. While Harmonic owns it, those steps are dropped before CommService handles them.
    - Each reply that answers a question Harmonic asked is marked as Harmonic's on ControlX2's pump thread, as it arrives, before ControlX2 caches or forwards it. A marked reply never reaches ControlX2's response cache, its watch, its phone screens and error alert, its bolus broadcasts or its in-progress bolus number, whoever owns the bolus by then.
    - Only marked replies are dropped. Every other reply reaches ControlX2 as before, whoever owns the bolus: its own cancel confirmations and bolus status always arrive. (The previous version also dropped every bolus reply while Harmonic owned the bolus; review found that hid ControlX2's own cancel and status.) A reply to Harmonic that arrives after Harmonic stopped waiting for it is not marked and reaches ControlX2 like any other.
    - The pump's own "a bolus is running" covers boluses started anywhere else, on the pump or by another app (decision 3, step 2).
    - ControlX2 files changed for this:
      - `CommService.kt`: one gate before its message switch, the reply mark, and the pump's serial for the link.
      - `CommServiceCallbacks.kt`: one method, false by default, asking whether a reply is Harmonic's.
      - `PumpCommHandler.kt`: a marked reply is not cached, forwarded, broadcast or recorded as ControlX2's in-progress bolus.
      - `MainActivity.kt` is unchanged: marked replies never reach it.
14. **One instance per process.** `BolusRequests.open` returns the same instance for a folder for the life of the process, and the pump link is one object that CommService attaches while it runs. A recreated service reuses both, so there are never two instances, each with its own idea of what is in flight, over one file. If the log cannot be read, `open` fails the same way until the process restarts.

## Settled by A6

The watch spec put `delivered` in tenths of a unit, but the pump reports thousandths, and a partial bolus can stop between tenths. The spec was widened (garmin W3): `delivered`, `iob` and the units in `boluses` travel in thousandths, exactly as the pump reports them, and the watch rounds them to the nearest tenth only to show them. The watch link (`harmonic-watch`, issue #8) sends this layer's numbers unchanged.

## Hundredths, 2026-12-17

Connor: "insulin amounts are two decimal places, not 1". A bolus is asked for, stored and sent in hundredths of a unit.

- The t:slim X2 delivers in 0.01 U steps: PumpX2's `InitiateBolusRequest` takes milliunits, its own notes record a 0.13 U bolus delivered as 130, and ControlX2's Bolus window fills its dose to two decimals.
- The pump's smallest bolus is 0.05 U (`InitiateBolusRequest.MIN_BOLUS_MILLIUNITS`, which the message itself enforces, and ControlX2's Bolus window refuses less). A bolus under 0.05 U answers `notSent` before the pump is asked anything; `BolusRequests.MIN_HUNDREDTHS` is that floor, and the Bolus panel reads it.
- The request log's lines are now version 3, with units in hundredths. A version 2 line, written in tenths, is read as ten times its units, so a phone updated with a bolus in its log keeps it exactly.
- The watch messages carry hundredths under protocol version 2 (garmin `docs/system-spec.md`). The phone ignores a message of any other version, version 1 included. `delivered`, `iob` and the units in `boluses` stay in thousandths; the watch now rounds them to the nearest hundredth to show them, which amends "Settled by A6".

## The largest bolus, 2026-12-23

A bolus over 25 U, the pump's largest, answers `notSent` before the pump is asked anything (`BolusRequests.MAX_HUNDREDTHS`, #316: a dose can now be typed on the watch). The limit he has set on the pump may be lower; the pump itself refuses a bolus over it, as before.

## Dexcom's LOW and HIGH on the watch, 2026-12-23

The watch's quote works LOW out as 40 mg/dL and HIGH as 400, as the Bolus panel does (#316). Until then it left the reading out, so the same carbs gave one dose on the phone and another on the watch, and a pre-bolus on HIGH got no quote. An older watch app gets the new dose too.

## A later part, 2026-12-31

A bolus can give part of itself over a time after the rest (#324, [ADR 324](adr-324-extended-boluses.md)).

- The message then has only the part at once as its total, plus 4 in its type, the later part and its seconds. Without a later part every byte is as before.
- Its line in the request log is version 4, with the later part's hundredths and its minutes at the end. Every other line stays version 3. An app from before cannot read version 4, so its Harmonic boluses stay off, and a backup says that it was made by a later app.
- It must be 0.40 U or more in all, with 30 minutes to 8 hours for the later part, and a part at once of nothing or at least 0.05 U. Any other answers `notSent` before the pump is asked anything.
- It is in progress only until its part at once is in. A complete last-bolus report of that part is no proof that a cancel stopped the later one.
- `stopExtended` stops one by the pump's number, also one started on the pump. It then has a cancel record of its own.
