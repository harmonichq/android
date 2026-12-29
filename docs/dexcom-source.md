# Reading Dexcom on the phone

2026-12-16, for issue 4 (A2). Connor chose Dexcom Share as the only source of glucose: "Share only. In theory, this app could become my one diabetes app on my phone." Share needs internet. With no signal on the phone, no new readings come in and the watch stops updating. Connor accepted that. On 2026-12-20 this decision was replaced by `docs/adr/adr-124-glucose-sources.md` (issue 124): the pump's readings come first, and Share is the last fallback, asked when the pump's reading is late or no pump is connected, and only while no sensor can be asked or its last read missed.

Each fact below is marked **confirmed**, with the page that says it, or **guess**. No request was ever sent to Dexcom while building this; every test talks to a fake server.

## Dexcom Share

### What it is
- Share is the service behind Dexcom's Follow app. Open source apps read it with the same requests the Follow app makes.
- Dexcom documents none of it, and does not support its use by other apps; that is a guess, since no Dexcom page describes it.
- Dexcom's official developer API is a different service. Phone readings reach it an hour late in the US and three hours late elsewhere, so it cannot give live glucose. Confirmed: [Dexcom developer API](https://developer.dexcom.com/docs/dexcomv3/endpoint-overview).
- The facts below come from [pydexcom](https://github.com/gagebenne/pydexcom), an MIT-licensed Python library, including its recorded test traffic. [share2nightscout-bridge](https://github.com/nightscout/share2nightscout-bridge) and [Loop's Share client](https://github.com/LoopKit/dexcom-share-client-swift) were read for facts only.

### What must be set up in the Dexcom app
- Share must be on, with at least one follower invited. Confirmed: pydexcom README.
- Sign in with the account of the person wearing the sensor, not a follower's account. Confirmed: pydexcom README.
- What Share answers when Share is off or there is no follower is not documented. Guess: an empty list. The app reports that as "No readings".

### Servers
Confirmed: [pydexcom const.py](https://github.com/gagebenne/pydexcom/blob/main/pydexcom/const.py).

| Where | Address | Application id |
|---|---|---|
| United States | `https://share2.dexcom.com/ShareWebServices/Services` | `d89443d2-327c-4a6f-89e5-496bbb0317db` |
| Outside the US | `https://shareous1.dexcom.com/ShareWebServices/Services` | same as the US |
| Japan | `https://share.dexcom.jp/ShareWebServices/Services` | `d8665ade-9673-4e27-9ff6-92db4ce13d13` |

### Requests
Every request is a POST with a JSON body. Confirmed: pydexcom source and recorded traffic.

1. `General/AuthenticatePublisherAccount` with `accountName` (username, email or phone number), `password` and `applicationId`. Dexcom answers with the account id, a quoted UUID.
2. `General/LoginPublisherAccountById` with `accountId`, `password` and `applicationId`. Dexcom answers with a session id, a quoted UUID.
3. `Publisher/ReadPublisherLatestGlucoseValues?sessionId=…&minutes=…&maxCount=…` with an empty JSON body. Dexcom answers with a list of readings, newest first. At most 1440 minutes and 288 readings can be asked for; those are pydexcom's limits. Guess: Share keeps exactly 24 hours.

The account id is kept, so later sign-ins need only request 2.

### A reading
- An answer looks like `{"WT":"Date(1745081013817)","ST":"Date(1745081013817)","DT":"Date(1745081013817-0400)","Value":224,"Trend":"Flat"}`. Confirmed: pydexcom recorded traffic.
- WT is used as the reading's time. Bridge and Loop use WT and pydexcom uses DT; in every recorded reading they hold the same instant. Confirmed: the three sources above.
- The trend arrives as a name or a number, both seen in use: None 0, DoubleUp 1, SingleUp 2, FortyFiveUp 3, Flat 4, FortyFiveDown 5, SingleDown 6, DoubleDown 7, NotComputable 8, RateOutOfRange 9. None, NotComputable and RateOutOfRange give no arrow. Confirmed: pydexcom const.py, bridge.
- Readings show up in Share some time after the sensor takes them. No source measures how long; the test screen does.

### LOW and HIGH
- Dexcom's official API sends 39 for "below 40" and 401 for "above 400". Confirmed: [official API](https://developer.dexcom.com/docs/dexcomv3/operation/getEstimatedGlucoseValuesV3).
- How Share sends them is not documented, and none of the clients treats them specially. Guess: the same 39 and 401.
- The app stores any value under 40 as LOW and over 400 as HIGH, with no number, so nothing can use 39 or 401 as a measured value.

### Errors
- Errors are HTTP 500 with `{"Code": …, "Message": …, "TypeName": "FaultException"}`. Confirmed: pydexcom recorded traffic.
- `SessionIdNotFound` and `SessionNotValid` mean the session expired. The app signs in again once and asks again, without asking Connor. Confirmed: pydexcom does the same.
- A wrong password is `AccountPasswordInvalid`. An unknown username is `SSO_InternalError` with "Cannot Authenticate by AccountName" or "…AccountId". Confirmed: [pydexcom dexcom.py](https://github.com/gagebenne/pydexcom/blob/main/pydexcom/dexcom.py).
- `SSO_AuthenticateMaxAttemptsExceeded` means the account is locked. Confirmed: pydexcom.
- Repeated wrong logins lock a Dexcom account for 10 to 15 minutes. Confirmed that Nightscout says so: [Nightscout troubleshooting](https://nightscout.github.io/troubleshoot/dexcom_bridge/).
- The app never retries a refused sign-in. It stops and says "Wrong username or password" or "Account locked" until Connor signs in again.
- Any other answer to a sign-in request that is not a success also stops the feed: an unknown code, a 4xx, or a web page. The screen says "Dexcom refused the sign-in". Only failing to reach Dexcom, or no answer in time, is tried again.
- The refusal is kept in memory as well as saved. If saving it fails, the sign-in is deleted, so no restart can try the password again.
- How long a session lasts is not documented. Guess: about a day. The app renews it whenever Dexcom says it expired.

## How the app uses it
- Module `harmonic-glucose`, package `com.harmonichq.glucose`. `Glucose.feed(context)` returns the one `GlucoseFeed`: `latest()`, `since(time)` and `changes`. It holds the pump's readings and Share's in one store. `Glucose.share(context)` is Share's account: its state, username, sign-in and sign-out.
- The pump's readings come in through `Glucose.fromPump`: its current reading and the G6/G7 readings in its history, moved onto the phone's clock (`PumpGlucose`, in `:mobile`). A reading the pump dated before its clock was first measured is not taken, nor a history reading more than a day old, nor a number of 0 or below; LOW and HIGH are kept whatever value comes with them.
- Each reading keeps its time and trend, LOW or HIGH with no number, the time the phone received it, and its source.
- Two readings less than 150 seconds apart are one sensor reading, whatever their sources: a reading sent twice is kept once, and the pump's copy replaces Share's. Each such copy is logged with the seconds between them and which was kept, never the value.
- A reading timed after the phone's clock is neither stored nor served. When the clock is set right, the next ask brings it in.
- Share counts the minutes asked for back from its own clock. The app reads Dexcom's clock from each answer's Date header and widens the next ask by however much the phone runs slow (15 minutes before the first answer), so a slow phone clock loses no readings.
- An entry that is not a usable reading (no time, or no number) is skipped and counted, and the rest of the answer is kept. The test screen shows the count.
- After a gap, the app asks Share for everything since the newest reading kept, from either source, up to a day; at sign-in with none kept, the whole day. So nothing Share kept after the newest reading is lost. A gap before the pump's newest reading is not filled from Share: the pump's history fills it.
- The app asks 20 seconds after the next reading is due, five minutes after the last. While no new reading comes, it asks after 30 seconds, then every minute, then every two minutes, then every five.
- With a pump registered, that ask goes to the pump. Once the pump's reading is 2 minutes late, or when no pump is connected, the paired sensor is asked first; Share is asked then only if no sensor can be asked or the sensor's last read missed, until a sensor reading comes (ADR 124), and then keeps the schedule above.
- With no internet or with Dexcom erring, it backs off from 30 seconds to five minutes.
- States for the screens: Signed out, Working, No internet, Dexcom not answering, Wrong username or password, Account locked, Dexcom refused the sign-in, No readings. No readings means signed in but nothing in the last 15 minutes: Share off, or the sensor not sending.
- The sign-in is encrypted with an AES key held in the Android Keystore. It is stored in the app's no-backup folder; a restored copy could not be decrypted anyway.
- Both apps' backup and device-transfer rules leave out the sign-in file and the glucose database. Harmonic's cloud backup holds nothing at all, and what goes to a new phone is in [ADR 187](adr/adr-187-backup.md).
- The password is never logged. The sign-in's printed form shows only the server.
- Signing out deletes the sign-in and Share's readings, never the pump's; signing in to another account does the same. It takes effect at once, even while an ask is waiting on Dexcom: that ask's answer is dropped and, with no pump registered, no more asks are planned.
- The screens read the username the feed keeps in memory, so showing it never decrypts the stored sign-in.

## Staying alive with the screen off
- A wake-up alarm (`setExactAndAllowWhileIdle`) runs each ask. A wake lock is held while it runs, long enough for every request in the ask to time out (about three minutes). After asking the pump, one is held at most 10 seconds for its answer, and released at once when the answer has nothing new, unless a new reading came from the pump during the wait. Asking the paired sensor holds one until the read has started and holds its own.
- The alarm asks the pump first, while `CommService` has registered it. It keeps running when Share is signed out.
- Starting the feed again (the service restarting) keeps the ask already planned rather than moving it.
- A foreground service keeps the process alive. Apps with a running foreground service have network access in Doze. Confirmed: [power details](https://developer.android.com/topic/performance/power/power-details).
- In the main app, that service is ControlX2's own pump service, `CommService`. It gains a line that starts the feed and one that registers the pump's ask, and no second service is added.
  - Limit: when ControlX2's service is off, or the phone is set as a client of the watch, nothing keeps the feed running.
- In the test app, a small service of its own (type `specialUse`) does the same. It starts again after a restart. Guess: a sideloaded app may use `specialUse` without review.
- Exact alarms need "Alarms & reminders" permission. Android 14 leaves it off for a new install unless the app's battery setting is Unrestricted. Confirmed: [Android 14 exact alarms](https://developer.android.com/about/versions/14/changes/schedule-exact-alarms). The test screen shows it, with a button to the page that allows it. Without it, Android may delay asks by many minutes.
- **Limit:** in deep Doze (phone still, screen off for a while), Android fires these alarms at most about once every nine minutes. Confirmed: [Doze](https://developer.android.com/training/monitoring-device-state/doze-standby). An app the user has exempted from battery optimization has no such limit. Confirmed in Android's source, [AlarmManagerService](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/apex/jobscheduler/service/java/com/android/server/alarm/AlarmManagerService.java) (`isUidPowerSaveUserExempt`); Connor's phone exempts Harmonic (seen 2026-12-29).
  - So without the exemption, while the phone lies untouched, a reading can reach the phone up to about ten minutes after its time.
  - None is lost: the next ask fetches it with its own time. The test screen counts these as "fetched late".
- Samsung: apps in "Sleeping apps" have their alarms and foreground services restricted. Apps in "Deep sleeping apps" do not run at all until opened. Confirmed: [Samsung app management](https://developer.samsung.com/mobile/app-management.html).
  - Settings > Battery > Background usage limits > Never sleeping apps exempts an app. dontkillmyapp reports Samsung putting apps back on the sleeping lists after updates. Confirmed that the site says so: [dontkillmyapp](https://dontkillmyapp.com/samsung).
- Battery: one HTTPS request of a few kilobytes every five minutes, about 290 a day, each waking the radio for a few seconds. Guess: around 1 to 3% of a day's battery. The one-day test measures it on Connor's phone.

## Notification reading, dropped
An earlier version of this pull request read the Dexcom app's notification instead. It was dropped when Connor chose Share. That work found that the notification has no reading time, no arrow that can be read, and no missed readings, and that it needs notification access.
