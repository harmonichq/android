# Devices tab (#139) — structure step

Draft for Connor. Reopens two locked parts of `docs/design/harmonic-app.md`: the five tabs (2026-12-16) and Glucose sources (#124, locked 2026-12-20). Embodiment: shipped (revise). The Pump tab, Settings, Glucose, Pair sensor and Dexcom Share all ship; this rearranges them in the running app from their own components. Frames: `mockups/now/dv1-*.png`, drawn by `mockups/devices.py`. Every value in them is made up.

Brief, from Connor: "I feel like with pump and cgm now we've kind of lost the plot of the setting screen vs the 'pump' screen", then "Yes, Devices tab" to a Devices tab holding the pump and the sensor, with Settings keeping preferences and accounts.

## Round two (after Connor: "needs a better CGM/pump split") — supersedes items 4, 5, 6 and 7 below where they differ

Frames: `mockups/now/dv2-sensor-first.png` and `dv2-pump-first.png` (usual, scrolled to the end, pump not connected with a sensor paired, first run with neither). dv1 stays as round one's record.

The rule, from the coordinator: two titled sections, and every row belongs to exactly one device.

- **Current source: a card of its own, above both sections.** It says where the reading came from, which can be the pump, the sensor or Dexcom Share, so it belongs to no one device. Putting it with Dexcom Share would mean Settings, a screen Now's reading does not open.
- **Section titles: "Sensor" and "Pump"**, in the page's group-label style ("On your phone"). "Sensor" is the locked word (Glucose sources' glossary: "the G7 read by the phone itself"). Connor says CGM, but no locked line uses "CGM", so I kept Sensor. Changing it would be a glossary amendment.
- **Sensor section: one card of up to three rows, and no Sensor page.**
  - Connection: the phone's link, with exactly the old Sensor row's values (the age, Off, None yet, Warming up, the amber link words, No keys). It opens Pair sensor, as the pump's Connection opens Before you pair. With No keys it has no chevron and opens nothing.
  - Session: "6 days left", the pump's sensor-session row moved out of the pump's card. Shown while the pump has served it, grey as the rest of the pump's last values when the pump is not connected.
  - Forget sensor: a text row in Primary, shown with a sensor paired. It opens the Forget sensor dialog.
  - Why no second page: a page repeating one row over two buttons was thin (dv1-sensor), and the pump already pairs from its Connection row.
  - One primary action: Devices carries no filled button at all. Pairing each device is a row, and Forget sensor is a text row, so at most one primary holds.
- **Pump section:** Connection (Connected or amber Not connected, opening Before you pair). Then the pump's alerts: they stay at the top of the pump's own content, which keeps m1's "an alert sits at the top" within the section. Then As of when not connected, Insulin left and Battery, Control-IQ and Site and cartridge, and the active profile. The Sensor row is gone from the pump's card.
- **Order: Sensor first.** My pick, in one sentence: with the short Sensor section first, both devices' state sits above the fold and the pump's Insulin left and Battery still show on the first screen, whereas pump-first puts the whole sensor below the fold in the usual state (dv2-pump-first, Usual).
- Question 1 of round one is settled the coordinator's way: "6 days left" moves to Sensor as Session. One new string, "Session"; the page's prose already calls it "the pump's sensor session" (Glucose sources, Not here).
- Still open, not re-asked: whether a stopped sensor link earns the tab's badge.
- Note: "Connection 18 min ago" reads the phone link as its last reading's age. That is the same value the Sensor row read, under the pump's row name.

## Settled, each with its reason

1. **Name: Devices.** It is Connor's word, and it names what the tab holds: the two things he wears.
2. **Icon: the pump's outline, smaller, with the sensor's disc beside it** (`dv1-devices`, tab bar). It is the existing Pump icon, extended. Material's own "devices" icon (a phone and a monitor) would name the wrong things.
3. **Place: fifth, where Pump is.** Now stays the fixed start destination (Android rule, page line 38), the tab bar stays five equal destinations (line 35), and his thumb already goes there for the pump.
4. **Layout: one scrolling page, not two cards that each open a page.** Pump details are what he goes to the tab for (2026-12-16 amendment, "we'd only [...] go to the pump screen for" them), so they stay on the tab with no extra tap. The sensor's things are touched about once a sensor (every ten days) or when its link stops, so it gets one row. Two cards would put every look at insulin left one tap deeper to save a row he rarely needs. From the top:
   - the pump's alerts, as today, still at the very top (the m1 lock: "An alert sits at the top");
   - **one card of three rows: Current source, Pump, Sensor.** Each device's whole state is in the first 180 dp in every state (`dv1-states`);
   - "As of 2:10 PM" while the pump is not connected, then the pump's details exactly as shipped: Insulin left and Battery, Control-IQ / Site and cartridge / Sensor, the active profile.
5. **The Pump row replaces the "Not connected" card and the Connection row.** Both opened Before you pair, and the row now does that in every state, reading grey "Connected" or amber "Not connected". It is sibling-exact with Glucose's Pump row (60 dp card row, value and chevron), so the page gains no new component and loses one (the 60 dp state card).
6. **The Sensor row opens a Sensor page.** It reads exactly what Glucose's Sensor row reads today: the age, "Off", "None yet", "Warming up", the amber link words, or grey "No keys". The Sensor page is today's Glucose page with three rows removed: a card with the Sensor row, then Pair sensor and, with a sensor paired, Forget sensor (`dv1-sensor`). Pair sensor and Forget sensor need a page off the tab: a second filled button on Devices would break the one-primary-action rule, and Forget sensor should not sit on a tab. In a build without the G7 keys the Sensor row reads "No keys", has no chevron and opens nothing, because the page would hold no buttons (`dv1-first-run`, right).
7. **The Glucose page is deleted, and Current source moves to Devices.** Of Glucose's card, pairing goes to Sensor and Dexcom Share goes to Settings, which leaves Current source and the pump's reading age. A page holding only those fails the deletion test. Current source is a fact about which device fed the reading, so it heads the device card. The pump's reading age is dropped: Now already prints the reading's age, and Current source says when the pump is not the one feeding.
8. **Dexcom Share goes to Settings, first in the services card, in Glucose's place.** It is a sign-in like Tandem Source, not something he wears. Its row reads what Glucose's Dexcom Share row reads today: Share's newest reading's age, "None yet", "Not signed in", or the amber refusal (Wrong password, Account locked, Sign-in refused). As a source it still shows where it counts: Current source reads "Dexcom Share" while it feeds (`dv1-states`, right).
9. **Badge: the rule carries unchanged.** Devices carries the red "!" for a pump alert (low insulin and low battery come as alerts) or a pump that is not connected. A stopped sensor link does not earn it. The badge means "something on that tab needs him" (`Badges.kt`), and while the pump feeds the readings a stopped phone link changes nothing he sees. When readings do stop, Now already says so in amber "No reading". The amber word on the Sensor row is visible on the tab when he looks (Q2 asks whether he wants more).
10. **Each existing tap:**
    - Now's reading → switches to the Devices tab (Glucose is gone), as "Pump not connected" does. Back returns to Now. The 48 dp target and the screen-reader action stay; the action is renamed "Devices".
    - Now's "Pump not connected" → the Devices tab (the 2026-12-17 behaviour, renamed tab).
    - Settings' Glucose row → gone; Dexcom Share takes its place and opens Dexcom Share.
    - Glucose's Pump row → gone with Glucose. Its job, getting to the pump, is the Pump row on Devices.
    - Devices' Pump row → Before you pair → Pair pump. Paired returns to Devices, as it returned to Pump.
    - Devices' Sensor row → Sensor → Pair sensor. Paired returns to Devices, as Pair pump does; it returned to Glucose.
11. **First run** (`dv1-first-run`):
    - neither paired: Current source amber "No reading" (or "Dexcom Share" when signed in), Pump amber "Not connected", Sensor "Off", nothing under the card, badge on;
    - pump paired, no sensor: Sensor "Off" and the pump's details;
    - sensor paired, pump not connected: Current source "Sensor", Pump amber "Not connected", "As of", the details grey, badge on (`dv1-states`, left).
12. **Back:** Devices is a tab, so Back from it returns to Now and Back from Now leaves the app (fixed start, multi-back-stacks). Back on Sensor returns to Devices. Back on Pair sensor stops pairing and returns to Sensor, unchanged. Before you pair and Pair pump are unchanged. Dexcom Share's Back returns to Settings. The Sensor page has no tab bar, as Before you pair has none.
13. **Motion:** Sensor, Pair sensor, Before you pair and Pair pump drill in from Devices. Dexcom Share drills in from Settings. Switching to Devices from Now's reading or "Pump not connected" is a tab switch (the fade), as it is today for Pump.
14. **Settings afterwards, in order:** Dexcom Share, Watch, Tandem Source, Suggested boluses, Pre-bolus target; then Glossary, Send a problem report (`dv1-settings`). The must-survive order of the last six carries.
15. **Words.** One new string: "Devices". "Sensor" becomes a page title as well as a row. Gone from screens: "Glucose" (row, page and screen-reader action), "Connection". Everything else is already locked words.

## Open for Connor

See the questions in the report and at the end of `devices-tab-lock-draft.md`.

## Locked lines this changes (replacement wording in the lock draft)

Main page (`docs/design/harmonic-app.md`):
- Navigation: "Pump — pump status and pairing." → "Devices — the pump and the sensor: each one's state, the pump's details, and pairing both."
- Screens, Now: "tapping the reading opens Glucose" → "tapping the reading opens the Devices tab"; "which live on Pump; a badge on the Pump tab" → "on Devices; a badge on the Devices tab".
- Screens, Pump → Devices (full wording in the draft).
- Screens, Glucose: deleted. Sensor: added.
- Screens, Pair sensor: "opened from Glucose" → "opened from Sensor".
- Screens, Dexcom Share: "opened from Glucose" → "opened from Settings, the first row".
- Motion, first bullet: "Glucose, Pair sensor and Dexcom Share included" → "Sensor, Pair sensor and Dexcom Share included".
- Amendments are history and are not edited. New dated lines replace, where they differ: p3 (the Pump tab's badge), p10 (the Pump tab's badge), m1 (the Connection row), s1 and dx1 (the Dexcom row's place), the 2026-12-16 "Pump when not connected" and "Success returns to Pump" details, the 2026-12-17 "opens the Pump tab", and the #124 lines that name Glucose, its Pump row, or "three taps from any tab".

Glucose sources (#124):
- Navigation, all four lines → Devices → Sensor → Pair sensor; Settings → Dexcom Share; Now's reading → the Devices tab; Devices' Pump row → Before you pair.
- Screens: Settings (the Glucose row) → the Dexcom Share row; Glucose → deleted, its Current source and Sensor rows → Devices; Pair sensor "opened from Glucose" and "Paired: the page closes to Glucose" → opened from Sensor, closes to Devices; Dexcom Share "opened from Glucose" → from Settings; Now "opens Glucose [...] screen-reader action Glucose" → opens Devices, action "Devices".
- States: "Settings' Glucose row" → "Settings' Dexcom Share row"; Glucose's states → split between Devices and Sensor (listed in the draft).
- Interaction map: the rows that open a page are now Devices' Pump and Sensor and Settings' Dexcom Share; the reading's action becomes "Devices".
- Glossary: "Glucose" deleted; "Current source" and "Not connected" keep their meaning, now shown on Devices.
- Served vocabulary: "Pump and Dexcom Share ages" → "Dexcom Share's age" (the pump's reading age is no longer shown).
- Must survive: "Settings: Watch, Tandem Source, ... in that order" → Dexcom Share first, then the same six in the same order; "The Dexcom refusal words, moved from Settings' row to Glucose's Dexcom Share row" → back on Settings' Dexcom Share row; "'Pump not connected' and Glucose's Pump row both opening Pump" → "'Pump not connected' and Now's reading both opening the Devices tab".
- Approved screens: "Settings' Glucose row" and "Glucose" are superseded by Settings' Dexcom Share row, Devices and Sensor.

Carried over unchanged: every Pair sensor line except where it opens from and where it closes to; every Dexcom Share state and word; Now's reading's look (number, arrow, red low, grey old with amber age, amber dashes); Pair pump and Before you pair; the pump's Sensor row (pending Q1); Pump's read-only rule, its alerts, meters, rows, profile and "As of"; the badge rule; the Forget sensor dialog; No keys; every Sensor-row word and meaning; no source label on Now; no glucose alarms.
