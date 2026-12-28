# ADR 386 — Every suggestion decision is kept, and can be worked out again

2026-12-28. Issue #386.

## Context

In March, #375 and #311 look back at the suggestions of the months before. The app kept only what it offered and what became of it (`runs.jsonl`), with a few figures. It kept no reading at which it stayed silent, nor why, nor what it knew then. The pump's On board, asked for at each reading, is nowhere else. None of that can be made again later: the store gets rows late, the pump's rejections arrive after the answer, and the rules change.

## Decision

1. **Each new reading leaves one decision**, offered or not: everything the rules were given, the pump's On board or that it gave none, whole answers with their figures and line, and the ids of what was offered. A reading worked out again after the pump rejected it leaves another. [`suggestions.md`](../suggestions.md), "The record of decisions", lists the parts.
2. **It is a record of its own**, `files/harmonic-decisions/`, beside `runs.jsonl` and not in it. Day reads all of `runs.jsonl` to name boluses, and a decision is about 27 KB. The two share the offer's id.
3. **A decision can be worked out again off the phone, and the check says when it comes out differently.** Whole amounts, grams, minutes, reasons and causes must be equal. Other figures may differ by 0.000001, as the phone and a Mac may round an exponential's last digit differently. This holds under the rules of the commit saved with the decision: a later version may rightly differ.
4. **What was given is kept, not where it came from.** The rules' inputs are saved whole. How the store and the pump's history became those inputs is not, so a fault there shows as a strange input and not as a difference.
5. **Every decision is kept.** Nothing deletes them until #375 and #311 are done (Connor, 2026-12-28).
6. **They move to a new phone** with the history, and stay out of the cloud (Connor, 2026-12-28; [ADR 187](adr-187-backup.md)).
7. **Saving one can change nothing else.** It is done after the reading is shown, off the main thread, and a failure is only logged, by the kind of error alone: the log goes in the problem report.

## Consequences

* A day is about 8 MB of text while it runs and about 0.2 MB once compressed, measured on made-up readings: some 18 MB by the end of March, 71 MB a year.
* A reading that comes while the app is not running, or that a newer one overtakes, has no decision. One is lost when the phone is full or the app stops before it is saved.
* Answers worked out between readings, for the Forecast row, and the Bolus panel's compare step are not kept here.
* A field added to what the rules are given is saved with no more work. `DecisionRecordTest` fails until it covers it. Older decisions read it as null, zero or false, so a field whose absence means something else needs a new format version.

## Changed 2026-12-28: version 2 (#377)

Mute took the place of Control-IQ's Sleep. A decision now says whether a suggested bolus and Carbs needed were each muted. In version 1 a missing Sleep answer meant quiet, which a missing field cannot say, so the format's version is 2. A line of version 1 is read as what it meant then: a bolus was quiet unless the pump had said that Sleep was off, and Carbs needed never was. Both versions can be worked out again.

## Changed 2026-12-28: the target of a pre-bolus (#399)

Until #399 a pending pre-bolus stopped everything, and a decision had only that one was pending (`moment.preBolus`). Since then it has the pre-bolus's target and when it is over, in `moment.inputs.preBolus`. A decision without that part had the profile's target or, before #399, no answer at all; both still work out the same. So the version stays 2.

What was worked out for a pre-bolus's target also has the insulin needed to reach the profile's (`neededToUsualTarget`). With the dose, that gives the part a Finish takes off ([ADR 399](adr-399-pre-bolus-target.md), point 6).
