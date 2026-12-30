"""Meal, laid out to say it takes a whole sentence (#419), at 360x780 dp.
Every food and figure is made up. Usage: python3 meal_note.py [sheet ...]   Writes now/mn*.png."""
import os, sys
HERE = os.path.dirname(os.path.abspath(__file__))
want = sys.argv[1:]
sys.argv = [sys.argv[0], "-none-"]          # load meal_flow.py's drawing without redrawing its sheets
F = {"__file__": f"{HERE}/meal_flow.py"}; exec(open(F["__file__"]).read(), F)
sys.argv = [sys.argv[0]] + want
sheet, icon, S, SPACE, button, shoot, CARET, PEN = (F[k] for k in "sheet icon S SPACE button shoot CARET PEN".split())
META, RULE, INK, RAIL, BLUE, ONBLUE = (F[k] for k in "META RULE INK RAIL BLUE ONBLUE".split())

SWAP = "Same lunch as yesterday, no tomatoes. Swap sweet potatoes for grilled zucchini 150g"
REST = "12g mayo, 4oz turkey breast, 1oz cheddar"
HINT = "Type it like you&rsquo;d say it: &ldquo;same lunch as yesterday, no tomatoes&rdquo;"
LUNCH = [("Turkey breast", "4 oz · Lunch yesterday", (118, 2, 24, 1), ""), ("Brown rice, cooked", "1/2 cup · Lunch yesterday", (109, 23, 2, 1), ""), ("Grilled zucchini", "150 g · Estimated", (32, 5, 2, 1), "")]
BREAD = [("Sourdough bread", "2 slices, 86 g · Scanned", (220, 42, 8, 2), "")]
FILL = [("Mayonnaise", "12 g · Estimated", (82, 0, 0, 9), ""), ("Turkey breast", "4 oz · Estimated", (118, 2, 24, 1), ""), ("Cheddar", "1 oz · Estimated", (115, 1, 7, 9), "")]

def top(what="Lunch"):
    return f'<div style="display:flex;align-items:center;height:48px;margin-top:-8px;flex:none"><span style="display:flex;margin-left:-2px;margin-right:8px">{icon("back", 22, INK)}</span>{S("Meal", 20, 600, INK, "flex:1")}<span style="display:flex;align-items:center;gap:4px">{S(what, 15, 400, META)}{icon("down", 16, META, 2)}</span></div>'
def pill(t, i=None, on=False):
    return f'<span style="height:44px;border-radius:22px;padding:0 16px;display:flex;align-items:center;gap:8px;background:{BLUE if on else RAIL};flex:none">{icon(i, 20, INK) if i else ""}{S(t, 15, 600 if on else 500, ONBLUE if on else INK)}</span>'

# His words are the page: written large, with no box. They stay above the foods they gave, and carbs lead.
def bar(add): return f'<div style="display:flex;gap:8px;flex:none">{pill("Scan", "scan")}{pill("Enter numbers")}<span style="flex:1"></span>{pill("Add", on=True) if add else ""}</div>'
def note(text=""):
    body = f'{S(text, 20, 400, INK, "line-height:28px")}{CARET}' if text else f'{CARET}{S(HINT, 20, 400, "#8a8076", "line-height:28px")}'
    return sheet(top() + f'<div style="margin-top:8px;flex:none">{S("What are you eating?", 15, 600, META)}</div><div style="margin-top:8px;flex:1">{body}</div>{bar(text)}', keys=True)
def said(t, left=""):
    out = f'<div style="margin-top:4px">{S("Left out: " + left, 14, 400, INK)}</div>' if left else ""
    return f'<div style="display:flex;align-items:flex-start;gap:10px;padding:14px 0 6px;flex:none"><div style="flex:1;border-left:2px solid #6b6259;padding-left:10px">{S("&ldquo;" + t + "&rdquo;", 14, 400, META, "display:block;line-height:19px")}{out}</div><span style="margin-top:2px">{PEN}</span></div>'
def total(rows):
    v = [sum(r[2][k] for r in rows) for k in range(4)]
    return f'<div style="display:flex;align-items:baseline;gap:8px;margin-top:4px;flex:none">{S(v[1], 40, 600)}{S("g carbs", 17)}</div><div style="border-bottom:1px solid {META};padding-bottom:12px;flex:none">{S(f"{v[0]} calories · {v[2]} g protein · {v[3]} g fat", 14, 400, META)}</div>'
def food(n, p, c, _): return f'<div style="display:flex;align-items:center;min-height:58px;padding:6px 0;box-sizing:border-box;border-bottom:1px solid {RULE};flex:none"><span style="flex:1;min-width:0">{S(n, 17, 400, INK, "display:block")}{S(p, 13, 400, META)}</span>{S(c[1], 20, 600)}{S("&nbsp;g", 13, 400, META)}<span style="display:flex;margin:0 -4px 0 8px">{icon("chev", 16, META, 2)}</span></div>'
def result(groups, what="Lunch"):
    body = "".join((said(w, left) if w else "") + "".join(food(*r) for r in rows) for w, left, rows in groups)
    more = f'<div style="display:flex;gap:8px;flex:none"><span style="flex:1;height:44px;border-radius:22px;background:{RAIL};display:flex;align-items:center;padding:0 16px">{S("Add something else", 15, 400, META)}</span>{pill("Scan", "scan")}</div>'
    return sheet(top(what) + total([r for g in groups for r in g[2]]) + body + SPACE + more + button("Save"), tall=True)

SWEET = [("Roasted sweet potatoes", "1/4 of whole recipe (104 g carbs)<br>Made yesterday", (142, 26, 2, 4), "")]
shoot("mn1-write", [("Meal, as it opens", note()), ("Say all of it at once", note(SWAP)), ("What it became", result([(SWAP, "cherry tomatoes, sweet potatoes", LUNCH)]))])
shoot("mn2-more", [("Bread scanned, the rest typed", result([("", "", BREAD), (REST, "", FILL)])), ("A share of a recipe", result([("1/4 serving of the roasted sweet potatoes I made yesterday", "", SWEET)], "Dinner"))])
