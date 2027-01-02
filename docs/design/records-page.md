# Records server (issue #438)

Status: locked 2027-01-02 by the coordinating session in Connor's place. Pictures, all values made up: `harmonic-ui/src/test/snapshots/roborazzi/RecordsPictureTests`.
Embodiment: shipped (revise). Settings gets one row and a page behind it, from its own components.

## What it is for

He connects the phone to his own server by scanning the code it shows, and sees that his copy there is kept up to date. Connor, 2027-01-02: "the server just sets up a QR code and then you scan it in the harmonic app. Like, really simple setup here."

## Screens

- Settings: a row Records server, after Claude. It reads "Not set up", "Connected" until the first sync, then the time of today's last sync ("2:05 AM") or the day of an older one; amber "Last Dec 27" after a day with nothing sent ("Nothing sent" if it never was), or amber "Not connected" when the phone's key has ended.
- Records server, before: two lines and Scan code, which opens the phone's own scanner. There is nothing to type.
- Records server, connected: a card with Server and Last sync, then Sync now and Disconnect. Connected is on; there is no switch.

## States

- Trying a scanned code: the button reads "Connecting" and is dark. Nothing is kept until the server has answered.
- Trouble is one amber line over the page: "Can't reach the server", "Couldn't connect", "Update the app or the server", "Wrong code", "Code expired" (a newer one replaced it), "Couldn't read the history" or "Scanner not ready".
- The phone's key has ended: amber "Not connected. Scan a new code." and Scan code in the place of Sync now.
- Syncing when he asks: the button reads "Syncing" and is dark.
- Nothing sent yet: Last sync reads "None yet". Nothing for a day: Last sync is amber.

## Allowed strings

- "Keeps an up-to-date copy of your history, carbs and settings on your own server."
- "Run "records pair" on the server, then scan the code."

## Must survive

- Every other row of Settings, its order and its words.

## Rounds

- 2027-01-02 (design) Drawn with the app's own parts. Left out: a switch, since Disconnect does the same, and fields for an address and key, since the code has both.
- 2027-01-02 (design) Newcomer: flow 6, hierarchy 8, type 9, alignment 9, controls 6, wording 7. Taken: Sync now, the last sync's time in Settings, "up-to-date". Left: a question before Disconnect, since no other service here asks and a scan brings it back. Not scored again since.
- 2027-01-02 Connor, of "The server no longer takes this phone": "No microcopy like this." "I just don't want it to say the server no longer takes this phone, like the personification of things is garbage." On the words: "Whatever you want it to say, I don't care." Every line was cut to a plain fact.
- 2027-01-02 The coordinating session, in Connor's place: "locked as drawn", with no question before Disconnect.
