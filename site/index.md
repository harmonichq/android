---
title: Home
layout: home
nav_order: 1
---

# Harmonic for Android

A phone app for a Tandem t:slim X2 running Control-IQ. It shows live glucose, sends boluses to the pump, forecasts the next two hours and suggests small corrections that you approve with one tap.
{: .fs-6 .fw-300 }

[Tour the app]({% link screens.md %}){: .btn .btn-primary .mr-2 }
[How it works]({% link how-it-works.md %}){: .btn .mr-2 }
[Source on GitHub](https://github.com/harmonichq/android){: .btn }

<div class="screens" markdown="0">
{% include screen.html file="RealMomentPictureTests/now_suggested.png" alt="Now with a suggested bolus and the forecast on the chart" %}
{% include screen.html file="RealMomentPictureTests/day_real.png" alt="Day with glucose, boluses and basal" %}
{% include screen.html file="RealMomentPictureTests/overview_real.png" alt="Overview of 14 days" %}
</div>

{: .warning }
Experimental software that can deliver insulin. It is not a medical device, has no regulatory approval and is not affiliated with or supported by Tandem or Dexcom. You carry the risk of using it.

## What it does

- **Live glucose** from the pump, from a Dexcom G7 read directly over Bluetooth, or from Dexcom Share when both are late.
- **Bolus from the phone**, with the pump's own calculator and Harmonic's figure side by side before you confirm.
- **A two-hour forecast** drawn on the chart. Its first 30 minutes reproduce Control-IQ's own forecast to within a fraction of a mg/dL.
- **Suggested boluses** when the forecast stays above target, and **Carbs needed** when it heads low. Nothing is delivered until you tap Deliver.
- **Pre-bolus to target**: dose the correction early, finish at the meal.
- **Day, Insights and Overview**: every day's glucose and insulin, recurring patterns, and 14, 30 and 90 day numbers, worked out on the phone.
- **A standing notification** with the reading and the last three hours.

## Where to go next

| | |
|---|---|
| [The app]({% link screens.md %}) | Every screen, with pictures |
| [How it works]({% link how-it-works.md %}) | The pump link, glucose sources and what runs when |
| [The forecast]({% link forecast.md %}) | The model, its fitted values and how close it is |
| [Suggestions]({% link suggestions.md %}) | The bolus rule, Carbs needed, carbs on board and the insulin curve |
| [Safety]({% link safety.md %}) | What can deliver insulin, and what stops a suggestion |
| [Build and install]({% link build.md %}) | Building the app from source |

The pictures are drawn by the app's own screens from real pump and sensor history, with the dates changed.
