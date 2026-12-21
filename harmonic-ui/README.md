# harmonic-ui

Harmonic's screens: the theme (colours, Inter, icons), the shared parts (cards, buttons,
badges, the top and bottom bars, the slide-up panel) and the shell with its five tabs.
The design is [`docs/design/harmonic-app.md`](../docs/design/harmonic-app.md); exact sizes
and colours come from [`mockups/now.py`](../mockups/now.py).

This module knows nothing about ControlX2. `MainActivity` hands ControlX2's screens to
`HarmonicApp` as a slot, and Settings opens them until each is replaced.

The Devices tab and pump pairing read a `PumpLink` (`pump/PumpLink.kt`). The app's one is
`com.harmonichq.android.ControlX2PumpLink` in `:mobile`, one per process, which reads and pairs
through ControlX2's own code; the tests use `FakePump`. Now reads that same `PumpLink` for on
board, the last bolus, the basal rate and the connection, and a `NowLink` (`now/NowLink.kt`) for
glucose and the bolus requests: the app's is `com.harmonichq.android.ControlX2Now`, also one per
process, and the tests use `FakeNow`. The Bolus and Log carbs panels are one per process too, so
turning the phone keeps a request under way on screen. The Dexcom Share page and Settings' Dexcom
Share row read a `DexcomLink` (`dexcom/DexcomLink.kt`); the app's one is
`com.harmonichq.android.GlucoseDexcomLink`, which signs in through `harmonic-glucose`, and the
tests use `FakeDexcom`. The Devices tab and Pair sensor read a `GlucoseLink`
(`glucose/GlucoseLink.kt`): each source's newest reading, the phone's sensor link and its pairing;
the app's one is `com.harmonichq.android.GlucoseSourcesLink`, the tests use `FakeGlucose`, and
`GlucoseLink.None` is the default. Day reads a `DayLink` (`day/DayLink.kt`): the engine's answers for a day, its navigator and its
questions, in the shapes the engine serves them. Nothing in `:mobile` supplies one yet (A9 will), so
Day is the bare tab until then; the tests use `FakeDay`. Settings takes its services' states as a
function it calls again whenever the app comes back to it, and Send a problem report as a callback
(`shareProblemReport` in `:mobile`).

## Pictures

    ./gradlew :harmonic-ui:recordRoborazziDebug   # write src/test/snapshots/roborazzi/
    ./gradlew :harmonic-ui:verifyRoborazziDebug   # fail if a picture changed

Every picture is 360 x 780 dp, dark, at xhdpi (720 x 1560 px, the size of one phone in
`mockups/now/`). Every number in them is made up.

## Inter

`src/main/res/font/inter_*.ttf` are static 400, 500, 600 and 700 cuts of the variable latin
subset the website embeds in `harmonic/frontend/fonts/inter.css` (Google Fonts Inter v20,
`UcC73FwrK3iLTeHuS_nVMrMxCp50SjIa1ZL7.woff2`, sha256
`3100e775e8616cd2611beecfa23a4263d7037586789b43f035236a2e6fbd4c62`), made with fontTools'
instancer. Android cannot load woff2. The licence is the SIL Open Font License, shipped in
the app as `assets/licenses/Inter-OFL.txt`.

The launcher icon's "H" is Inter's capital H at weight 630, sized as in the website's favicon.
