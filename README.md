# Harmonic for Android

Find out from your own history what keeps happening, and which pump settings to change. For a Tandem t:slim X2 running Control-IQ, worked out on your phone.

**[Read the docs →](https://harmonichq.github.io/android/)**

<p>
<img src="harmonic-ui/src/test/snapshots/roborazzi/InsightsPictureTests/insights_patternOpen.png" alt="Insights: patterns that keep happening (sample values)" width="240">
<img src="harmonic-ui/src/test/snapshots/roborazzi/InsightsPictureTests/insights_tuning.png" alt="Tuning: basal, carb ratio and correction factor by time of day (sample values)" width="240">
<img src="harmonic-ui/src/test/snapshots/roborazzi/RealMomentPictureTests/overview_real.png" alt="Overview of 14 days" width="240">
</p>

> [!WARNING]
> Experimental software that can deliver insulin. It is not a medical device, has no regulatory approval and is not affiliated with or supported by Tandem or Dexcom. You carry the risk of using it.

## What it is for

**See what keeps happening.** Insights counts the patterns in your last 30 days, such as highs after meals and lows after corrections, and ranks them by how bad and how often. [Insights →](https://harmonichq.github.io/android/insights.html)

**Know which settings to change.** Tuning works out your basal, carb ratio and correction factor by time of day, and shows the range your history supports beside what the pump has. It only suggests: you enter a change on the pump yourself. [Tuning →](https://harmonichq.github.io/android/tuning.html)

**See whether it helped.** After you change a basal rate or carb ratio, the next two weeks are compared with the time before.

**Look back.** Day shows every bolus and basal change against glucose. Overview gives time in range, GMI and a glucose profile over 14, 30 and 90 days. All of it is worked out on the phone.

## What it also does

**See where glucose is going.** Now's chart carries on past the newest reading. The first 30 minutes are Control-IQ's own forecast, reproduced on the phone to within a fraction of a mg/dL. Harmonic takes the same model on to two hours. [The forecast →](https://harmonichq.github.io/android/forecast.html)

**Get a nudge before it gets there.** When the forecast stays above target, Harmonic suggests a small bolus. When it heads low, it asks for carbs. Deliver is one tap, on the phone or from the notification, and nothing is sent without it. [Suggestions →](https://harmonichq.github.io/android/suggestions.html)

<p>
<img src="harmonic-ui/src/test/snapshots/roborazzi/RealMomentPictureTests/now_suggested.png" alt="Now with a suggested bolus and the forecast on the chart" width="240">
<img src="harmonic-ui/src/test/snapshots/roborazzi/RealMomentPictureTests/now_carbsNeeded.png" alt="Carbs needed" width="240">
<img src="harmonic-ui/src/test/snapshots/roborazzi/RealMomentPictureTests/notification_high.png" alt="The notification, pulled down" width="300">
</p>

**Bolus from your phone.** The pump's calculator and Harmonic's own figure sit side by side before you confirm. Pre-bolus doses the correction early and finishes at the meal.

**Glucose that keeps arriving.** Readings come from the pump. When it is late or out of reach, the phone reads a paired Dexcom G7 directly, and only then, to save battery. Dexcom Share covers when the sensor cannot be read.

## Docs

[The app](https://harmonichq.github.io/android/screens.html) · [Insights](https://harmonichq.github.io/android/insights.html) · [Tuning](https://harmonichq.github.io/android/tuning.html) · [The forecast](https://harmonichq.github.io/android/forecast.html) · [Suggestions](https://harmonichq.github.io/android/suggestions.html) · [How it works](https://harmonichq.github.io/android/how-it-works.html) · [Safety](https://harmonichq.github.io/android/safety.html) · [Build and install](https://harmonichq.github.io/android/build.html)

The pictures are drawn by the app's own screens from real pump and sensor history with the dates changed. The Insights and Tuning pictures show sample values.

## Build

```bash
git clone https://github.com/harmonichq/android
cd android
./gradlew :mobile:installDebug
```

You need JDK 17 or later, the Android SDK and a phone on Android 8 or later. More in [Build and install](https://harmonichq.github.io/android/build.html).

## Building with a local PumpX2

Publish PumpX2 to your local Maven repository, then build with `use_local_pumpx2` set:

```bash
git clone https://github.com/jwoglom/pumpx2 && cd pumpx2 && ./gradlew build publishToMavenLocal
```

```bash
./gradlew build -Duse_local_pumpx2=true
```

Or set `use_local_pumpx2=true` in `local.properties` for Android Studio. After rebuilding PumpX2 at the same version, run `./gradlew build --refresh-dependencies` so the cached copy is replaced.

## For contributors

- [`docs/HARMONIC.md`](docs/HARMONIC.md): how this fork stays compatible with ControlX2, and the working rules.
- [`AGENTS.md`](AGENTS.md): the repository guide.
- [`docs/adr/`](docs/adr): decision records. [`docs/research/`](docs/research): the forecast research.
- The docs site is in [`site/`](site) and publishes from `main`.
- Screen pictures are Roborazzi baselines under `harmonic-ui/src/test/snapshots/roborazzi/`. Record them with `./gradlew :harmonic-ui:recordRoborazziDebug` and commit changed pictures with the change that caused them.

## Credits and licence

GPLv3. Harmonic is a fork of [ControlX2](https://github.com/jwoglom/controlX2) and talks to the pump through [PumpX2](https://github.com/jwoglom/pumpx2), both by jwoglom. The G7 sign-on is ported from [xDrip+](https://github.com/NightscoutFoundation/xDrip). Parts of the suggestion rule are copied from [OpenAPS oref0](https://github.com/openaps/oref0).
