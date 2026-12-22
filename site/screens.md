---
title: The app
nav_order: 2
---

# The app

Five tabs: Now, Day, Insights, Overview and Devices. Settings is the gear in the top bar.

## Now

The reading, its trend arrow and a chart of the last 3, 6, 12 or 24 hours. Under the chart are the pump's insulin on board, the last bolus and the basal rate. Blue dots along the bottom of the chart mark boluses.

<div class="screens" markdown="0">
{% include screen.html file="RealMomentPictureTests/now_noBolus.png" alt="Now, in range" caption="In range. The Forecast row says there is nothing to suggest." %}
{% include screen.html file="RealMomentPictureTests/now_suggested_24h.png" alt="Now over 24 hours" caption="The same screen over 24 hours." %}
</div>

### The forecast

With Forecast on chart switched on, the 3 and 6 hour charts carry on past the newest reading. The blue part is the pump's own 15 and 30 minute forecast. The dashed line is Harmonic's forecast to two hours, and the ring marks its lowest point.

Tap the Forecast row to see what the answer used.

<div class="screens" markdown="0">
{% include screen.html file="RealMomentPictureTests/now_suggested.png" alt="A suggested bolus on Now" caption="A suggestion: 0.25 U, with the forecast's Lowest and the insulin still needed." %}
{% include screen.html file="RealMomentPictureTests/page_suggested.png" alt="The Forecast page" caption="The Forecast page: every figure behind the answer." %}
</div>

### Suggested boluses

When the forecast stays above target and no insulin already acting covers it, a Suggested card appears with an amount. Deliver sends that amount to the pump. The X dismisses it. A new reading updates the amount in place, and the card goes when there is nothing left to suggest.

The same suggestion arrives as a notification with Deliver and Dismiss, which a Garmin watch mirrors.

[How the amount is worked out]({% link suggestions.md %})

### Carbs needed

When the forecast drops under the low threshold within 45 minutes, the card asks for carbs instead. Log records them. Insulin and carbs are never offered at the same reading.

<div class="screens" markdown="0">
{% include screen.html file="RealMomentPictureTests/now_carbsNeeded.png" alt="Carbs needed on Now" caption="4 g asked for, 35 minutes before the forecast goes low." %}
{% include screen.html file="RealMomentPictureTests/page_carbsNeeded.png" alt="The Forecast page for carbs" caption="What the grams were worked out from." %}
</div>

### Bolus

Bolus opens a three-step panel: enter carbs and blood sugar, compare, confirm. The compare step puts the pump's calculator next to Harmonic's own figure so you can see where they differ before typing the dose. The dose is always the one you type.

Pre-bolus doses the correction early, down to a lower target, and Finish delivers the rest at the meal. Over both you get the same insulin as one bolus at the meal.

<div class="screens" markdown="0">
{% include screen.html file="NowPictureTests/compare_answered.png" alt="The Bolus panel's compare step" caption="Compare: the pump's calculator beside Harmonic's figure (sample values)." %}
{% include screen.html file="NowPictureTests/prebolus_pending.png" alt="A pre-bolus pending on Now" caption="A pre-bolus waiting for its meal (sample values)." %}
</div>

## The notification

A silent, standing notification shows the reading and arrow. Pulled down, it adds insulin on board and the last three hours between the 70 and 180 lines. A high reading sits on a yellow chip and a low one on a red chip.

<div class="screens" markdown="0">
<figure style="width:300px"><img style="width:300px" src="{{ '/screens/RealMomentPictureTests/notification_high.png' | relative_url }}" alt="The notification pulled down, high"><figcaption>Pulled down.</figcaption></figure>
<figure style="width:300px"><img style="width:300px" src="{{ '/screens/RealMomentPictureTests/notification_inRange.png' | relative_url }}" alt="The notification pulled down, in range"><figcaption>In range.</figcaption></figure>
<figure style="width:260px"><img style="width:260px" src="{{ '/screens/RealMomentPictureTests/notification_collapsed_high.png' | relative_url }}" alt="The notification collapsed"><figcaption>Collapsed.</figcaption></figure>
</div>

## Day

One day at a time: glucose, each bolus, basal against the profile, sleep, and the insulin total split into basal, meal, correction and Control-IQ. Swipe between days or pick one from the calendar. Lows and rises that need an explanation show up as short questions.

<div class="screens" markdown="0">
{% include screen.html file="RealMomentPictureTests/day_real.png" alt="Day" caption="A day, with a low just before 6 AM." %}
{% include screen.html file="RealMomentPictureTests/day_real_chart.png" alt="Day's chart opened" caption="The chart opened full screen." %}
</div>

## Insights

Recurring patterns ranked by how often they happen, such as highs after meals or lows after correcting. Insights also suggests pump setting changes and follows a change you made to see whether it helped.

<div class="screens" markdown="0">
{% include screen.html file="InsightsPictureTests/insights_patternOpen.png" alt="Insights" caption="A pattern opened (sample values)." %}
</div>

## Overview

Time in range, time below and above, mean, GMI and CV over 14, 30 or 90 days, each against the period before. Below them: the glucose profile by time of day, a basal estimate, the climb after meals by size, and an insulin summary.

<div class="screens" markdown="0">
{% include screen.html file="RealMomentPictureTests/overview_real.png" alt="Overview" caption="Fourteen days." %}
</div>

## Devices and Settings

Devices shows where glucose is coming from, the sensor and its session, the pump's connection, insulin left and battery. Pairing a pump or a G7 starts here.

Settings holds the switches for suggested boluses, Carbs needed and the forecast line, with Max on board and Largest, the limits on a suggestion.

<div class="screens" markdown="0">
{% include screen.html file="HarmonicPictureTests/devices_usual.png" alt="Devices" caption="Devices." %}
{% include screen.html file="ForecastOnNowPictureTests/settings_bothOn.png" alt="Settings, Suggestions" caption="Settings → Suggestions." %}
</div>
