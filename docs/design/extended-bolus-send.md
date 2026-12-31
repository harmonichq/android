# Sending and stopping an extended bolus (#324)
Status: locked 2026-12-31 by the coordinator, on Connor's instruction: "I don't want to lock anything just do it following the design process".
Embodiment: shipped (revise). [harmonic-app.md](harmonic-app.md), [bolus-correction.md](bolus-correction.md) and [extended-boluses.md](extended-boluses.md) hold for everything not named here.
Pictures: `mockups/now/es1-send.png` and `es2-running.png`, drawn over the app's own by `mockups/extended_send.py`. Every value in them is made up.

## Sending: the Bolus panel's last step
- Under the sum, a row **Extended** with a switch. It is off each time the panel opens.
- Off, the panel is as it was but for that row.
- On, two rows come between it and Deliver, each with − and +:
  - **Now:** the units, and under them the share, `50 %`. Steps of 10, from 0 to 90.
  - **Later:** the units, and under them the time, `over 2 h`. Steps of 30 min, from 30 min to 8 h.
- It starts at 50 % over 2 h: one tap more than a bolus without it.
- The split is of the whole dose, a correction included. Now is rounded to 0.01 U and Later is the rest, so the two always make the dose.
- Deliver keeps its word and place. Only that tap sends.
- The row is dimmed and off under 0.40 U, the least the pump takes, and while an extended bolus runs.
- A share now of less than 0.05 U that is not 0 cannot be chosen: the pump takes no such part. The step passes over it.
- With the largest text the sum's lines scroll, as they do, and Deliver stays on screen.
- There is no Extended row in Pre-bolus or Finish, on a suggestion or in a notification.

## After Deliver
- The part now is a bolus as today: Sending, Sent to pump, then the card and Cancel bolus, which cancels all of it.
- With 0 % now there is no such part, and the card below comes at once.

## While the later part runs
- Now has a card **Extended bolus**: `1.20 U to come, until 4:40 PM`, with **Stop** in red at its top right. It stands with the other cards, after a suggestion or Carbs needed, and Bolus and Log carbs stay as they are.
- What the card says is from the pump, so it is there after a restart, and for one he started on the pump.
- Another bolus can be sent. The pump decides, and if it refuses, the panel says Not sent.
- With the pump not connected the card stays, without Stop.
- Stop is one tap. The panel then says Canceling, and `Bolus stopped`, `3.30 U of 4.50 U delivered`.
- With no answer it is the panel there is today: `Bolus may still be running`, No answer from pump, Try again.

## Must survive
- Only his Deliver sends insulin, and it sends once. The insulin switch still gates it.
- The request is in the log before it goes to the pump, and one with no answer is settled from the pump, never sent again.
- With Extended off, the message to the pump is byte for byte today's.
- Harmonic never suggests an extended bolus.
- Cancel bolus, Pre-bolus, Finish, Correction and the comparison do as they did.

## The longest time
Tandem's support pages give 8 hours with Control-IQ+ on, and say the Mobi's was 2 hours before software 7.9 (read 2026-12-31). The app does not read which software a pump has. It offers 8 hours, and a pump that refuses the time gives nothing: the panel says Not sent.

## Glossary
- **Extended:** part of the bolus now and the rest evenly over a time, as the pump calls it.
- **Now, Later:** the two parts.
- **Stop:** ends what is still to come. What was given stays given.

## Amendments
None.
