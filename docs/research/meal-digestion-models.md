# Models of digestion, and what one person's records can say about a meal

Researched 2027-01-02. A research note, not a design lock, work order or treatment advice. It holds sources and general findings only. The trial used a private copy of Connor's history, and no reading, dose, time or meal of his is in this file.

## Question

Is there published or open work that models how a meal's carbs reach the blood, with fat, protein, meal size, body weight or time of day as inputs? Could Harmonic fit such a model beside its model of insulin, and say for each meal how the food arrived against the insulin?

## Answer

* Carb-only gut models are well established and open. Hovorka's two-stage model and the Dalla Man model behind the UVA/Padova simulator are the two standards. Harmonic already uses Hovorka's for carbs on board.
* No validated, open model takes grams of fat and protein and returns when glucose appears in type 1 diabetes. The clinical trials agree on the direction: fat lowers glucose early and raises it late, and protein raises it late. They disagree on the size, which varies several-fold between people.
* One person's records give the arrival of food only relative to an assumed insulin curve. Glucose is the one output. The same trace reads as "food arrived late" or "insulin acted early", and the records cannot tell those apart.
* The part that does not depend on the insulin curve is the glucose trace itself: whether insulin led the food (glucose fell, he treated a low) or food led the insulin (glucose rose late). Harmonic can show that per meal now.
* A personal fat or protein effect on timing needs months of logged meals. Six days gave about a dozen usable meals, and in them fat, carbs and meal size rise together.
* A dose split computed from a fitted digestion curve is not supportable. A split shown as what the published trials used, beside his own record of how each past split went, is.

## Source access

Every source was fetched on 2027-01-02. PubMed and PubMed Central refused the fetches, so many papers were read as abstracts through Europe PMC or publisher pages. Each entry is tagged:

* **[full]**: the text or source code was read.
* **[abstract]**: only the abstract was read.
* **[snippet]**: only a search summary or a third party's restatement was read. Treat the figures as unconfirmed.

## 1. Carb-only gut models

| Model | Takes in | Gives | Fitted to | Open code |
|---|---|---|---|---|
| Hovorka 2004 | Grams of carbs, one time constant (40 min to peak), a bioavailable share (0.8) | Rate of glucose appearance: two stages in a row with one time constant | Not tracer-fitted. The time constant is cited to earlier literature [snippet] | Equations are public. Many open ports |
| Dalla Man 2006 and the UVA/Padova simulator | Grams of glucose, body weight, five rate parameters | Rate of appearance. Stomach emptying slows in the middle of a meal, and the slowdown depends on the dose | Triple-tracer measurements in 20 mixed-meal and 21 oral-glucose subjects, not type 1 [full] | simglucose, MIT licence, with the 2008 simulator's parameters per virtual subject [full] |
| Lehmann and Deutsch 1992 (AIDA) | Grams of carbs | Emptying as a trapezoid whose length grows with the meal | Not tracer-fitted. Dalla Man found it fit tracer data poorly [snippet] | A Java port under the OpenMRS licence [full] |

* Hovorka 2004: [paper](https://doi.org/10.1088/0967-3334/25/4/010) [abstract]. The equations and values were read from a [review that restates them](https://arxiv.org/html/2307.16444v1) [snippet].
* Dalla Man 2006: [paper copy](https://files.gitter.im/nightscout/intend-to-bolus/0B8R/A-System-Model-of-Oral-Glucose-Absorption.pdf) [full]. Its mixed-meal subjects ate 45% carbs, 15% protein and 40% fat, so the "mixed meal" parameters describe one fixed recipe.
* Dalla Man 2007 meal simulation model: [paper](https://doi.org/10.1109/tbme.2007.893506) [abstract]. The parameter table was not read.
* UVA/Padova 2013 and 2018 versions: [2014 paper](https://doi.org/10.1177/1932296813514502), [2018 paper](https://doi.org/10.1177/1932296818757747) [abstract]. The 2018 version adds time-of-day insulin sensitivity. Whether its meal parameters vary by time of day was not confirmed. The simulator itself is licensed commercially [snippet].
* simglucose: [repository](https://github.com/jxx123/simglucose) [full]. Body weight and dose enter. Fat, protein and time of day do not.
* AIDA port: [repository](https://github.com/chrispecoraro/openmrs-module-diabetes-management) [full]. The original paper was not read.

What these models do not take: fat, protein, fibre, or time of day. Body weight enters the Dalla Man family only to scale the result per kilogram. Meal size enters as the dose-dependent emptying in Dalla Man and as the trapezoid length in Lehmann and Deutsch.

A recent study fitted Hovorka's two parameters per meal on 3,004 meals from 120 adults and found three clusters of time-to-peak near 41, 57 and 72 minutes or more. Its abstract names no fat or protein input. [Hoyos, Sanz, Díez, Bondia 2026](https://doi.org/10.1016/j.cmpb.2026.109761) [abstract].

## 2. Models with fat or protein

None of these is a validated, open, type 1 model that takes a meal's grams and returns glucose appearance.

| Work | What it does | Limits | Code |
|---|---|---|---|
| [Siket, Kovács, Eigner](https://journals.plos.org/plosone/article?id=10.1371%2Fjournal.pone.0341034) [abstract] | Fits a start offset, a time constant and a size for every meal of 10 adults on injections, 50 days each. Then regresses absorption time on the meal's contents | Effects were small: about +0.1 min per gram of carbs and +0.18 min per gram of fat, none found for protein. They explain a small part of the spread | Code and data on Zenodo |
| [Faggionato 2026](https://doi.org/10.1177/19322968261440943) [abstract] | Fits the oral minimal model to 353 meals of 120 people. High-fat and high-protein meals, as groups, emptied and appeared more slowly and showed lower insulin sensitivity | Fat and protein are groups, not inputs. No tracers | None found |
| [High-fat, high-protein UVA/Padova](https://www.sciencedirect.com/science/article/pii/S2405896325003222) [snippet] | Changes simulator parameters for such meals | The authors say validation is lacking | None found |
| [Roy and Parker 2006](https://doi.org/10.1109/IEMBS.2006.260372) [abstract] | Adds fatty-acid and protein absorption to the minimal model | Equations and data not read | None found |
| [Mixed Meal Model, Eindhoven](https://github.com/shauna-odonovan/Mixed_Meal_Model) [snippet] | Glucose, insulin, triglyceride and fatty acids after a mixed meal | Not type 1. Built for people who make insulin | GPL-3.0 |
| [E-DES-PROT 2023](https://pmc.ncbi.nlm.nih.gov/articles/PMC9989689/) [abstract] | Amino acids to glucose and insulin | Not type 1 | MATLAB, no licence file seen |
| [Guiastrennec 2016](https://doi.org/10.1002/psp4.12152) [abstract] | Calories from fat, protein and carbs slow stomach emptying | Type 2 and controls, test drinks | None found |

Time of day:

* Solids left the stomach more slowly at 8 PM than at 8 AM in 16 healthy men. [Goo 1987](https://doi.org/10.1016/0016-5085(87)90913-9) [abstract].
* In 19 adults with type 1 and identical meals, tracer-measured meal glucose appearance did not differ between breakfast, lunch and dinner. Insulin sensitivity varied by person with no common pattern. [Hinshaw 2013](https://doi.org/10.2337/db12-1759) [abstract].

## 3. What the clinical trials say about fat, protein and meal size

Direction is consistent. Size is not.

* **Fat, closed loop.** A dinner with 60 g of fat against 10 g, same carbs, needed 42% more insulin on average in 7 adults. The range ran from 17% less to 108% more. The extra insulin was needed 5 to 10 hours after the meal. [Wolpert 2013](https://www.ebi.ac.uk/europepmc/webservices/rest/PMC3609492/fullTextXML) [full].
* **Fat, dose-response.** With 45 g of carbs and 0, 20, 40 or 60 g of fat, more fat lowered glucose in the first two hours and raised it from hour two to five. The modelled doses were 6% more insulin for 20 and 40 g, and 21% more for 60 g, with a growing share delivered later. [Bell 2020](https://europepmc.org/article/MED/31455688) [abstract].
* **Fat and protein together.** A high-fat, high-protein meal needed about 65% more insulin (range 17% to 124%) as 30% up front and 70% over 2.4 hours in 10 adults. [Bell 2016](https://europepmc.org/article/MED/27388474) [abstract].
* **Children.** 35 g of fat or 40 g of protein each raised glucose from about three hours, and the two added up. [Smart 2013](https://europepmc.org/article/MED/24170749) [abstract].
* **Protein alone.** 12.5 to 50 g of protein with no carbs had no significant effect. 75 g and more lowered glucose at one to two hours and raised it at three to five. [Paterson 2016](https://europepmc.org/article/MED/26499756) [abstract].
* **Protein dose.** For 50 g of protein with 30 g of carbs, 30% more insulin cut the late rise without lows. 45% more gave lows in 58% of tests. [Paterson 2020](https://europepmc.org/article/MED/32298501) [abstract].
* **Review.** Fat and protein cause late high glucose, and the best delivery pattern is unclear. [Bell 2015](https://europepmc.org/article/MED/25998293) [abstract].
* **Stomach emptying.** 38 g of fat against 2 g lowered glucose in the first two hours and moved the peak from about 120 to 210 minutes in 7 adolescents. [Lodefalk 2008](https://europepmc.org/article/MED/19183308) [abstract].
* **Meal type, by tracer.** For 121 g of carbs, half had appeared by 100 minutes after a fast meal and by 175 minutes after a slow one. [Elleri 2013](https://europepmc.org/article/MED/23435829) [abstract].
* **Meal size.** At a fixed carb ratio, a 150 g breakfast gave the lowest rise in the first two hours and the highest from 3.5 to 5 hours. [Cordon 2022](https://europepmc.org/article/MED/34415640) [abstract].

The Warsaw method counts 100 kcal of fat and protein as one unit, dosed like 10 g of carbs and extended over hours.

* It cut the six-hour glucose area and raised lows from 9.5% to 35.7% of tests in 42 pump users. [Kordonouri 2012](https://europepmc.org/article/MED/22765260) [abstract].
* In 26 adults on pumps, ignoring fat and protein gave the most readings in range, and dosing for the units added lows. [Haak 2021](https://europepmc.org/article/MED/33878763) [abstract].
* The table of extension hours per unit was found only on a calculator site. It was not confirmed in a paper.
* Trio and iAPS implement a version of it as delayed carb entries, off by default. Trio's is (0.9 × fat + 0.4 × protein) × a percentage, after a 60-minute delay, over up to 8 hours. [Trio](https://triodocs.org/configuration/settings/features/meal-settings/) [full], [iAPS](https://iaps.readthedocs.io/en/dev/settings/services/fatprotein.html) [full].

Split boluses:

* Standard, 70/30 and 60/40 splits held glucose equally to two hours after a high-fat, high-protein meal in 19 children. A 30/70 split did better at four to five hours. The authors suggest at least 60% up front. [Lopez 2017](https://europepmc.org/article/MED/28574182) [abstract].

Under Control-IQ:

* With one carb bolus, adolescents spent 84% of six hours in range after a standard meal, 65% after a high-fat meal and 50% after a high-protein meal. Control-IQ added 26% and 55% more insulin than programmed basal. The meals' carbs differed and the comparison was not randomized. [Marigliano 2026](https://www.ebi.ac.uk/europepmc/webservices/rest/PMC13538753/fullTextXML) [full].
* One trial compared a 60/40 split over two hours with a standard bolus under Control-IQ and reported similar five-hour glucose. Only a meeting abstract's summary was seen. [925-P](https://diabetesjournals.org/diabetes/article/72/Supplement_1/925-P/150015/925-P-Postprandial-Glucose-Control-Using-an) [snippet].

Dose size:

* Larger lispro doses act for longer: the end of effect ran from 5 to 10 hours across 8 to 90 U. [Source](https://europepmc.org/article/MED/34773608) [abstract].
* A 15 U bolus delivered in 30 seconds peaked earlier than the same dose over 10 minutes (98 against 125 minutes). [Regittnig 2019](https://europepmc.org/article/MED/30620643) [abstract].
* No trial of splitting a bolus above 10 U was found.

## 4. Methods that read a meal from one person's records

| Method | Takes in | Gives | Needs | Licence |
|---|---|---|---|---|
| Loop: insulin counteraction and dynamic carb absorption | Glucose, insulin, carb entries, carb ratio, correction factor, an insulin curve | Grams absorbed per five minutes: glucose change minus the change the insulin curve predicts, times carb ratio over correction factor | Readings five minutes apart. No fat or protein input | MIT |
| oref0 deviations | The same | The same quantity, with a floor on the rate | The same | MIT |
| ReplayBG (Padova) | A complete five-minute grid of glucose, carbs, bolus, basal, meal labels, body weight | One absorption rate and one delay per labelled meal of the day, with insulin sensitivity and six other parameters | Six hours or more, starting from a quiet state, under 10% of glucose missing. No fat or protein input | GPL-3.0 |
| Patek's "net effect" | Glucose and pump records | The residual the insulin model does not explain, by regularized deconvolution | Published as a method. No open code was found | |
| Herrero 2012 | Glucose and insulin from meal tests | Glucose appearance without a gut model | Validated on a simulator and two literature datasets, not free living | |

* Loop: [algorithm](https://loopkit.github.io/loopdocs/operation/algorithm/prediction/), [carb code](https://github.com/LoopKit/LoopAlgorithm/blob/main/Sources/LoopAlgorithm/Carbs/CarbMath.swift), [insulin model](https://github.com/LoopKit/LoopAlgorithm/blob/main/Sources/LoopAlgorithm/Insulin/ExponentialInsulinModel.swift), [licence](https://github.com/LoopKit/LoopAlgorithm/blob/main/LICENSE.md) [full]. Loop ignores negative residuals and never counts an entry as absorbing slower than its entered time × 1.5. The wearer picks 30 minutes, 3 hours or 5 hours per entry.
* oref0: [cob.js](https://github.com/openaps/oref0/blob/master/lib/determine-basal/cob.js), [licence](https://github.com/openaps/oref0/blob/master/LICENSE.txt) [full].
* ReplayBG: [repository](https://github.com/gcappon/py_replay_bg), [data requirements](https://gcappon.github.io/py_replay_bg/documentation/data_requirements.html), [paper](https://pubmed.ncbi.nlm.nih.gov/37368794/) [full for the code and documents, abstract for the paper]. `personal-physiology-model-feasibility.md` holds the earlier test of it on this history.
* Patek: [chapter](https://link.springer.com/chapter/10.1007/978-3-319-25913-0_8) [snippet]. Herrero: [paper](https://doi.org/10.1177/193229681200600119) [abstract].
* Open data with fat and protein beside glucose and insulin in type 1: T1DEXI, on request through [Vivli](https://vivli.org/?p=13883). A response model fitted on it explained about a third of the variation in the rise after a meal from the meal's contents. [Paper](https://pmc.ncbi.nlm.nih.gov/articles/PMC11883769/) [snippet].

Harmonic already runs the Loop and oref0 calculation. `CarbsOnBoard` (`harmonic-suggestions`, ADR 185) takes the rise above what bolus insulin should have done, converts it to grams, and caps what is left by Hovorka's two-stage curve with a 30-minute time constant.

## 5. Trial on Connor's history

Six days, 2026-12-28 to 2027-01-02. The scripts and per-meal results are outside the repository. Figures here are counts and directions only.

### What was run

1. **Observed absorption, Loop's way.** Per five minutes: glucose change plus the drop the insulin curve predicts for all delivered insulin (boluses, and basal above or below the profile), converted to grams with the profile's carb ratio and correction factor. It was run with Loop's adult curve and with ADR 177's faster curve, and with the correction factor halved.
2. **A two-stage gut fit.** Hovorka's curve fitted to each meal's cumulative observed absorption, giving one time constant per meal.
3. **ReplayBG 1.4.0**, maximum a posteriori, on four windows of 15 to 18 hours.

The diary's fat, protein and carbs were matched to each meal by time.

### Sample

* 18 eating episodes were found. 12 had three hours of readings before the next meal, under 35 minutes of sensor gap, and a diary record.
* Six were left out: four had under three hours before the next meal, one had an hour of sensor gaps, and one had 30 minutes of readings.
* Two of the 12 are weakened by a long sensor gap that ends just before them.
* Most of the large meals are stacked: more food or more insulin arrives within the window. A low was treated inside the window of seven of the twelve.

### What was seen

* **The timing moves with the insulin curve.** Switching from Loop's curve to ADR 177's moved the midpoint of observed absorption earlier by 30 to 50 minutes on most meals. The midpoint of the insulin's action moved by the same amount. The order of the meals changed little.
* **The gap between food and insulin does not move.** Where glucose stayed level, food and insulin were matched under either curve. Where glucose fell, insulin was ahead. Where it rose late, food was ahead. That reading needs no curve.
* **Two patterns stood out among the large meals.** Mid-day meals with a full single bolus showed insulin ahead: glucose fell within two to three hours and he treated lows. Large evening meals high in fat showed food ahead late: the glucose peak came three to four hours after the first bite, after the bulk of the insulin's action.
* **Observed grams ran below diary grams on several large meals,** under the profile's settings. Theory: the share is not a measurement of the food. A weaker real correction factor, a late tail cut off by the window, or an over-counted meal would each give it.
* **Fat lined up with later arrival, and so did size.** Across the 12 meals, fat ranked with a later absorption midpoint and a larger share after two hours. Carbs and calories ranked nearly as well, and fat and carbs ranked with each other. Protein showed nothing.
* **The link weakened under fixed conditions.** With every window cut to the same 3.5 hours, or the correction factor halved, the fat ranking dropped below what 11 or 12 meals can distinguish from chance.
* **One curve-free check agreed in direction:** meals with more fat had a larger glucose change between the first and third hour.

### How far to trust each result

| Result | Trust | Why |
|---|---|---|
| Per meal, whether insulin or food was ahead, and when | High | Read from glucose, doses and treatments. No model |
| Per meal, clock time of absorption onset, midpoint and end | Low | Shifts 30 to 50 minutes with the insulin curve, and again with the correction factor |
| Grams that "showed up" | Low | Scales with the correction factor, which the history cannot fix (`personal-physiology-model-feasibility.md`) |
| Fat delays arrival for him | Suggestive only | 12 meals, fat tied to meal size, stacked meals, weaker under fixed windows |
| Protein effect | None seen | 12 meals cannot show an effect the trials find only above about 40 g |
| Time-of-day effect | Not testable | Meal type and time of day are the same variable in six days |

### ReplayBG

It ran, and its per-meal figures are not usable.

* Each window fitted in two to five minutes.
* The meal delay landed on its upper bound, 60 minutes, for most meals. The absorption rate landed on a bound or near zero for several. A rate near zero says the carbs never arrived, which fits the glucose trace by removing the meal.
* The fit gave low-treatment carbs a rate near zero in two of three windows that had them.
* Insulin sensitivity differed up to ninefold between windows, and basal glucose ran from about 80 to about 140 mg/dL.
* Theory: the windows break the tool's requirements. None starts from a quiet state, meals overlap, and one rate per meal label cannot follow a stacked dinner. Its single-meal validation does not cover days like these.
* This matches the earlier finding in `personal-physiology-model-feasibility.md`: the fit trades meal size, meal timing and insulin sensitivity against each other.
* Body weight was set to a nominal 75 kg.

## 6. What Harmonic could build

### Now

A per-meal record of how the food arrived against the insulin, for the meal look back (issue #451). For each meal it can state, from records alone:

* what he ate by the diary, what he dosed for, and the insulin given in the window, including Control-IQ's;
* the glucose path: start, peak and its time, lowest and its time, and where it ended;
* whether insulin led (a fall or a treated low before the food caught up) or food led (a late rise), and at what hour;
* a late rise as unexplained when nothing recorded accounts for it;
* the window's quality: sensor gaps, a second meal, a treated low.

A made-up example of the wording: "Pasta, 80 g by the diary, dosed for 60 g in one bolus. Level for 90 minutes, then rose 70 mg/dL to a peak at 3 h 20 min. Control-IQ added 1.8 U. Food was ahead of insulin from the second hour."

The observed-absorption curve can be drawn beside the insulin curve as a picture of that gap. Its clock times must carry the caveat that they move with the assumed curve.

A saved meal's track record follows from the same record: the times he ate it, how he dosed it, and which way each went.

### With months of logging

* A personal timing class per saved meal or per kind of meal (fast, medium, slow), from repeated eatings. The 2026 cluster study suggests three classes are what such data separates.
* Whether fat or meal size moves his timing, once there are enough unstacked meals to separate the two. Siket's effects, a fraction of a minute per gram, say one person needs on the order of a hundred clean meals.
* Which split went better for him on large meals, as a count of outcomes by split, once extended boluses have been used enough times.

### Not supportable

* A fitted physiological model of his digestion that says how many grams arrived when. The scale rests on the correction factor and the timing on the insulin curve, and neither is identifiable from this history.
* A dose or a split computed from such a model.
* A fat-protein unit dose. The independent trials found it adds lows.
* A time-of-day or body-weight term. The published evidence for time of day is individual, and weight only scales the population models.

### A suggested split above a dose size he sets

What can be honest: when a bolus exceeds his own limit, offer to extend part of it, and show the published range (60% to 70% up front, the rest over about two hours, from trials without automated delivery) beside his own past outcomes with each pattern. The share and the length stay his. That is a convenience over his own rule, not a finding about his digestion. It is a dosing feature, so it needs the risky-change review and his decision.

## 7. Where a digestion model would sit

* `harmonic-forecast` copies the pump's forecast. It takes the pump's own carb accounting and must stay a copy. A digestion model does not belong in it.
* `harmonic-suggestions` holds the insulin curve (ADR 177) and `CarbsOnBoard`, which already is the Loop calculation with Hovorka's cap. The per-meal record is the same arithmetic run backwards over a finished meal, with basal against profile added as `InsulinOnBoard` already does. It belongs beside them as a reader of history, not in the path of a suggestion.
* A per-meal timing class, once there is data for it, would replace the fixed 30-minute constant in `CarbsOnBoard` for that meal. That changes Carbs needed and suggested boluses, so it is a dosing change with its own decision record.
* ReplayBG is GPL-3.0 and stays an offline research script.

## Not confirmed

* Hovorka's original parameter table and units, and the Dalla Man 2007 table.
* Whether UVA/Padova's 2018 version varies meal parameters by time of day.
* The Warsaw method's table of extension hours.
* Insulin aspart's duration by dose: a 2003 abstract's title says no increase, and another analysis disagrees.
* Most trial figures marked [abstract] or [snippet] above.
* No search was made for tracer studies of fat and protein in adults under automated delivery beyond those listed.
