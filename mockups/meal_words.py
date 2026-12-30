"""Meal by the sentence (#419): recipes, shares, foods left out or swapped, and no list as it opens, at 360x780 dp.
Every food and figure is made up. Usage: python3 meal_words.py [sheet ...]   Writes now/ms*.png and build/meal-words.html, which can be tapped through."""
import os, re, sys
HERE = os.path.dirname(os.path.abspath(__file__))
want = sys.argv[1:]
sys.argv = [sys.argv[0], "-none-"]          # load meal_flow.py's drawing without redrawing its sheets
F = {"__file__": f"{HERE}/meal_flow.py"}; exec(open(F["__file__"]).read(), F)
sys.argv = [sys.argv[0]] + want
sheet, top, add, meal, typing, figures, had, go, button, S, SPACE, STUCK, PH, base, shoot, uri, css, shot = (F[k] for k in "sheet top add meal typing figures had go button S SPACE STUCK PH base shoot uri css shot".split())
META, RULE, INK, SHOTS = F["META"], F["RULE"], F["INK"], F["SHOTS"]

def out(html, foods):
    """[html], a meal, with what his words left out of it under its rows."""
    line = f'<div style="padding:10px 0;flex:none">{S("Left out: " + foods, 13, 400, META, "line-height:18px")}</div>'
    i = html.rindex(SPACE); return html[:i] + line + html[i:]
def pick(n, when, right, to): return go(to, f'<div style="display:flex;align-items:center;min-height:54px;border-bottom:1px solid {RULE}"><span style="flex:1;min-width:0;padding-right:10px">{S(n, 15, 400, INK, "display:block;white-space:nowrap;overflow:hidden;text-overflow:ellipsis")}{S(when, 12, 400, META)}</span><span style="flex:none">{S(right, 15, 600)}{S(" g carbs", 12, 400, META)}</span></div>')
def found(text, rows, what): return typing(text, [], "", what=what).replace(go("wait", button("Add", "p", 8)), go("wait", button("Add", "q", 8))).replace(SPACE, f'<div style="margin-top:6px;overflow:hidden;min-height:0;flex:1">{"".join(pick(*r) for r in rows)}</div>', 1)

Y = " · Lunch yesterday"; E = " · Estimated"
T1, T2, T3, T4, T5 = ("my typical morning latte", "12g mayo, 4oz turkey breast, 1oz cheddar", "1/4 serving of the roasted sweet potatoes I made yesterday",
                      "1/8 of the potato soup I created a few days ago", "Same lunch as yesterday, no tomatoes. Swap sweet potatoes for grilled zucchini 150g")
BREAD = ("Sourdough bread", "2 slices, 86 g", (220, 42, 8, 2), "")
FILL = [("Mayonnaise", "12 g" + E, (82, 0, 0, 9), ""), ("Turkey breast", "4 oz" + E, (118, 2, 24, 1), ""), ("Cheddar", "1 oz" + E, (115, 1, 7, 9), "")]
SWEET = ("Roasted sweet potatoes", "1/4 of whole recipe (104 g carbs) · Made yesterday", (142, 26, 2, 4), "")
SOUP = ("Potato soup", "1/8 of whole recipe (216 g carbs) · Made Saturday", (186, 27, 5, 7), "")
LUNCH = [("Turkey breast", "4 oz" + Y, (118, 2, 24, 1), ""), ("Brown rice, cooked", "1/2 cup" + Y, (109, 23, 2, 1), ""), ("Grilled zucchini", "150 g" + E, (32, 5, 2, 1), "")]
look = lambda words, what, had=(): meal(list(had) + [(words, "", None, "look")], known=False, tail=STUCK, what=what)
whole = lambda v: f'<div style="margin-top:4px">{S(v, 14, 400, META)}</div>'
def share(name, vals, amount, all_, on=0, done=True, remove=True):
    page = figures(name, vals, "of recipe", amount, on, done=done, to="r3", remove=remove)
    i = page.index("</h3>") + 5; return page[:i] + whole(all_) + page[i:]

P = {
 "now": ("Now", PH(base())),
 "open": ("Meal, as it opens", typing("", [], "").replace(F["CARET"], F["CARET"] + S("Add food", 17, 400, META, "margin-left:2px"), 1)),
 "t1": ("A usual", typing(T1, [], "", est="l1")), "l1": ("Finding it", look(T1, "Breakfast")),
 "r1": ("Found", meal([("Whole milk", "240 g · Breakfast yesterday", (146, 12, 8, 8), ""), ("Espresso", "60 g · Breakfast yesterday", (5, 1, 0, 0), "")], name="Iced latte")),
 "b2": ("The bread, scanned, set to 2 slices", meal([BREAD], name="Sourdough bread", what="Lunch").replace('data-go="type"', 'data-go="t2"')),
 "t2": ("The rest, typed", typing(T2, [], "", est="l2", back="b2", name="Sourdough bread", what="Lunch")), "l2": ("Working it out", look(T2, "Lunch", [BREAD])),
 "r2": ("The sandwich", meal([BREAD] + FILL, name="Sourdough bread, mayonnaise, turkey breast, cheddar", what="Lunch")),
 "t3": ("A share of a recipe", typing(T3, [], "", est="l3", what="Dinner")), "l3": ("Finding it", look(T3, "Dinner")),
 "r3": ("A quarter of it", meal([SWEET], name="Roasted sweet potatoes", what="Dinner").replace('data-go="fix"', 'data-go="p3"')),
 "p3": ("A tap on the row", share("Roasted sweet potatoes", SWEET[2], "1/4", "Whole recipe: 568 calories, 104 g carbs")),
 "t4": ("A share of a pot", typing(T4, [], "", est="l4", what="Dinner")), "l4": ("Finding it", look(T4, "Dinner")),
 "r4": ("An eighth of it", meal([SOUP], name="Potato soup", what="Dinner")),
 "t5": ("Yesterday's lunch, changed", typing(T5, [], "", est="l5", what="Lunch")), "l5": ("Finding it", look(T5, "Lunch")),
 "r5": ("Changed, and what is left out", out(meal(LUNCH, name="Turkey breast, brown rice, grilled zucchini", what="Lunch"), "cherry tomatoes, sweet potatoes")),
 "f1": ("Typing \"lunch\"", found("lunch", [("Turkey breast, brown rice, sweet potatoes, tomatoes", "Lunch yesterday · 4 foods", 53, "whole"), ("Chicken rice bowl", "Lunch Sunday", 62, "whole"), ("Tomato soup", "Lunch Saturday", 22, "whole")], "Lunch")),
 "whole": ("A tap adds all of it", meal([LUNCH[0], LUNCH[1], ("Sweet potatoes", "150 g" + Y, (135, 26, 3, 0), ""), ("Cherry tomatoes", "50 g" + Y, (9, 2, 0, 0), "")], name="Turkey breast, brown rice, sweet potatoes, tomatoes", what="Lunch")),
 "f2": ("Typing \"sweet\"", found("sweet", [("Roasted sweet potatoes", "Whole recipe · Made yesterday", 104, "p2"), ("Sweet potatoes", "Lunch yesterday · 150 g", 26, "r3"), ("Sweet potato fries", "Saved food · 100 g", 36, "r3")], "Dinner")),
 "p2": ("A tap on a recipe asks how much", share("Roasted sweet potatoes", ("", "", "", ""), "", "Whole recipe: 568 calories, 104 g carbs", done=False, remove=False)),
 "split": ("A recipe split into servings", meal([("Vegetable lasagna", "1/4 of 1 serving (36 g carbs) · Recipe makes 6", (88, 9, 5, 4), "")], name="Vegetable lasagna", what="Dinner")),
 "trouble": ("What cannot be worked out", meal([("the lentil curry I made", "", None, "Not found"), ("Potato soup", "", None, "No amount")], known=False, tail=STUCK, what="Dinner")),
}
sheets = {"ms1-open": "open f1 whole", "ms2-latte": "t1 r1", "ms3-sandwich": "b2 t2 r2", "ms4-recipe": "t3 r3 p3", "ms5-soup": "t4 r4", "ms6-swap": "t5 l5 r5", "ms7-tap-a-recipe": "f2 p2", "ms8-hard": "split trouble"}
for name, ids in sheets.items(): shoot(name, [P[i] for i in ids.split()])

pages = "".join(f'<section id="{k}"><div class="cap">{c}</div>{b}</section>' for k, (c, b) in P.items()).replace(f"url(file://{SHOTS}/now_high.png)", "var(--now)")
JUMP = (("open", "Meal, as it opens"), ("t1", "1. My typical morning latte"), ("b2", "2. Scanned bread, and the rest"), ("t3", "3. 1/4 of the sweet potatoes"), ("t4", "4. 1/8 of the potato soup"), ("t5", "5. Same lunch, changed"), ("f1", "Typing \"lunch\""), ("f2", "Typing \"sweet\""), ("split", "A recipe split into servings"), ("trouble", "What cannot be worked out"))
open(f"{HERE}/../build/meal-words.html", "w").write(f"""<!doctype html><meta charset="utf-8"><title>Meal by the sentence</title><style>{css}:root{{--now:{shot("now_high")}}}
section{{zoom:var(--z,1)}}body{{display:grid;place-items:center;min-height:100vh}}section{{display:none}}section.on{{display:block}}[data-go]:not([data-go=""]){{cursor:pointer}}.jump{{position:fixed;left:16px;top:16px;display:flex;flex-direction:column;gap:8px}}.jump a{{color:#2a2c31;font-size:14px;cursor:pointer}}</style>
<div class="jump">{"".join(f'<a data-go="{k}">{t}</a>' for k, t in JUMP)}</div>{pages}
<script>const show=i=>{{if(!document.getElementById(i))return;document.querySelectorAll("section").forEach(s=>s.classList.toggle("on",s.id===i));if(i[0]==="l")setTimeout(()=>document.getElementById(i).classList.contains("on")&&show("r"+i[1]),1800)}};
document.addEventListener("click",e=>{{const t=e.target.closest("[data-go]");if(t&&t.dataset.go)show(t.dataset.go)}});const fit=()=>document.documentElement.style.setProperty("--z",Math.min(1.4,innerHeight/830));addEventListener("resize",fit);fit();show("open")</script>""")
