---
title: Home
layout: home
nav_order: 1
---

# Harmonic for Android

A phone app for people with type 1 diabetes who use a Tandem t:slim X2 running Control-IQ. It shows live glucose, sends boluses to the pump, forecasts the next two hours and suggests small corrections that you approve with one tap.
{: .fs-6 .fw-300 }

[Tour the app]({{ site.baseurl }}{% link screens.md %}){: .btn .btn-primary .mr-2 }
[How it works]({{ site.baseurl }}{% link how-it-works.md %}){: .btn .mr-2 }
[Source on GitHub](https://github.com/harmonichq/harmonic-diabetes){: .btn }

<div class="screens" markdown="0">
{% include screen.html file="RealMomentPictureTests/now_suggested.png" alt="Home with a suggested bolus and the forecast on the chart" %}
{% include screen.html file="RealMomentPictureTests/day_real.png" alt="The Glucose tab with glucose, boluses and basal" %}
{% include screen.html file="RealMomentPictureTests/overview_real.png" alt="Trends over 30 days" %}
</div>

{: .warning }
Experimental software that can deliver insulin. It is not a medical device, has no regulatory approval and is not affiliated with or supported by Tandem or Dexcom. You carry the risk of using it.

## What it does

- **Live glucose** from the pump. When the pump is late or out of reach, a paired Dexcom G7 is read directly, and only then, to save battery. Dexcom Share is the last resort.
- **Bolus from the phone**, with the pump's own calculator and Harmonic's figure side by side before you confirm.
- **A two-hour forecast** drawn on the chart. Its first 30 minutes reproduce Control-IQ's own forecast to within a fraction of a mg/dL.
- **Suggested boluses** when the forecast stays above target, and **Carbs needed** when it heads low. Nothing is delivered until you tap Deliver.
- **Pre-bolus to target**: dose the correction early, finish at the meal.
- **Glucose and Trends**: every day's glucose and insulin, and 14, 30 and 90 day numbers, worked out on the phone.
- **[Insights]({{ site.baseurl }}{% link insights.md %})**: the patterns that keep happening, ranked by how bad and how often.
- **[Tuning]({{ site.baseurl }}{% link tuning.md %})**: your basal, carb ratio and correction factor by time of day, measured from your history, with changes suggested for you to enter on the pump.
- **A standing notification** with the reading and the last three hours.

The pictures are drawn by the app's own screens from real pump and sensor history, with the dates changed.
