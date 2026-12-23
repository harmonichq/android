# Which PumpX2 control requests work on the t:slim X2

Researched and tested 2026-12-18 against PumpX2 v1.9.0 (the version Harmonic shipped then) and the operator's own pump.

## Answer

Only remote bolus works on this pump. The pump refused every other control request tried, including writes that would have changed nothing. Harmonic therefore cannot apply an Insights change to a profile, set a temp rate, or switch Sleep or Exercise mode over Bluetooth. Those changes stay manual, on the pump.

PumpX2's own README says the same thing: "Non-bolus control features: these are not supported in current t:slim X2 firmware" (README.md:38 at v1.9.0). ControlX2 upstream hides those actions on an X2 and tells the user "Only remote bolus is supported" (`Actions.kt:217-219`). Upstream PR [jwoglom/controlX2#116](https://github.com/jwoglom/controlX2/pull/116) disabled Sleep/Exercise mode and temp rate on non-Mobi pumps for the same reason.

## The pump

The app reads these values on every connect, and its debug logs record them:

| Field | Value |
|---|---|
| Model | t:slim X2 (model 1002717, part 1018982) |
| API version | 4.1 |
| Firmware build (`armSwVer`) | 1191254374 |
| Pairing | 6-digit code (JPAKE) |
| Control-IQ | on |

API 4.1 is newer than any version PumpX2 1.9.0 names. Its newest X2 entry is API 3.4, for software v7.8. Its Mobi entries are 3.5 to 3.8 (`KnownApiVersion.java:4-22`). No source maps API 4.1 to a firmware release.

## What was tested on the pump

The operator held the pump and watched the CGM during the test. Each command went through Harmonic's own pump connection and signing, using its debug HTTP API. Each result was read back before the next command was sent.

| Request | Sent | Pump reply | Pump state after |
|---|---|---|---|
| SetTempRate | 15 min at 90% | `ErrorResponse` (undefined error) | no temp rate running |
| SetModes | Sleep mode off | `ErrorResponse` | still in Sleep mode |
| CreateIDP | copy of the active profile as "HXTEST" | `ErrorResponse` | still 5 profiles |
| SetIDPSegment | an inactive profile's segment 0, target BG written back at its current value | `ErrorResponse` | segment unchanged |
| SetMaxBolusLimit | 15 u, the current value | `ErrorResponse` | max bolus unchanged |
| BolusPermission, then BolusPermissionRelease (control check) | permission with no bolus, released at once | status 0 for both | nothing delivered |

The bolus-permission pair proves that the signing and connection path works. The refusals come from the pump, not from Harmonic. Every refusal had the same shape: a generic error with no request code, which looks like the pump not recognising the command at all.

## What each request needs, per PumpX2 1.9.0

Every request below is HMAC-signed. It needs an authenticated pairing (a 16-character code, or the 6-digit JPAKE key) and "Mobile Connection" turned on at the pump (README.md:53). PumpX2 checks only one thing before sending: whether insulin-affecting actions are enabled in the app (`Packetize.java:60-62`). It never checks `minApi` or `supportedDevices`, so the pump's own reply decides.

| Request | PumpX2 says | Changes insulin delivery | ControlX2 upstream UI | On this pump |
|---|---|---|---|---|
| SetTempRate / StopTempRate | Mobi only, API 3.5+; Control-IQ must be off | yes | phone (Mobi only); watch (no model check) | refused |
| SuspendPumping / ResumePumping | Mobi only | yes | phone and watch | not sent; same Mobi tag |
| SetModes (Sleep, Exercise) | Mobi only, API 3.5+; Control-IQ must be on | yes | phone (Mobi only); watch (no check) | refused |
| SetSleepSchedule | Mobi only, API 3.5+ | no flag | Control-IQ settings | not sent; same Mobi tag |
| Create / Delete / Rename / SetActive IDP | Mobi only | yes | Debug screen only | Create refused |
| SetIDPSegment | untagged (defaults: all devices, API 2.1) | no flag | Debug screen only | refused |
| SetIDPSettings | untagged | no flag | Debug screen only | not sent |
| ChangeControlIQSettings | untagged | no flag, but can turn Control-IQ off | Control-IQ settings | not sent |
| SetMaxBasalLimit / SetMaxBolusLimit | untagged | no flag | Safety limits screen | max bolus refused |
| Alert, reminder, CGM-alert, sound and snooze settings | untagged | no | Sound settings, Debug | not sent |

An untagged request only means PumpX2 never recorded where it works. The pump refused both untagged writes that were tried, and both were no-ops. That makes the untested untagged requests unlikely to work.

Two field notes for whoever revisits this on a Mobi or on new X2 firmware:

* SetIDPSegment changes one segment's start time, basal (milliunits/h), carb ratio (×1000), target BG and ISF. A status bitmask names the fields being set: basal 1, carb ratio 2, target 4, ISF 8, start time 16. It takes the profile id and its slot from `ProfileStatusResponse`, and an operation: 0 modify, 1 create, 2 delete (`SetIDPSegmentRequest.java:83-147`). Read it back with `IDPSegmentRequest(idpId, segmentIndex)`. Asking for a segment index that doesn't exist makes the pump drop the Bluetooth connection (`IDPSegmentResponse.java:16-19`). No source says whether the active profile can be edited.
* SetTempRate takes 15 to 4,320 minutes and 0 to 250% (`SetTempRateRequest.java:38-53`).

## What would make these work

* **A Tandem Mobi.** PumpX2 built these requests for the Mobi, and ControlX2 enables them only on one.
* **New X2 firmware that adds them.** Nothing public says Tandem plans this. If the pump's API version changes, re-run the table above. Use no-op writes first (write a current value back), then a 15-minute temp rate that you stop at once.
* **No route through PumpX2 on this firmware.** The pump rejects these commands before acting on them, so no client-side change can help.

The Insights flow should keep presenting profile changes for the operator to enter on the pump.

## Re-running the test safely

1. Hold the pump and watch the CGM throughout.
2. Read the current state first: `TempRateRequest`, `ControlIQInfoV2Request`, `ProfileStatusRequest`, `IDPSegmentRequest`.
3. Send a no-op write before any real change.
4. Undo each change before sending the next:
   * Stop a temp rate from the pump's temp rate screen, or with StopTempRate.
   * Switch Sleep or Exercise mode back on the pump's Activity screen.
   * Delete a test profile in My Pump → Personal Profiles.
   * Set a changed segment back on the pump.
5. Turn Harmonic's debug API back off afterwards. It leaves a password-protected pump-control port open on the phone.
