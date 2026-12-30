# The docs site's pictures

Every picture on the docs site is drawn by the app's own screens in a test, so nobody takes a screenshot by hand. The cases in them are real ones from Connor's history, with the dates changed.

## After a redesign

The data stays as it is, and only the drawing runs again:

```bash
./gradlew :harmonic-ui:recordRoborazziDebug --tests '*RealMomentPictureTests' --tests '*HarmonicPictureTests' --tests '*ForecastOnNowPictureTests'
```

1. Look at each picture. If a screen is gone or a button was renamed, change its test in `RealMomentPictureTests`.
2. Read the captions and text beside the pictures in `site/` against the new screens.
3. Merge. The site takes its pictures from the golden ones each time it is built (`site/pictures.sh`), and that build stops if a page names a picture that is gone.

## The cases

A case is found by the number the pump gave one of its records then (`seq_num` in `basal_events`). The first four files below are written by `scripts/site-pictures.py`, which holds the numbers.

| Case | Pump record | Data | Pictures (`RealMomentPictureTests/`) | What it shows |
|---|---|---|---|---|
| A late meal bolus and a low | 3078392 | `RealDay.kt` | `day_real`, `day_real_chart` | 55 g bolused at 11:37 AM with glucose already climbing, and a low of 55 at 5:49 PM |
| Glucose asks about that low | 3078772 | `RealDay.kt` | `day_real_low` | The question, that evening |
| 30 days | 3136815 | `RealOverview.kt` | `overview_real`, `overview_real_meals` | 82.9% in range, up 7.2 on the 30 days before |
| Before a basal change | 3039187 | `RealInsights.kt`, `beforeTheChange` | `tuning_real`, `basal_real`, `carbRatio_real` | 0.72 → 0.86 U/h suggested from 6 AM, and 5.6 → 5.3 g/U from 11 AM |
| The change followed | 3088848 | `RealInsights.kt`, `changeFollowed` | `insights_real`, `change_real` | Day 12 of 14, before and after, and the patterns of those 30 days |
| High, with a bolus suggested | 3064312 | `RealMoments.kt`, `highAndSuggested` | `now_suggested`, `now_suggested_24h`, `page_suggested`, `notification_high`, `notification_collapsed_high` | 206 after a meal, 0.25 U suggested |
| Falling, with carbs needed | 3080855 | `RealMoments.kt`, `fallingAndCarbsNeeded` | `now_carbsNeeded`, `page_carbsNeeded` | 88 and falling, 4 g needed |
| Easing down | 3101131 | `RealMoments.kt`, `easingDown` | `now_noBolus`, `notification_inRange` | In range, nothing to suggest |
| Falling before a meal | 3072522 | `RealMoments.kt`, `fallingBeforeMeal` | `compare_real` | 65 g at 100 and falling: the pump's calculator says 11.06 U, and Harmonic 10.35 U |

Two pictures have no history in them: `HarmonicPictureTests/devices_usual` and `ForecastOnNowPictureTests/settings_bothOn`.

## Taking the data again

This is needed only when a screen starts to show something the files above do not hold, or for a new case.

1. Take a copy of Harmonic's history database, outside the repo. Never open the live one.
2. Run the script. It takes about a minute, and writes the Kotlin files and nothing else into the repo:

   ```bash
   ./gradlew :harmonic-data:fetchHarmonicEngine
   python3 scripts/site-pictures.py <copy of the database> <empty working folder>
   ```

3. Look at the diff. A newer engine can answer an old day differently, and then the captions change too.
4. Record the pictures, as above, and delete the copy.

For a new case, add its record number to the script and a row to the table.

The script writes only the glucose and the bolus times in `RealMoments.kt`. The other figures there, such as the suggested amount and the forecast's line, are typed in from `ForecastReplayTest`, whose comment has the command. `mealAnswer` was worked out by hand from that line, and the pump's calculator from the settings of the time.
