---
title: How it works
nav_order: 7
---

# How it works

Harmonic keeps your pump's history on the phone and works everything out there: patterns, settings, the forecast and suggestions. There is no server.

It is a fork of [ControlX2](https://github.com/jwoglom/controlX2), which supplies the pump connection, built on [PumpX2](https://github.com/jwoglom/pumpx2). Harmonic adds the screens, the glucose sources, the history engine, the forecast and the suggestions.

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
  service --> tests[Tuning tests]
  history --> engine[History engine]
  carbs[Carbs you log] --> engine
  engine --> tabs[Day, Insights, Overview]
  tests --> tabs
  now -->|your tap on Deliver| bolus[Bolus layer]
  bolus --> service
```

## The pump link

A background service holds the Bluetooth connection to the pump and keeps running with the app closed. It reads the pump's status, fetches its history log, and carries bolus requests.

Every bolus goes through one layer, whichever screen asked for it. That layer sends a request to the pump at most once, allows one bolus at a time, and reads the pump back before it reports a result. A request it cannot confirm is shown as No answer with a Check again button. It is never resent by itself.

## Where glucose comes from

1. **The pump.** The phone asks for the pump's reading just after each one is due.
2. **The sensor.** If the pump's reading is two minutes late and a G7 is paired, the phone reads the sensor directly. It answers at its next five-minute wake, so the reading can take a few minutes more. With no pump connected it reads the sensor at each reading.
3. **Dexcom Share.** If the sensor cannot be asked or its last read missed, the phone asks Share.

**The sensor is read only when it is needed, to save the phone's battery.** The phone already holds a Bluetooth link to the pump, and the pump already gets every sensor reading, so taking them from the pump costs little. Pairing a G7 does not open a second constant link. When a reading is needed, the phone finds the sensor, takes the reading and hangs up. While the pump delivers on time, neither the sensor nor Share is asked, and when the pump comes back the sensor reads stop.

One read also fills in readings missed in the last 24 hours. A sensor that cannot be found is tried less and less often.

A reading seen by two sources is kept once. The G7 sign-on is ported from [xDrip+](https://github.com/NightscoutFoundation/xDrip), which is why the app is GPLv3.

## At each reading

1. The phone asks the pump for its insulin on board, last bolus, clock, Control-IQ mode and whether a bolus is running.
2. It builds the last 12 hours of readings, boluses, basal and carbs from the pump's history.
3. The [forecast model]({{ site.baseurl }}{% link forecast.md %}) runs over those 12 hours and gives a line from 5 to 120 minutes ahead.
4. [Carbs needed]({{ site.baseurl }}{% link suggestions.md %}#carbs-needed) is worked out from the line.
5. If no carbs are needed, the [bolus rule]({{ site.baseurl }}{% link suggestions.md %}#the-bolus-rule) runs.
6. Now shows the answer, and a notification alerts if a suggestion or a carb request starts.

An answer is good for ten minutes after its reading. After that the card goes and Deliver sends nothing.

## History on the phone

Day, [Insights]({{ site.baseurl }}{% link insights.md %}), [Tuning]({{ site.baseurl }}{% link tuning.md %}) and Overview come from the app's history engine. It is written in Python and runs inside the app through Chaquopy, over a SQLite store on the phone.

It works only while Harmonic is on screen. A finished day is worked out once and kept, and Insights and Tuning are worked out once a day. Your logged carbs, your answers on Day, and what the pump's settings were over time sit in the same store.

Test results are kept beside it. [Tuning]({{ site.baseurl }}{% link tuning.md %}#the-tests) puts the two together.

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
