# ADR 438 — A server at his home that Claude reads

Status: accepted, 2027-01-02.

## Context

Claude could read the phone's records only through a cable and a debug build. Connor wants Claude to read them without that, and later perhaps a view for a follower. He ruled on two points on 2027-01-02. On where: "No, not a public server, I use Tailscale." On setting it up: "I think a QR code scan maybe would be the best way to do that, where the server just sets up a QR code and then you scan it in the harmonic app. Like, really simple setup here."

## Decisions

1. **The server is reached at home and over his VPN alone.** Claude on his own computers reads it. Claude's cloud sessions cannot, and he does not use them.
2. **The phone is paired by a QR code.** The server makes the phone's key and draws it with the address. He types nothing, and no secret has to be put on the server first. The key in the code works until the next code is drawn. A one-time code traded for a key would leave less on the screen, at the cost of one more request that needs no key. The key can only write, and what it overwrites is kept (6).
3. **Claude has a key of its own, which can only read.** It is in the command that adds the server to Claude Code. A browser sign-in would need a sign-in service for one reader.
4. **The server is in this repository, in Kotlin.** It works out Day, Overview and Insights with `harmonic-analysis`, and why no bolus was suggested with `harmonic-suggestions`. So Claude and the app cannot differ, and one pull request changes both sides.
5. **Parts are compared by digest.** The phone remembers nothing of what it sent, so no mark can be wrong after a restore. Sending the whole database each time is simpler, and far too much every five minutes.
6. **The phone's records stand, and the rows they replace are kept.** A restored phone has gaps and older rows. The tools then show the phone's version, and the rest is in `replaced_rows`.
7. **The server keeps the phone's own tables.** The analysis reads them as it does on the phone. Files are kept line by line as the app wrote them.
8. **Nothing goes back.** The server answers only which of the offered parts it wants. The phone refuses an answer that names any other.
9. **An image is published by a person.** A merge changes nothing at his home.

## Consequences

- While the phone is away with the VPN off, the server is behind. It catches up by itself.
- One phone is paired at a time. A second would replace the first one's records day by day.
- The server's file is not encrypted. Whoever has the machine has the records.
- Claude's own company sees what Claude reads, as with anything he shows it.
