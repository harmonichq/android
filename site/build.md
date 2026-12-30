---
title: Build and install
nav_order: 9
---

# Build and install

There is no packaged release yet. Build the app from source.

## You need

- A Tandem t:slim X2 with Control-IQ.
- An Android phone on Android 8 or later. Development is on a Samsung S22.
- JDK 17 or later and the Android SDK, or Android Studio.

## Build

```bash
git clone https://github.com/harmonichq/harmonic-diabetes
cd harmonic-diabetes
./gradlew :mobile:assembleDebug
```

The APK lands in `mobile/build/outputs/apk/`. For a development install on an emulator:

```bash
./gradlew :mobile:installDebug
```

## First run

1. Open Settings → Devices and pair the pump with the code the pump shows.
2. Optional: pair a Dexcom G7 under Devices, or sign in to Dexcom Share in Settings.
3. Optional: turn on Boluses and Carbs under Settings → Suggestions.

Reading a G7 directly needs three key values that are not in the repository. [`docs/g7-direct.md`](https://github.com/harmonichq/harmonic-diabetes/blob/main/docs/g7-direct.md) says how a build gets them. Without them the app reads glucose from the pump and Dexcom Share.

## Tests

```bash
./gradlew :harmonic-forecast:test :harmonic-suggestions:test
```

runs the forecast and suggestion tests on any machine, with no phone. `scripts/full-suite.sh` builds the release APK and checks the modules, Python engine, screen pictures and local workflow.

For a reviewed change, follow the [local verification steps](https://github.com/harmonichq/harmonic-diabetes/blob/main/AGENTS.md#running--testing). A small change can use targeted tests to merge. A verified phone update always needs a full local pass for the combined code. If a squash preserves the tree and local inputs, the original tested APK can be reused. The verified update refuses a build made without the G7 key values, or one signed with another key than the app on the phone. It cannot check the records of a build that is not a debug build, and says so.

## This site

The site is Jekyll, in `site/`. Its app pictures are drawn by the app's own screen tests and copied in when the site is built:

```bash
site/pictures.sh
cd site && bundle install && bundle exec jekyll serve
```

## Licence and credits

GPLv3. Built on [ControlX2](https://github.com/jwoglom/controlX2) and [PumpX2](https://github.com/jwoglom/pumpx2) by jwoglom. The G7 sign-on is ported from [xDrip+](https://github.com/NightscoutFoundation/xDrip). Parts of the suggestion rule are copied from [OpenAPS oref0](https://github.com/openaps/oref0).
