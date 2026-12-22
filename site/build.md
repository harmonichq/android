---
title: Build and install
nav_order: 7
---

# Build and install

There is no packaged release yet. Build the app from source.

## You need

- A Tandem t:slim X2 with Control-IQ.
- An Android phone on Android 8 or later. Development is on a Samsung S22.
- JDK 17 or later and the Android SDK, or Android Studio.

## Build

```bash
git clone https://github.com/harmonichq/android
cd android
./gradlew :mobile:assembleDebug
```

The APK lands in `mobile/build/outputs/apk/`. With a phone attached over ADB:

```bash
./gradlew :mobile:installDebug
```

## First run

1. Open Devices and pair the pump with the code the pump shows.
2. Optional: pair a Dexcom G7 under Devices, or sign in to Dexcom Share in Settings.
3. Optional: turn on Boluses and Carbs under Settings → Suggestions.

Reading a G7 directly needs three key values that are not in the repository. [`docs/g7-direct.md`](https://github.com/harmonichq/android/blob/main/docs/g7-direct.md) says how a build gets them. Without them the app reads glucose from the pump and Dexcom Share.

## Tests

```bash
./gradlew :harmonic-forecast:test :harmonic-suggestions:test
```

runs the forecast and suggestion tests on any machine, with no phone. `scripts/full-suite.sh` runs everything: the release build, every module's tests and the screen pictures.

## This site

The site is Jekyll, in `site/`. Its app pictures are drawn by the app's own screen tests and copied in when the site is built:

```bash
site/pictures.sh
cd site && bundle install && bundle exec jekyll serve
```

## Licence and credits

GPLv3. Built on [ControlX2](https://github.com/jwoglom/controlX2) and [PumpX2](https://github.com/jwoglom/pumpx2) by jwoglom. The G7 sign-on is ported from [xDrip+](https://github.com/NightscoutFoundation/xDrip). Parts of the suggestion rule are copied from [OpenAPS oref0](https://github.com/openaps/oref0).
