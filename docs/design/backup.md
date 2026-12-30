# Backup (issue #452)

Status: locked 2026-12-30 by Connor. Pictures, all values made up: `mockups/now/bk1-backup.png`, `bk1-states.png`, drawn by `mockups/backup.html`, which can be tapped through (`?only=a`).
Embodiment: shipped (revise). Settings gets one row and a page behind it, from its own components.

## What it is for

He turns on a daily copy of Harmonic's history and settings in his Google Drive, sees that copies are being made, and puts one back after a lost phone or a mistake.

## Screens

- Settings: a row Backup, first in the last card, over Glossary. It reads "Off", the time of today's backup ("2:05 AM"), the day of an older one ("Dec 29"), or amber "Last Dec 27" (with no backup yet, "Not backed up") while the newest try failed. On Android 10 and earlier there is no row: Drive takes no folder there.
- Backup, before a folder is chosen: two paragraphs and Choose folder, which opens Android's own folder picker. Choosing one turns Every day on. A folder with no copies in it gets the first one at once. A folder that has copies gets none until the next day, Back up now or Restore, so that a new phone does not add an empty one.
- Backup, in use: a card with Every day (a switch), Folder (its name; opens the picker) and Last backup; Back up now; then Backups, the copies in the folder, newest first, each with Restore.
- Restore asks first, in a dialog. Then the page shows only "Restoring", the app restarts, and Backup opens with "Restored Dec 29, 2:05 AM." over the card, once.

## States

- No folder: the two paragraphs. No copies yet: Last backup reads "None yet" and there is no Backups heading.
- Backing up: the button reads "Backing up" and is dark, and so is every Restore.
- A backup failed: amber "Couldn't back up" over the card, or "Couldn't reach the folder", with no list, when it cannot be read. Last backup keeps the last good one.
- A restore failed: amber "Couldn't restore. Nothing on this phone changed." A copy by a newer Harmonic: amber "Update Harmonic to restore this one."
- Every day off: the card, the button and the copies stay.

## Allowed strings

- "Every day, Harmonic saves your history and settings to a folder in your Google Drive and keeps the last 7 copies. To restore one, choose the folder that holds your copies."
- "Passwords, keys and the pump's pairing are left out, so on a new phone you pair and sign in again. The copies are not encrypted: anyone who can open the folder can read them."
- "Restore this backup?" "The history and settings on this phone go back to Dec 29, 2:05 AM. A copy of what is here now is saved to the folder first, and carbs you entered since then are only in that copy." "Harmonic then restarts and gets newer records from the pump. No bolus is suggested until it has them."

## Must survive

- Every other row of Settings, its order and its words.

## Approved screens

- Settings' Backup row — bk1-backup, bk1-states — locked 2026-12-30
- Backup, its dialog and its states — bk1-backup, bk1-states — locked 2026-12-30

## Rounds

- 2026-12-30 (design) Two directions: the copies on the page, or restoring on a page of its own. The first: it shows that copies exist, and saves a page with one list.
- 2026-12-30 (design) Reviewed before Connor saw it. Design reviewer: flow 5, hierarchy 7, type 7, alignment 8, controls 6, drill-downs 6, wording 7. Newcomer: 8, 8, 9, 9, 7, 6, 6. Taken from them: Last backup, Restore on each row in the place of a size and a chevron, "Restoring" and "Restored", the folder that already has copies, the dialog's words, and the shipped heading and amber. Left: a line under the card about the 7 copies, which the first page has said. Not scored again since.
- 2026-12-30 Connor, asked whether the page is locked as drawn, with the copies not encrypted and passwords and pairing left out: "locked."
- 2026-12-30 Built, and pictured in `harmonic-ui/src/test/snapshots/roborazzi/BackupPictureTests`. Settled in the build: "Restoring" stands under the app's own ring, in its semibold; a folder that does not answer when he first chooses it is said over the two paragraphs. A restore asked for while a bolus is in progress is refused with "Couldn't restore. Nothing on this phone changed."
