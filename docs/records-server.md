# The records server

A server at his home keeps a copy of the phone's records, and Claude reads them there (#438). Why it is as it is: [ADR 438](adr/adr-438-records-server.md).

It is reached only from his home network or his own VPN, never from the internet. It can only answer. Nothing it says changes a record on the phone, reaches the pump or sends a dose.

## What is sent

The list is `TABLES` and `FILES` in `harmonic-sync`, and a test holds the sync to it.

- **From the history:** glucose, boluses, basal, insulin on board, pump events, carb entries, answers to prompts, the pump's settings, his decisions on Insights, and what Day needs to draw a day on which the clock changed.
- **From the app's files:** the decision at every reading, the suggestions offered, pre-boluses, Control-IQ on and off, and the meals he approved.
- **Never:** sign-ins and keys, the pump's pairing and serial number, logs, bolus requests, tuning rounds, the forecast record and the app's settings.

## How it stays up to date

- Records are cut into parts: a table's day, a month of carbs and answers, an hour of decisions, and the small tables whole.
- The phone offers each part by its digest. The server says which it does not have so, and the phone sends those whole. A pass that stops anywhere is completed by the next.
- A pass covers the last days. A pass over everything also finds what changed further back.
- Nothing is offered from before the phone's first record, and a phone with no glucose and no pump record offers nothing. So a new or wiped phone does not empty the server.
- A row that a phone changes or removes goes to the server's `replaced_rows`, with its part and the time. Nothing that reached the server is lost there. To put some back is a person's work in the database.
- A pass covers the last days, and once a day everything from the first record to tomorrow. A record outside that, as one dated years ahead by a wrong clock, stays at the server when the phone removes it.

## The keys

There are two, and the server makes both. It keeps only their SHA-256.

- **The phone's** can only write. It is in the QR code that `records pair` draws, with the server's address. Harmonic scans it.
- **Claude's** can only read. It is in the command that `records claude` prints.

Each command makes a new key and ends the old one. Nothing needs a restart.

## Setting it up

The image is `ghcr.io/harmonichq/harmonic-records`.

1. Publish the image. Run the workflow "Records server" on main with `publish` on.
2. Run the image with:
   - `RECORDS_ADDRESS`, the https address the phone and Claude reach it at;
   - `/data` on a disk that is kept, owned by user 10001;
   - port 8080 behind a proxy that has the certificate. The app sends to https only.
   - It runs with a read-only root, no capabilities, and a `/tmp` in memory that allows programs (`--tmpfs /tmp:exec`). `harmonic-server/try-image.sh` runs it so.
3. Run `docker exec harmonic-records records pair`. Scan the code in Harmonic: Settings, Records server.
4. Run `docker exec harmonic-records records claude`. Paste the command it prints on the computer where Claude Code runs.
5. Ask Claude for the status of the records.

Anyone who sees the code or the command has that key. Run the command again to end it.

If the data is lost, pair again. The phone sends all it has, and only the replaced rows are gone.

## What Claude can ask

| Tool | Answer |
|---|---|
| `status` | The last reading and its age, insulin on board, the last bolus and carbs, and the last sync |
| `day` | One day as Day has it, before the app names suggested boluses and pre-boluses |
| `overview` | Overview's cards |
| `insights` | Insights and Tuning |
| `decisions` | What was suggested at each reading, or why nothing was |
| `query` | One SELECT over everything above |

A reading can be some ten minutes old at the server. Claude is told to look at its age.

## Changing what is sent

A change to `TABLES`, `FILES`, how they are cut or how a row is written needs a higher `FORMAT`. The server refuses another format, and the phone says to update the app or the server.

## On the phone

`HarmonicRecords` (`com.harmonichq.android`) pairs the phone and runs `RecordSync` while `CommService` runs: after the history is written, at most every four minutes, and everything once a day. A failed try waits longer each time, up to an hour. It reads the history on threads of its own, so no write waits for it. Nothing that sends a pump command may depend on it.

The address and key are in one encrypted file in the app's no-backup folder. They are in no backup, do not go to a new phone, and a problem report removes them. Disconnect ends a sync that is running and deletes them; the server keeps what it has.
