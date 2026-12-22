---
title: The app
nav_order: 2
---

# The app

## Now

<div class="screens" markdown="0">
{% include screen.html file="RealMomentPictureTests/now_noBolus.png" alt="Now, in range" caption="In range, nothing to suggest." %}
{% include screen.html file="RealMomentPictureTests/now_suggested_24h.png" alt="Now over 24 hours" caption="24 hours." %}
</div>

### The forecast

The first 30 minutes are Control-IQ's own forecast, reproduced on the phone. The rest is the same model carried on to two hours. [The forecast →]({% link forecast.md %})

<div class="screens" markdown="0">
{% include screen.html file="RealMomentPictureTests/now_suggested.png" alt="A suggested bolus on Now" caption="0.25 U suggested at 206." %}
{% include screen.html file="RealMomentPictureTests/page_suggested.png" alt="The Forecast page" caption="Every figure behind it." %}
</div>

### Suggested boluses

A suggestion comes when the forecast stays above target and the insulin already acting does not cover it. It is half of what is missing, it changes with each reading, and it expires ten minutes after its reading. Nothing is sent until you tap Deliver.

It also arrives as a notification, which a Garmin watch mirrors. [How the amount is worked out →]({% link suggestions.md %})

### Carbs needed

Carbs are asked for when the forecast goes low within 45 minutes. Insulin and carbs are never offered at the same reading.

<div class="screens" markdown="0">
{% include screen.html file="RealMomentPictureTests/now_carbsNeeded.png" alt="Carbs needed on Now" caption="4 g, 35 minutes before the forecast goes low." %}
{% include screen.html file="RealMomentPictureTests/page_carbsNeeded.png" alt="The Forecast page for carbs" caption="What the grams came from." %}
</div>

### Bolus

Before you confirm a dose you see the pump's calculator next to Harmonic's own figure. The dose is the one you type.

A pre-bolus gives the correction early, down to a lower target, and Finish gives the rest at the meal. Together they come to the same insulin as one bolus at the meal.

<div class="screens" markdown="0">
{% include screen.html file="NowPictureTests/compare_answered.png" alt="The Bolus panel's compare step" caption="Pump and Harmonic compared (sample values)." %}
{% include screen.html file="NowPictureTests/prebolus_pending.png" alt="A pre-bolus pending on Now" caption="A pre-bolus waiting for its meal (sample values)." %}
</div>

## The notification

Always there, and silent.

<div class="screens" markdown="0">
<figure style="width:300px"><img style="width:300px" src="{{ '/screens/RealMomentPictureTests/notification_high.png' | relative_url }}" alt="The notification pulled down, high"></figure>
<figure style="width:300px"><img style="width:300px" src="{{ '/screens/RealMomentPictureTests/notification_inRange.png' | relative_url }}" alt="The notification pulled down, in range"></figure>
<figure style="width:260px"><img style="width:260px" src="{{ '/screens/RealMomentPictureTests/notification_collapsed_high.png' | relative_url }}" alt="The notification collapsed"></figure>
</div>

## Day

Every bolus and every basal change against glucose, for any day in the pump's history. A low or a rise that needs explaining becomes a short question.

<div class="screens" markdown="0">
{% include screen.html file="RealMomentPictureTests/day_real.png" alt="Day" caption="A low just before 6 AM." %}
{% include screen.html file="RealMomentPictureTests/day_real_chart.png" alt="Day's chart opened" %}
</div>

## Insights

Patterns that keep happening, ranked by how often: highs after meals, lows after corrections. Insights suggests pump setting changes, and after you make one it follows the next two weeks to see whether it helped. Tuning shows how closely your basal, carb ratio and correction factor are known.

<div class="screens" markdown="0">
{% include screen.html file="InsightsPictureTests/insights_patternOpen.png" alt="Insights" caption="Sample values." %}
</div>

## Overview

Time in range, GMI and variability over 14, 30 or 90 days, each against the period before. Further down are a basal estimate by time of day, the climb after meals by size, and where the insulin went.

<div class="screens" markdown="0">
{% include screen.html file="RealMomentPictureTests/overview_real.png" alt="Overview" caption="Fourteen days." %}
</div>

## Devices and Settings

Pair a pump or a G7 under Devices. Max on board and Largest, in Settings, limit what a suggestion can be.

<div class="screens" markdown="0">
{% include screen.html file="HarmonicPictureTests/devices_usual.png" alt="Devices" %}
{% include screen.html file="ForecastOnNowPictureTests/settings_bothOn.png" alt="Settings, Suggestions" %}
</div>
