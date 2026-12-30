# The phone smoke test

`HarmonicSmokeTest` opens the real debug app on harmonic-data's test store and opens Home,
Trends, Glucose and Insights in turn, then Devices from Settings. It waits until Trends, Glucose and Insights show the
engine's answers. It fails on a crash, on a screen that never shows its answers, and on any
error the engine logs (an answer that failed, or an engine that would not load).

The test store is the engine's synthetic database plus shapes real stores hold that it lacks,
written by `harmonic-data/src/test/python/real_shapes.py` (`:harmonic-data:testStore`): a
reading whose duplicate records disagree, so the engine withholds its value; a Trial with no
comparison context, so its comparison is unavailable; and the pump profile captured every hour,
nearly always unchanged, as a store moved from the website holds it. Add a shape there when
real data shows one the tests missed; the Python tests and the engine answers the JVM tests read use the same store.

Run it from the repo root:

```bash
./gradlew :mobile:phoneDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.harmonichq.android.HarmonicSmokeTest
```

Gradle downloads the emulator image (Pixel 6, API 34, Google ATD) on the first run, then starts
a headless emulator, runs the test and shuts the emulator down. No phone, emulator window or
person is needed. Results are in `mobile/build/outputs/androidTest-results/managedDevice/`.

Cost on an Apple-silicon Mac: about 30 s with the emulator image already downloaded. The first run on a machine also downloads the image once, which took about 1.5 minutes here.
