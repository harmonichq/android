---
title: Insights
nav_order: 6
---

# Insights

Insights finds what keeps happening in the last 30 days and puts the worst first. Patterns are what your glucose does again and again. [Tuning]({{ site.baseurl }}{% link tuning.md %}) is what your pump settings look like against the same history. When you change a basal rate or carb ratio, Insights follows it for two weeks.

It runs on the phone, from the pump's history and your logged carbs. It suggests, and never changes a pump setting.

## The patterns

| Pattern | Counted when |
|---|---|
| Highs after meals | The meal's carbs look undercounted, or its bolus came late |
| Lows after meals | Within two hours of a meal bolus Control-IQ stopped basal for over 10 minutes, and glucose still reached 75 or lower |
| Highs after treating lows | Glucose reaches 160 within three hours of a low |
| Lows after correcting highs | A correction went in on top of insulin still acting, and a low followed |
| Missed meals | Glucose climbs quickly to 250 or more, with no carb bolus in the two and a half hours before |

A meal is a bolus with at least 10 g of carbs. A low is 70 mg/dL or under.

The tests behind them are plain rules. Two of them:

- **Undercounted carbs.** The meal reaches 200, and the carbs its rise implies are at least 1.5 times what was entered, or 30 g more. With $$\Delta$$ the climb from the start of the meal to its peak and CF the correction factor:

  $$ \text{implied carbs} = \left(\text{dose} + \frac{\Delta}{\text{CF}}\right) \times \text{carb ratio} $$

- **Late bolus.** Glucose was already climbing by more than 1 mg/dL a minute over the 20 minutes before the bolus, and the meal went over 180.

A meal that follows a low or an insulin suspension is left out of both, since that may be what moved glucose. Each meal or low counts once in a pattern, though it can be in more than one.

Highs after treating lows says only what was recorded: a low, then a high. Logged carbs can explain the rise. With none logged, it is unexplained.

## Reading a card

<div class="screens" markdown="0">
{% include screen.html file="RealMomentPictureTests/insights_real.png" alt="Insights, Patterns, with Highs after meals open" caption="30 days, worst first." %}
</div>

"10 of 122 meals" is how often it happened out of the times it could have. **Pattern** is the middle glucose of those 10. **Typical** is the middle of ordinary ones, for comparison. Peak and Nadir are Pattern's highest and lowest point, and ▲ or ▼ is how far that is from Typical's.

Under the chart are its causes, each with how many times it was found. A meal with two causes counts for both, so they can add up to more than the pattern. Tap one for its own line and every event behind the count, and tap an event for its day.

Here the 10 meals start above the ordinary ones and stay above them for four hours. Seven of the 10 were bolused late, and three look undercounted.

Swipe a pattern left to snooze it for two weeks. On Tuning, tap Snooze. It comes back sooner if it gets worse or its advice changes.

## How they are ranked

A pattern ranks high when it is both bad and frequent:

$$ \text{priority} = 100 \times \sqrt{\text{harm} \times \text{rate}} $$

**Harm** adds up how far outside 70 to 180 glucose went, and for how long. Below 70 counts three times as much as above 180. It runs from 0 to 1.

**Rate** is how often it happened, taken cautiously: the low end of an 80% range around the count. Three out of four could be luck, and thirty out of forty is not, so the second ranks higher at the same harm.

Most patterns have to happen at least twice, and do some harm, before they are listed.

## The questions on Glucose

The pump knows about carbs only when you enter them with a bolus. So Glucose asks about two things it cannot explain:

- **Lows**: did you eat carbs for this low?
- **Rises**: glucose climbed quickly to 250 or more with no carb bolus. Did you eat?

<div class="screens" markdown="0">
{% include screen.html file="RealMomentPictureTests/day_real_low.png" alt="Glucose asks about a low" caption="A low of 55 with no carbs logged, then a climb back to about 175. Your answer says whether you ate." %}
</div>

| Answer | What it does |
|---|---|
| Yes, with grams | Logs the carbs at that time. Tuning then keeps those hours out of basal, and counts or leaves out the meal around them |
| No | For a low, a high after it no longer counts as one from treating it. For a rise, nothing else changes |
| False low | For lows only: the sensor was wrong, as when you lie on it. Those readings are dropped from the lows, the patterns and Tuning |
| Not sure | Nothing changes, and it is not asked again |

Only the last 24 hours are asked about, at most ten at a time, oldest first. Carbs you log near the time answer the question before it is asked.

## After you change a setting

You make the change on the pump. **Done** says you have, and takes the suggestion off the list. It comes back if the pump still has the old value when Harmonic next reads it. A change is noticed without Done too, whether or not Harmonic suggested it.

It then follows the hours you changed for 14 days with data, one change at a time.

<div class="screens" markdown="0">
{% include screen.html file="RealMomentPictureTests/change_real.png" alt="A basal change on day 12 of 14, before and after" caption="Basal at 6 AM raised from 0.72 to 0.86 U/h." %}
</div>

This is the change Tuning suggests in [its example]({{ site.baseurl }}{% link tuning.md %}#basal). On day 12, those hours are in range 90.9% of the time against 78.8% before, with nothing below 70 either side. It still ended as Unclear, for the reasons below.

Days without readings do not count, and for a carb ratio neither do days without a meal in those hours. After 28 days it stops with what it has.

At the end, **End Trial** closes it. A basal change gets one word, judged by time below 70 in the hours you changed, and it stays under Changes on Basal's page:

- **Better** or **Worse** needs 14 clean nights both before and after, and a difference that is clear of chance: its 95% range must not include zero.
- Anything else is **Unclear**. After only two weeks, expect that often.

A carb ratio change shows its before and after figures, with no word. Put the setting back within the 14 days and the follow-up ends.

## Limits

- A pattern is something that recurs, not proof of its cause. Harmonic does not know about illness, stress or a bad site.
- Before and after compares two stretches of ordinary life. Something else may have changed too.
- Carbs you never logged look like a rise with no cause, or a carb count that was too small.
- Patterns and Tuning are worked out once a day, from finished days. Today counts from tomorrow.
