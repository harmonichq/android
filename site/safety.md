---
title: Safety
nav_order: 8
---

# Safety

{: .warning }
Harmonic is experimental. It is not a medical device and has no regulatory approval. It can deliver insulin through a real pump. Use it only if you understand it and accept the risk.

## What can deliver insulin

Three things, each started by a tap:

- **Bolus**, on Home: you type the dose and confirm it.
- **Deliver**, on a suggestion: sends the amount shown, on Home, on the Forecast page, from the notification or from the watch. On the Forecast page it also sends one you dismissed, while it is current.
- **Pre-bolus and Finish**: the Bolus panel with a lower target.

Nothing else sends insulin. Harmonic sets no temp basal and changes no pump setting. Control-IQ keeps running on the pump as it always does, unless you turn it off.

## What cannot

The forecast and the suggestion rules live in two modules that cannot reach the pump or the bolus layer. They take readings and history and return numbers. Nothing that sends a pump command depends on either.

## One bolus, sent once

- A request goes to the pump at most once. Try again is a new request.
- One bolus at a time across the whole pump. A new one is refused while another is sending, running or unanswered.
- A result reads Sent only when the pump accepted the bolus or shows it running. Anything uncertain reads No answer, with Check again, which only reads the pump.
- A request older than 60 seconds is dropped before the message that delivers insulin.
- Every request is written to disk before the pump is asked anything, so a crash cannot repeat one.

## Limits on a suggestion

- **Max on board**: no suggestion once the pump's insulin on board reaches it (10 U until changed).
- **Largest**: one suggestion is at most this many minutes of basal (30 until changed).
- **Half at a time**: a suggestion is half of what is missing.
- **Ten minutes**: Deliver sends nothing once its reading is over ten minutes old.
- **Still current**: if a new reading changed the amount, Deliver shows the new amount and sends nothing.
- **Tuning tests**: no bolus is suggested while one runs.
- **Pump stopped**: no bolus is suggested while insulin is stopped on the pump, or when the pump did not say whether it is.
- **Exercise**: no bolus is suggested while Control-IQ's Exercise is on, or when the pump did not say its activity. Carbs needed still is.
- **Mute**: between the two times you set in Settings → Suggestions, suggested boluses show on Home and send no notification. Carbs needed still does, unless you mute it too.

The full list of what stops a suggestion is under [Suggestions]({{ site.baseurl }}{% link suggestions.md %}#when-nothing-is-suggested).

## What Harmonic does not do

- No glucose alarms. The pump's own alerts stay your alarms.
- No dosing without a tap, with any setting.
- No changes to the pump's profile. A setting change under [Tuning]({{ site.baseurl }}{% link tuning.md %}) is a suggestion, and you enter it on the pump yourself.
- No switching Control-IQ. A [tuning test]({{ site.baseurl }}{% link tuning.md %}#the-tests) asks you to turn it off at the pump and back on after. While it is off, the pump does not cut insulin ahead of a low, and only the low alert of the pump or the sensor's own app will warn you.
