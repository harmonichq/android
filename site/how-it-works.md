---
title: How it works
nav_order: 3
---

# How it works

Harmonic is a fork of [ControlX2](https://github.com/jwoglom/controlX2). ControlX2 supplies the pump connection, built on [PumpX2](https://github.com/jwoglom/pumpx2). Harmonic supplies the screens, the glucose sources, the forecast, the suggestions and the history engine.

```mermaid
flowchart TD
  pump[Tandem pump<br>Control-IQ] <-->|Bluetooth| service[Background service]
  g7[Dexcom G7] -->|Bluetooth, when the pump is late| glucose[Glucose feed]
  share[Dexcom Share] -->|when both are late| glucose
  service --> glucose
  service --> history[(Pump history)]
  glucose --> forecast[Forecast model]
  history --> forecast
  forecast --> rules[Suggestion rules]
  rules --> now[Now and notifications]
  history --> engine[History engine]
  engine --> tabs[Day, Insights, Overview]
  now -->|your tap on Deliver| bolus[Bolus layer]
  bolus --> service
```

## The pump link

A background service holds the Bluetooth connection to the pump and keeps running with the app closed. It reads the pump's status, fetches its history log, and carries bolus requests.

Every bolus goes through one layer, whichever screen asked for it. That layer sends a request to the pump at most once, allows one bolus at a time, and reads the pump back before it reports a result. A request it cannot confirm is shown as No answer with a Check again button. It is never resent by itself.

## Where glucose comes from

1. **The pump.** The phone asks for the pump's reading just after each one is due.
2. **The sensor.** If the pump's reading is two minutes late and a G7 is paired, the phone reads the sensor directly. With no pump connected it reads the sensor at each reading.
3. **Dexcom Share.** If the sensor cannot be asked or its last read missed, the phone asks Share.

A reading seen by two sources is kept once. The G7 sign-on is ported from [xDrip+](https://github.com/NightscoutFoundation/xDrip), which is why the app is GPLv3.

## At each reading

1. The phone asks the pump for its insulin on board, last bolus, clock, Control-IQ mode and whether a bolus is running.
2. It builds the last 12 hours of readings, boluses, basal and carbs from the pump's history.
3. The [forecast model]({% link forecast.md %}) runs over those 12 hours and gives a line from 5 to 120 minutes ahead.
4. [Carbs needed]({% link suggestions.md %}#carbs-needed) is worked out from the line.
5. If no carbs are needed, the [bolus rule]({% link suggestions.md %}#the-bolus-rule) runs.
6. Now shows the answer, and a notification alerts if a suggestion or a carb request starts.

An answer is good for ten minutes after its reading. After that the card goes and Deliver sends nothing.

## History on the phone

Day, Insights and Overview come from Harmonic's analysis engine, the same Python code that runs the Harmonic website. It runs inside the app through Chaquopy, over a SQLite store on the phone, with no server. Finished days are worked out once and kept.

Pump history can also be uploaded to your Tandem Source account from Settings. It is off until you sign in.

## Modules

| Module | What it holds |
|---|---|
| `mobile` | The app: ControlX2's service under Harmonic's screens |
| `harmonic-ui` | Every screen, in Jetpack Compose |
| `harmonic-forecast` | The forecast model |
| `harmonic-suggestions` | The bolus rule, Carbs needed and carbs on board |
| `harmonic-bolus` | Bolus requests: sent once, read back |
| `harmonic-glucose`, `harmonic-g7` | The glucose feed, the G7 link and Dexcom Share |
| `harmonic-data` | The history store and the analysis engine |
| `harmonic-watch` | Messages to and from a Garmin watch |

`harmonic-forecast` and `harmonic-suggestions` are plain Kotlin with no Android in them, so their tests run on any machine.
