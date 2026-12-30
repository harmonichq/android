---
title: The app
nav_order: 2
---

# The app

## Home

<div class="screens" markdown="0">
{% include screen.html file="RealMomentPictureTests/now_noBolus.png" alt="Home, in range" caption="In range, nothing to suggest." %}
{% include screen.html file="RealMomentPictureTests/now_suggested_24h.png" alt="Home over 24 hours" caption="The last 24 hours, now high and climbing." %}
</div>

### The forecast

The first 30 minutes are Control-IQ's own forecast, reproduced on the phone. The rest is the same model carried on to two hours. [The forecast →]({{ site.baseurl }}{% link forecast.md %})

<div class="screens" markdown="0">
{% include screen.html file="RealMomentPictureTests/now_suggested.png" alt="A suggested bolus on Home" caption="0.25 U suggested at 206." %}
{% include screen.html file="RealMomentPictureTests/page_suggested.png" alt="The Forecast page" caption="Every figure behind it." %}
</div>

### Suggested boluses

A suggestion comes when the forecast stays above target and the insulin already acting does not cover it. It is half of what is missing, it changes with each reading, and it expires ten minutes after its reading. Nothing is sent until you tap Deliver.

It also arrives as a notification, which a Garmin watch mirrors. [How the amount is worked out →]({{ site.baseurl }}{% link suggestions.md %})

### Carbs needed

Carbs are asked for when the forecast goes low within 45 minutes. Insulin and carbs are never offered at the same reading.

<div class="screens" markdown="0">
{% include screen.html file="RealMomentPictureTests/now_carbsNeeded.png" alt="Carbs needed on Home" caption="4 g, 35 minutes before the forecast goes low." %}
{% include screen.html file="RealMomentPictureTests/page_carbsNeeded.png" alt="The Forecast page for carbs" caption="What the grams came from." %}
</div>

### Bolus

Before you confirm a dose you see the pump's calculator next to Harmonic's own figure. The dose is the one you type.

<div class="screens" markdown="0">
{% include screen.html file="RealMomentPictureTests/compare_real.png" alt="The Bolus panel's compare step" caption="65 g, at 100 and falling. The pump counts from 100. Harmonic counts from 68, where its forecast bottoms out, and comes to 0.71 U less." %}
</div>

A pre-bolus gives the correction early, down to a lower target, and Finish gives the rest at the meal. Together they come to the same insulin as one bolus at the meal.

## The notification

Always there, and silent.

<div class="screens" markdown="0">
<figure style="width:300px"><img style="width:300px" src="{{ '/screens/RealMomentPictureTests/notification_high.png' | relative_url }}" alt="The notification pulled down, high"></figure>
<figure style="width:300px"><img style="width:300px" src="{{ '/screens/RealMomentPictureTests/notification_inRange.png' | relative_url }}" alt="The notification pulled down, in range"></figure>
<figure style="width:260px"><img style="width:260px" src="{{ '/screens/RealMomentPictureTests/notification_collapsed_high.png' | relative_url }}" alt="The notification collapsed"></figure>
</div>

## Glucose

Every bolus and every basal change against glucose, for any day in the pump's history. The Insulin card splits the day's total: Set basal is what your profile alone would have given, and Control-IQ is what it added or, below zero, held back.

A bolus or moment that counted toward a pattern carries its cause in the list, such as Late bolus. A low or a rise that needs explaining becomes a [short question]({{ site.baseurl }}{% link insights.md %}#the-questions-on-glucose). Tap carbs you logged to change or remove them.

<div class="screens" markdown="0">
{% include screen.html file="RealMomentPictureTests/day_real.png" alt="Glucose" caption="55 g bolused at 11:37 AM, marked Late: glucose was already climbing." %}
{% include screen.html file="RealMomentPictureTests/day_real_chart.png" alt="Glucose's chart opened" caption="The same day with the chart opened." %}
{% include screen.html file="RealMomentPictureTests/day_real_low.png" alt="Glucose asks about a low" caption="A low of 55 at 5:49 PM. Glucose asks whether carbs were eaten for it." %}
</div>

## Insights

Patterns that keep happening, the most harmful and frequent first. Open one to see it against your typical glucose. [How patterns are found and ranked →]({{ site.baseurl }}{% link insights.md %})

<div class="screens" markdown="0">
{% include screen.html file="RealMomentPictureTests/insights_real.png" alt="Insights, Patterns" caption="10 of 122 meals went high, to a peak of 208." %}
{% include screen.html file="RealMomentPictureTests/change_real.png" alt="A basal change on day 12 of 14" caption="A basal change on day 12 of 14: 78.8% in range before it, 90.9% after." %}
</div>

## Tuning

Basal, carb ratio and correction factor by time of day: what the pump has, the range your history gives, and a suggested step where the two disagree. You make the change on the pump. [How each one is measured →]({{ site.baseurl }}{% link tuning.md %})

<div class="screens" markdown="0">
{% include screen.html file="RealMomentPictureTests/tuning_real.png" alt="Tuning" caption="Two settings to look at: basal from 6 AM, and the carb ratio outside the morning." %}
{% include screen.html file="RealMomentPictureTests/basal_real.png" alt="Basal by time of day" caption="The pump gives 0.72 U/h at 6 AM. 22 nights say about 0.90." %}
{% include screen.html file="RealMomentPictureTests/carbRatio_real.png" alt="Carb ratio by time of day" caption="Each dot is a meal. They sit around 5.0, and the pump has 5.6." %}
</div>

## Trends

Time in range, GMI and variability over 14, 30 or 90 days, each against the period before. Further down, the engine adds its basal estimate for each half hour, how far glucose climbs after meals of each size, and where the insulin went.

<div class="screens" markdown="0">
{% include screen.html file="RealMomentPictureTests/overview_real.png" alt="Trends over 30 days" caption="82.9% in range, up 7.2 on the 30 days before." %}
{% include screen.html file="RealMomentPictureTests/overview_real_meals.png" alt="Trends' basal estimate and climb by meal size" caption="Basal by half hour, and how far each size of meal climbs." %}
</div>

## Devices and Settings

Devices is the first row in Settings, behind the gear, and a tap on the reading on Home opens it too. Pair a pump or a G7 there. A red "!" on the gear means that the pump has an alert or is not connected. A paired G7 is read only when the pump's reading is late or no pump is connected, to [spare the phone's battery]({{ site.baseurl }}{% link how-it-works.md %}#where-glucose-comes-from). Max on board and Largest, in Settings, limit what a suggestion can be.

<div class="screens" markdown="0">
{% include screen.html file="HarmonicPictureTests/devices_usual.png" alt="Devices" %}
{% include screen.html file="ForecastOnNowPictureTests/settings_bothOn.png" alt="Settings, Suggestions" %}
</div>
