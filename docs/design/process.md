# How a screen is designed

How every new or changed screen gets from an idea to "locked". It comes from designing the Tuning pages with Connor (#283). A rule marked "(design)" is the design's own; the rest is what Connor asked for or corrected. Rules about one screen live on that screen's page in `docs/design/`.

## How much of this a change needs

Connor has not ruled on this. (design)

| Change | What it needs |
| --- | --- |
| **Small:** text that is cut, spacing, a wrong color, one line or one state that a lock already covers | Fix it with the shipped parts. Look at the picture yourself. No reviews, no directions. The pull request has the before and after pictures. |
| **Middle:** a new line, state or control that no lock covers, on a screen that keeps its shape | One drawing, one newcomer review, then Connor. |
| **Full:** a new screen, a new flow, a new chart, or a screen that changes its shape | All the steps below. |

If a small change turns out to need a new word, a new control or a choice Connor has not made, it is a middle one. A change Connor asked for by name (a color, a word) can be shown at once.

## The steps

1. **Say what it is for.** One sentence on what Connor decides there, and the facts that decision needs. Read the shipped screens and the decisions already made. Do not ask again what is decided.
2. **List everything the shipped screens show and do,** on every variant. Each item is kept, moved to a named place, or dropped by Connor. Check the drawing against that list before each review.
3. **Design the whole flow, not one screen.** Follow it from start to finish: what Connor sees, does, and sees afterwards. A part that was missed goes back into the design; it is never added underneath.
4. **Start from the data, not the layout.** Choose the one picture that shows the facts together. Boxes and rows come last.
5. **Draw two or three directions that differ in idea,** not in decoration. (design)
6. **Tune the one that works.** Change what Connor named and keep the rest. Criticism is not a reason to strip the screen down, to add more charts, or to change the font.
7. **Draw it on Connor's real data as soon as the idea holds.** See "Real data".
8. **Have it reviewed, twice,** and fix what is found. See "The two reviews".
9. **Then show Connor.** Never before both reviews are back and their findings are fixed. Give the scores, what was fixed, and which findings were left and why. If it changed after its last score, say so.
10. **Ask one question,** at the end, in plain words. Then back to step 6 with the answer, and through step 8 again.
11. **Check the hard cases before "locked":** no data, little data, one value and many, a very short stretch of time, every state with a different button. (design)
12. **"Locked" is Connor's word.** "Looks better" is a direction, not a lock. Nothing is built before it.

After every round, add a dated line with Connor's own words to the screen's page. Mark the design's own choices "(design)".

## Showing it

- A page Connor can tap through, in the Browser pane. Not a sheet of small pictures.
- The phones fill the pane: no zooming, no panning, no empty space around them.
- Two phones at most, side by side, each with a caption outside it that says how it differs from the other.
- The app's real font, colors and bottom bar. (design)
- Finish the page before opening it.
- Say what a drawing tells Connor, not what its parts are.

**Through the coordinator session.** An agent that does not talk to Connor directly does the same work, reviews included, before it hands anything over. (design)
- It gives the coordinator the file's path, the scores, the findings left and why, what is made up in the picture, and the one question.
- The coordinator shows it as above and sends back Connor's exact words, not a summary.
- The agent writes those words, dated, on the screen's page. Only Connor's own "locked" locks it; the coordinator's opinion does not.

## The two reviews

Both are fresh subagents with a named model, read-only. Give them sharp pictures (3x where they fit), the source to measure from, and what is already settled. Do not tell them what you think is wrong. Never put personal, project or health details in a search.

1. **The design reviewer** researches good app design first, then rates.
   - It reads published guidance and writes a short rubric with its sources.
   - It lists the text styles and buttons with their sizes, and compares them with the shipped screens.
   - It looks for what Connor found by eye: type that does not match, text that does not line up, values and buttons of different sizes in one row, and drill-downs where nobody expects one.
   - It scores flow, hierarchy, type, alignment, controls, drill-downs, chart and wording from 1 to 10, and lists findings worst first, each with a measurement and one exact fix.
   - When Connor questions the structure itself, send it Connor's words and ask for a design, not only a score.
2. **The newcomer** has never seen the screen and did not design it. (design)
   - It first gets the pictures alone, and writes what it thinks each number, mark and button means.
   - Only then, in a second message, it gets the explanation, says where it was wrong, and scores the same areas.

A finding against Connor's own words, or against how the rest of the app works, is not taken; say which and why. Stop when the findings left are taste. (design)

## Rules for the screen itself

- **Design for normal text size.** Connor, 2026-12-23: "chill on large text fixes, this app is just for me, and it's pretty data dense." No drawings, fixes or reviews for large text, and dense is fine. Large-text pictures the app already has can stay.
- **Nothing needs a card.** That includes the rows and settings under a chart.
- **The main answer needs no tap.** What is there now, what was measured and what is suggested stand together.
- **Do not mix evidence and settings.** A control stands with the thing it changes.
- **Background data stays in the background:** dim, and behind everything else.
- **Nothing outshines the rest.** No pure white line among muted colors.
- **Do not draw what is not true.** Values that do not connect are not joined. Something that crosses midnight is one thing.
- **Zoom in on the numbers that matter.** Extreme outliers do not set a scale. Leaving them out of a calculation is a separate decision, for Connor.
- **What is selected is plain at a glance.**
- **A number that does not follow from the ones beside it** needs the one that links them. (design)
- **No count or label that has to be explained.** If a fact does not help the decision, leave it out.
- **Text, values and buttons match:** one set of shipped sizes, shared edges, and a drill-down only where it is expected.
- **An action is named for what it does.** Two on one page never share a name. (design)
- **Only what is true now.** No words about what the app used to do or would have done.
- **Connor decides.** Safety facts stand next to the choice; they do not hide it.
- **No suggestion, no message.**
- **Hours are not headings.** Show time on the axis.
- **A chart keeps its scale** when something on it is tapped. (design)

## With `/ui-craft`

`/ui-craft` still applies, and its lock page is the contract a build is checked against. (design)
- It owns the lock page's format, the prechecks, the build modes and `mockups/INDEX.md`.
- This page wins on how directions are drawn, reviewed and shown. The two reviews take the place of its cold critique. The Browser pane takes the place of its canvas, because a canvas is published and real data must not be.
- Its limit of three rounds holds as a check: after three, say what is not settled and ask whether to go on.
- Its library and sync steps do not apply; the app has its own components.

## Real data

[HARMONIC.md](../HARMONIC.md) has the rule. In short: a read-only copy, used on this Mac only, and deleted when the numbers are out. Drawings from it go in `build/`, which git ignores. They are never published, committed or put in a pull request; pictures there use made-up data. If the data changes what the design says, tell Connor, and say what it does not include.
