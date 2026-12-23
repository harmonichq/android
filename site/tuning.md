---
title: Tuning
nav_order: 7
---

# Tuning

Tuning shows what your history says your basal, carb ratio and correction factor should be, beside what the pump has. It is the second tab of [Insights]({{ site.baseurl }}{% link insights.md %}).

{: .warning }
Harmonic only suggests. It never changes a pump setting. You decide, and you enter the change on the pump yourself.

<div class="screens" markdown="0">
{% include screen.html file="RealMomentPictureTests/tuning_real.png" alt="Tuning, with all three settings" caption="Basal and carb ratio each have a change to look at. Correction factor has no tests yet, so No data." %}
</div>

## Why Control-IQ makes this hard

Control-IQ changes insulin every five minutes to answer glucose. A basal rate that is too low can still give a flat night, because Control-IQ made up the rest. So glucose alone does not show whether a setting is right. Harmonic looks at the insulin that was really delivered.

## Reading a setting

A setting's page is one day, midnight to midnight. Tap or drag to choose a time of day.

| On the page | What it is |
|---|---|
| **On pump** | The value the pump has now |
| **Measured** | The range your history gives, with the estimate as a line inside it |
| **Possible** | Carb ratio only. How far the range could move if the correction factor is off |
| **Dots** | One night's reading, or one meal |
| **Rings** | One test |
| **Dashed line** | The suggested value |

Each time of day stands alone. Breakfast can have a suggestion while dinner has too little to say anything.

A dot far from the rest is not drawn, but it counts.

## Basal

Harmonic takes the last 30 days in half hours and keeps the **clean** minutes, when basal alone was holding glucose:

- glucose between 70 and 180, moving no more than 0.5 mg/dL a minute
- under 0.1 U of bolus insulin still acting, and no logged carbs absorbing
- basal running, and over an hour since a site change or exercise

In those minutes, what Control-IQ delivered is what you needed. Each night gives one figure for a half hour. The estimate is the middle of the nights, and Measured is the 80% range around it. It takes three nights to show one.

**Suggested when** at least eight nights lean the same way, more than chance would give, and the everyday range leaves out the pump's rate. One step is at most 20%.

Lows that come back overnight, with no bolus acting, also suggest a lower rate, even where there are no clean nights to measure.

<div class="screens" markdown="0">
{% include screen.html file="RealMomentPictureTests/basal_real.png" alt="Basal by time of day, 6 to 6:30 AM chosen" caption="6 to 6:30 AM. Each dot is one night." %}
</div>

The pump is set to 0.72 U/h here. Control-IQ delivered more than that on 14 of the 22 clean nights, and the middle of them all is 0.90. The range, 0.74 to 1.03, leaves 0.72 out. The suggestion is 0.86, one step of 20%. [What happened after the change]({{ site.baseurl }}{% link insights.md %}#after-you-change-a-setting)

## Carb ratio

For each meal in the last 90 days, Harmonic adds up all the insulin that went to it, over the five hours after:

$$ \text{ratio} = \frac{\text{carbs}}{\text{boluses} + \text{basal above the profile} + \dfrac{\text{end} - \text{start}}{\text{CF}}} $$

Boluses are the meal's own and every correction after it, Control-IQ's included. Basal that Control-IQ cut comes off. The last part is the glucose that was left over: ending higher than you started means the meal needed more.

Meals eaten close together share their insulin, so they are read as one. When they fall in different times of day, each time is credited by its share of the carbs.

A meal is left out when its bolus was cut short, when unbolused carbs were logged during it, or when an earlier meal's insulin was still at work.

**Suggested when** there are 90 days of history and at least eight meals' worth for that time of day, the everyday range leaves out the pump's ratio, and the meals eaten on the current ratio agree. One step goes half the way, and at most 20%.

<div class="screens" markdown="0">
{% include screen.html file="RealMomentPictureTests/carbRatio_real.png" alt="Carb ratio by time of day" caption="Each dot is one meal." %}
</div>

From 11 AM to 7 AM the pump has 5.6 g/U, and the meals measure 4.9 to 5.2. The suggestion goes half the way, to 5.3. From 7 to 11 AM the pump's 4.4 is still inside a wide range, so nothing is suggested. 5.3 means more insulin, and lows followed meals on 28 of the 90 days, so read [Lows](#lows) first.

### Possible

The leftover glucose is turned into insulin with the correction factor. If that factor is wrong, the ratio is a little wrong too. **Possible** is where Measured could sit with the factor at either end of its own range, or 34% off either way when no test has measured it. It is usually only a little wider, since most of a meal's insulin is counted directly.

## Correction factor

Everyday history cannot give this one. With Control-IQ on, a high draws in extra insulin and a fall cuts it, so what one unit did by itself never shows. Only [tests](#the-tests) measure it, and until the first the page says No data.

There is one value for the whole day, the middle of the tests:

| Tests | Range |
|---|---|
| 1 | ±34% |
| 3 | ±20% |
| 5 | ±15% |
| 12 | ±10% |

Tests that disagree widen it.

The first correction after a carb-rise test adds a little, as at most a quarter of a test. It never makes a value by itself. It counts when:

- the bolus had no carbs, and Control-IQ was back on
- glucose settled 2 to 5 hours later, staying within 15 mg/dL for half an hour
- glucose fell at least 40 mg/dL
- nothing was eaten, no other bolus was given and no other test was started before that

Only the insulin that had acted by then is counted, Control-IQ's included. When three or more of these corrections all fall to one side of the tests, and their middle one is outside the tests' range, they are listed as Not counted until that changes.

Carbs taken for a low are not used.

**Suggested when** the pump's factor is outside the range. One step is 10%. A stronger factor, which means more insulin, also needs the estimate without the overnight corrections to agree.

## Lows

Lows are shown beside a suggestion, and never hold it back. A low after a meal is hard to pin on the carb ratio, so the page gives you the count and leaves the judgement to you. Look at it before you accept a change that gives more insulin.

## The tests

A test takes Control-IQ out of the way, so what glucose does is down to one thing.

| Test | You do | It measures |
|---|---|---|
| **Overnight** | Control-IQ off from bedtime to 6 AM | Basal |
| **Ratio** | Control-IQ off. Bolus for 15 or 20 g of fast carbs, eat them, wait 3 hours | Carb ratio |
| **Carb-rise** | Control-IQ off. Eat 15 or 20 g of fast carbs with no insulin, wait 1½ to 2 hours | Correction factor |
| **Overnight correction** | Go to bed high, take the pump's correction, Control-IQ off to 6 AM | Correction factor |

The sums are short:

$$ \text{basal} = \text{pump rate} + \frac{\text{drift per hour}}{\text{CF}} $$

$$ \text{CF from a carb rise} = \frac{\text{rise}}{\text{grams}} \times \text{carb ratio} \qquad \text{CF overnight} = \frac{\text{drop}}{\text{units that acted}} $$

A ratio test uses the same formula as a meal, without Control-IQ's part and counting only the insulin that has acted by three hours.

Each needs four hours since carbs and almost nothing on board at the start.

Overnight tests are off until you switch them on. They start around bedtime and need the pump's low alert on. The overnight correction also needs glucose above 180 and not falling, and two overnight tests that show your basal holds glucose level.

Another bolus, other carbs or Control-IQ coming back on ends a test. A ratio or carb-rise test then does not count. An overnight test still counts if it had already measured three hours, or five after a correction.

Basal and ratio tests move the Measured range you see, for the hours they covered. Suggestions for those two come from your everyday nights and meals alone.

{: .warning }
With Control-IQ off, the pump does not cut insulin ahead of a low. The low alert of the pump or the sensor's own app is the only safeguard: Harmonic sounds none. Turning Control-IQ off is for you to decide with your care team. You switch it off and back on at the pump. Harmonic never does, never starts a test and names no dose.

## What it cannot tell you

- **Hours with no clean time.** Daytime basal is often covered by meals, and those hours can stay empty.
- **Whether carbs were counted right.** A ratio that fits your counts is right for your counts. If you always count low, the ratio makes up for it.
- **Whether the correction factor changes through the day.** It has one value.
- **Errors every reading shares.** A sensor that reads high, or a wrong carb label, moves every test the same way. A wrong carb ratio passes straight into a carb-rise test.
- **Why a setting changed.** Illness, exercise and the seasons are not told apart.
