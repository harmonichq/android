# Testing with the watch simulator

Harmonic's debug build can talk to the Garmin watch app running in Connect IQ's simulator on the Mac, with the phone app in an Android emulator. The runbook and the script that sets it up are in the garmin repo: [`docs/simulator.md`](https://github.com/harmonichq/garmin/blob/main/docs/simulator.md) and `tools/simulator-link.sh`.

## What the debug build adds

- A screen that only adb can open: `com.harmonichq.watch.simulator.WatchSimulatorActivity`, in `mobile/src/debug`. Release builds do not have it.

  ```bash
  adb -s emulator-5620 shell am start -n com.harmonichq.android/com.harmonichq.watch.simulator.WatchSimulatorActivity
  ```

- The screen runs Harmonic's own watch link, bolus layer and ControlX2's calculator, with these stand-ins:
  - **Simulated pump** (`SimulatedPump`). It answers the PumpX2 messages those ask for, 300 ms later, and delivers a bolus at 0.05 U a second, so there is time to cancel one. Of an extended bolus it gives the part now alone, with no later part to stop. Its bolus settings are made up: 1 U per 10 g, target 110 mg/dL, 1 U per 40 mg/dL.
  - **Made-up readings** (`MadeUpGlucose`). One reading every 5 minutes, on a slow wave between about 80 and 200 mg/dL.

  - **Made-up forecast** (`MadeUpAdvice`). A forecast and 12 g of carbs on board at every reading. The rest is the app's own `HarmonicSuggestions`, notifications included. To have a suggested bolus of 0.30 U, 5 g of Carbs needed, or neither, from a reading taken at once:

    ```bash
    adb -s emulator-5620 shell am start -n com.harmonichq.android/com.harmonichq.watch.simulator.WatchSimulatorActivity --es asks bolus
    ```

    `--es asks carbs` and `--es asks nothing` do the others. Each also works while something is up, from another reading taken at once:

    - `--ei units 45` changes the suggested bolus to 0.45 U, and `--ei grams 8` Carbs needed to 8 g. The amount stays for the next ones.
    - `--ez quiet true` mutes a suggested bolus, as Mute in Settings does, whatever the time. `--ez quiet false` ends it.

     Pre-boluses are the app's own too.

  - **Made-up SparkyFitness and Claude** (`MadeUpMeals`, #430), for a meal spoken into the watch. Each food named, between "and"s, has 20 g. The meal is worked out and saved by the app's own Meal, and read by Android's own speech recognizer, which needs the microphone allowed.

    The screen can speak a made-up recording in the watch's place, in the watch's pieces and at its pace. Open Harmonic once, which makes the app's folder on the shared storage, and with it the pump service that would run on a phone. Then allow the microphone, put the recording in that folder, and turn the screen off in the seconds before it starts:

    ```bash
    say -o build/made-up.aiff "two eggs and a slice of toast"
    ffmpeg -i build/made-up.aiff -ac 1 -ar 16000 -c:a libopus -b:a 16k build/made-up.ogg
    adb -s emulator-5620 shell pm grant com.harmonichq.android android.permission.RECORD_AUDIO
    adb -s emulator-5620 push build/made-up.ogg /sdcard/Android/data/com.harmonichq.android/files/
    adb -s emulator-5620 shell am start -n com.harmonichq.android/com.harmonichq.watch.simulator.WatchSimulatorActivity --es recording made-up.ogg --ei after 20
    adb -s emulator-5620 shell input keyevent KEYCODE_SLEEP
    ```

    The log's `answer:` lines, under `WatchSimulator`, say what came and how much of it. Add `--ez says true`, and they have the words and the foods too. Never use or commit a recording of a person.

  Nothing on the screen reaches Bluetooth, a pump, Dexcom or Tandem.
- Garmin's SDK runs in its tethered mode (`SdkGarminConnect(context, toSimulator = true)`). Harmonic listens on port 7381; `adb -s <emulator> forward tcp:7381 tcp:7381` joins it to the simulator.
- The screen stops the app's normal watch link first: Garmin's SDK is one per process. Use a fresh emulator install, with no pump paired. If the emulator's image already has Harmonic, clear it first (`adb -s emulator-5620 shell pm clear com.harmonichq.android`): its own service would start, stop the made-up suggestions and take Garmin's SDK back. The simulator connecting after that crashes the app inside the SDK (`IQMessageReceiver.getDeviceListenerContainer` on a null receiver). Only the SDK's tethered mode has that step, so the normal app cannot crash there.

## What to know

- In tethered mode every message from the simulator carries an empty app id, so the link listens under that id.
- The tethered SDK holds each message about 7 seconds ("Simulating BLE"), so answers on the watch take 7 to 15 seconds.
- Do not reinstall or stop Harmonic while the simulator is connected. In one run, the simulator then stopped loading apps until it was restarted.
- Every adb command names the emulator: Connor's phone is often attached. Take `/tmp/harmonic-emulator.lock` before starting an emulator, and run one at a time.
- `adb -s emulator-5620 logcat -s WatchSimulator WatchLink BolusRequests ConnectIqWatch ConnectIQ-AdbConnection` shows the phone's side. `WatchSimulator` lines are the simulated pump's.
