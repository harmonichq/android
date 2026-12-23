---
title: Home
layout: home
nav_order: 1
---

# Harmonic for Android

Find out from your own history what keeps happening, and which pump settings to change. For a Tandem t:slim X2 running Control-IQ, worked out on your phone.
{: .fs-6 .fw-300 }

[Insights]({{ site.baseurl }}{% link insights.md %}){: .btn .btn-primary .mr-2 }
[Tuning]({{ site.baseurl }}{% link tuning.md %}){: .btn .btn-primary .mr-2 }
[Tour the app]({{ site.baseurl }}{% link screens.md %}){: .btn .mr-2 }
[Source on GitHub](https://github.com/harmonichq/android){: .btn }

<div class="screens" markdown="0">
{% include screen.html file="InsightsPictureTests/insights_patternOpen.png" alt="Insights: patterns that keep happening" caption="Sample values." %}
{% include screen.html file="InsightsPictureTests/insights_tuning.png" alt="Tuning: basal, carb ratio and correction factor by time of day" caption="Sample values." %}
{% include screen.html file="RealMomentPictureTests/overview_real.png" alt="Overview of 14 days" %}
</div>

{: .warning }
Experimental software that can deliver insulin. It is not a medical device, has no regulatory approval and is not affiliated with or supported by Tandem or Dexcom. You carry the risk of using it.

## What it is for

- **[What keeps happening]({{ site.baseurl }}{% link insights.md %}).** Highs after meals, lows after corrections: counted, compared with your ordinary meals and lows, and ranked by how bad and how often.
- **[Which settings to change]({{ site.baseurl }}{% link tuning.md %}).** Your basal, carb ratio and correction factor by time of day, with the range your history supports beside what the pump has.
- **Whether it helped.** After you change a basal rate or carb ratio, the next two weeks are compared with the time before.
- **Every day and the long view.** Day shows glucose, boluses and basal for any date. Overview covers 14, 30 and 90 days.

Harmonic suggests settings. You enter them on the pump yourself.

## What it also does

- **Live glucose** from the pump. When the pump is late or out of reach, a paired Dexcom G7 is read directly, and only then, to save battery. Dexcom Share is the last resort.
- **Bolus from the phone**, with the pump's own calculator and Harmonic's figure side by side before you confirm.
- **[A two-hour forecast]({{ site.baseurl }}{% link forecast.md %})** on the chart. Its first 30 minutes reproduce Control-IQ's own forecast to within a fraction of a mg/dL.
- **[Suggested boluses]({{ site.baseurl }}{% link suggestions.md %})** when the forecast stays above target, and **Carbs needed** when it heads low. Nothing is delivered until you tap Deliver.
- **Pre-bolus to target**: dose the correction early, finish at the meal.
- **A standing notification** with the reading and the last three hours.

The pump connection is [ControlX2](https://github.com/jwoglom/controlX2) and [PumpX2](https://github.com/jwoglom/pumpx2), by jwoglom.

The pictures are drawn by the app's own screens from real pump and sensor history with the dates changed, or from sample values where they say so.
