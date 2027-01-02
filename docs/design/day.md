# Day: one page, and the filter (#368)
Status: locked 2027-01-02 by Connor: "One page", and to removing the full-screen chart, "Remove it".
Embodiment: shipped (revise). Day is the tab named Glucose. [harmonic-app.md](harmonic-app.md) and [extended-boluses.md](extended-boluses.md) hold for everything not named here.
Stack: the app's own components. Frame: 360 x 780 dp, dark, upright only.
Pictures: `mockups/now/dy1-day.png` and `dy2-states.png`, drawn by the app. Every value in them is made up.

What he sees here: how the day went, what it took, and where each kind of event and each pattern fell. The chart, the filter and the list are on one screen.

## The page, top to bottom
1. The chart, as it was, without the button that opened it.
2. **One line for the day:** a bar of how much of it was low, in range and high, with the time in range in whole percent; Carbs in g; Insulin in U.
3. **The line of kinds.** It scrolls sideways. Each has its name and how many. First Meal, Correction and Control-IQ, then the day's patterns by Insights' names, then Pre-bolus, Suggested, logged Carbs and a round's own carbs. Each is there only on a day that has it.
4. A thin line, and under it the list, which scrolls by itself. All of the above stays where it is. Lows and Rises to answer are at the list's top, then the day's events, as they were.

## Tapping a kind
- It fills. The list closes up around its events, moving, and goes back to its top, without Lows and Rises. On the chart its marks grow, each gets a dot on the glucose line, and all others fade. The line moves so that the whole kind is seen.
- Marks that stand together share one line down from the glucose.
- What it adds up to is under the line: `17.41 U · 123 g · Food 16.56, correction 0.85`, or `9.38 U · Boluses 0.48, basal 8.90` for Control-IQ. A pattern has nothing there.
- The same kind again brings everything back; another takes its place.
- Another day starts with everything. So does coming back to the tab.
- A sideways swipe on the line scrolls it and does not change the day.

## The figures
- Trends' arithmetic for the range, lows marked false left out. Today's are so far. A low or a high too short to see in the bar is drawn 3% wide.
- Each kind is the sum of the list's rows with its name. Control-IQ also has the basal above or below the pump profile (#297).
- Meal is the whole of each bolus with carbs. A pre-bolus is its own kind; it counted as Correction before.
- A pattern's count is the events of the day that have it, so one event can be in a kind and in a pattern.

## States
- No readings: no bar. No insulin data: no Insulin. Nothing at all: neither line.
- The profile's rate not known: Control-IQ has `Boluses 0.48, basal –` and no sum.
- Control-IQ held back more than it gave: a negative number.
- Carbs changed or removed from the list: the day's line and the kinds follow at once.

## Sizes
- Figures 13 sp semibold; names and the line under a kind 12 sp. A kind is 32 dp high, the bar 10 dp.
- The chart is 250 dp, 28 less than it was. A row of the list is 36 dp, 12 less; its text is the size it was. Lows and Rises are 40 dp each, 12 less.
- Colors are the Insulin card's and the glucose line's. Pre-bolus is the meal's color, darker. Patterns and logged carbs have the list's own icons.
- The list and the chart's marks move for 0.3 s.

## Must survive
- The date picker and the swipe between days.
- Lows, Rises and Carbs panels, and the count on the tab.
- An event opened from Insights stays marked, and patterns stay under their events.
- Updating, and Processing data.
- No percentages beside insulin. Two decimals on every insulin amount.

## Gone
- The Insulin card, and with it the pump profile's own basal as a number. What Control-IQ added is under its kind, so not on a day it gave no bolus by itself.
- The full-screen chart with its key.

## Not here
- Averages over days: Trends. What a pattern is and its evidence: Insights.
- One meal looked back on: #451. Connor wants a tap on a meal's row to open it. The row does nothing when tapped until then.

## Amendments
- 2027-01-02 the coordinating session, in Connor's place ("just build them and lock them as you see fit"), on the structure: approved as proposed, "The taller table is accepted."
- 2027-01-02 Connor, shown Set basal as a row: "Am I supposed to click on that, or what's the deal there?" Offered as a small line under the insulin total instead: "Yeah, I guess. I don't know. It feels weird to just have it sitting down there." Moved.
- 2027-01-02 Connor, on a video of the table with its tap-to-filter rows: "It's not interactive at all. Nothing actually shows up when you click on each of those filters in the top pane. [...] there's no motion showing that you're filtering in any way. The filters take up the whole screen, so you have to scroll to then get to the events." The table became the line of kinds, and the filter moves. The bar of the insulin's parts went with the table.
- 2027-01-02 Connor, on a video of the line of kinds: "getting there, but [...] I want the bottom pane to scroll independently." The list scrolls by itself. Lows and Rises moved into it, so that they do not take its room.
- 2027-01-02 Connor, on a video of the list scrolling by itself: "we've gotten a little cramped. I feel like all of these very large numbers that show the stats [...] I think we need to take this to be as dense as we can." The totals, the kinds, the chart and the rows got smaller: 8 events show under the filter where 5 did.
- 2027-01-02 Connor, on a video of that: "I think time and range can be represented via some kind of bar [...] I think all of this can be represented with less numbers in a data table". The bar came, and the figures of a kind went under it, for when it is picked.
- 2027-01-02 Connor asked whether a scorecard tab and a day overview tab were worth having, and whether the meal look back belongs here. Recommended: one page, and a tap on a meal opens its look back. "One page."
- 2027-01-02 Connor: "what does the full screen button even do? What's the point of that". Told that it is the same chart, taller, over its key: "Remove it".
- 2027-01-02 Connor: "this does not need to function landscape at all." If it ever does: the glucose chart on the left, everything else on the right, and a button that makes the glucose chart alone full screen.
