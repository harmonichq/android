# ADR 323 — A bolus the pump recorded no settings on gets those of the pump's profile, and its insulin on board from the pump's other records

Status: accepted, 2026-12-23. Adds to `adr-11-phone-data.md`.

## Context

The pump records the carb ratio, correction factor and target it worked with on each bolus it works out itself. A bolus sent to it over Bluetooth carries none of the three: its history has 0 for each, whatever the app does. That is the pump's own record, not a value lost on the way (#170). The engine counts a meal toward the carb ratio only when every bolus of it has a carb ratio that matches the profile. So meals bolused from the app were left out of Tuning, and more of them as more boluses came from the app.

Its request also says there was no insulin on board, whatever there was (#325). The engine leaves the corrections after a meal out of its carb ratio when over 3 U was on board. With a zero there it never does, and the ratio comes out toward more insulin. An empty value does not start that rule either. The pump's records of the bolus starting and ending have the real figure.

The app captures the pump's profile every hour and within minutes of a change.

## Decision

1. **The phone fills the three in** (`harmonic_data/filled.py`), on a bolus whose record has none of them. The engine is pinned and stays as it is. A carb ratio goes only on a bolus with carbs, as the engine has it for the pump's own.
2. **From when the bolus was asked for, by the pump's own clock.** The engine stores a bolus at its end, up to four minutes later and on the phone's clock. The pump looks its setting up at the start and by its own clock, which can be hours off while he travels.
3. **Only what is certain.** The captures before and after the bolus must agree on a value. Otherwise that value stays empty until they do, as when a wrong capture is put right (ADR 329). So a new bolus has its settings from the next capture on, at most about an hour later. A capture that names a profile the pump does not have (#65) is passed over. Where the phone's clock went back between or near those captures, a later one can have an earlier time, so the bolus stays empty.
4. **Marked in a table beside the engine's**, `filled_settings`: the bolus, when it was asked for and how long before its end, and what was filled in. A value there was filled in; any other was recorded by the pump.
5. **Kept through every sync.** Each sync makes the last day's boluses anew from the pump's records. What was filled in is put back before they are written, so nothing is worked out again for it.
6. **Past boluses once**, after the repair of #170: first those the phone has the pump's records of, then the rest, which came from the website. The website kept the end of a bolus and not its start, on the pump's own clock. One of those is filled in only where the profile says the same through the ten minutes before its end. Each step is one transaction and can be run again.
7. **Insulin on board is the pump's own figure**, from its record of the bolus starting (type 55). Without one, it is what its record of the ending says, less what was delivered. On the pump's own boluses the start agrees with the request to within 0.1 U, and the ending to within 0.6 U. It replaces only a zero or nothing, on a bolus as in 1. A row in `filled_settings` marks these boluses too. It is taken from the pump's records at each write, so a start that comes late corrects it.
8. **With neither record, a zero is made empty** on a bolus sent over Bluetooth. Only the website's have none. Their zero may be true, but cannot be told from one that was never written.

## Not chosen

* **Sending the settings with the bolus.** The pump's bolus request has no field for any of the three.
* **The capture before the bolus alone.** It is wrong for a bolus given between a change and the capture of it.
* **Having the engine look the profile up.** It would be the better home, but the engine is the website's, and the phone runs a pinned copy.

## Costs and limits

* A setting changed and changed back between two captures is not seen.
* The phone knows the clock went back only since it keeps its offsets (`adr-181-days-as-lived.md`). A setting changed within an hour or so of an earlier such change can be filled in wrongly.
* A past bolus the phone wrote, but has no pump record of any more, is taken for the website's. If the pump's clock differed from the phone's then, it can get the setting of another time of day. No such bolus was found on the phone this was made for.
* A bolus from before the first capture stays empty.
* A meal with no insulin on board keeps its later corrections, as the engine has it for any without the figure.
* The pump also records the whole dose of such a bolus as food and none as correction. `adr-330-food-and-correction.md` puts that right.
