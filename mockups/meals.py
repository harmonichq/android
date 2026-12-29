"""Describe a meal (#410): its panels at 360x780 dp, over the app's own picture of Now.
Every food and figure is made up. Usage: python3 meals.py [sheet ...]   Writes now/ml*.png."""
import os, sys
HERE = os.path.dirname(os.path.abspath(__file__))
want = sys.argv[1:]
sys.argv = [sys.argv[0], "-none-"]          # load now.py's drawing without redrawing its sheets
W = {"__file__": f"{HERE}/now.py"}; exec(open(W["__file__"]).read(), W)
sys.argv = [sys.argv[0]] + want
icon, BLUE, ONBLUE, INK, META, RULE, RAIL, AMBER, MEAL, SURF = (W[k] for k in "icon BLUE ONBLUE INK META RULE RAIL AMBER MEAL SURF".split())
shoot = W["shoot"]
SHOTS = f"{HERE}/../harmonic-ui/src/test/snapshots/roborazzi/NowPictureTests"
CHEV = lambda: icon("chev", 12, META, 2.4)
W["I"]["chev"] = '<path d="M9 5l7 7-7 7"/>'

ITEMS = [("White rice, cooked", "1 cup", (205, 45, 4, 0), False), ("Grilled chicken thigh", "1 medium", (210, 0, 26, 11), False),
         ("Teriyaki sauce", "2 tbsp", (48, 9, 2, 0), True), ("Steamed broccoli", "1 cup", (55, 8, 4, 1), False)]
TOTAL = tuple(sum(i[2][k] for i in ITEMS) for k in range(4))
HEADS = ("Calories", "Carbs", "Protein", "Fat")
S = lambda t, size=17, w=400, c=INK, x="": f'<span style="font-size:{size}px;font-weight:{w};color:{c};{x}">{t}</span>'
g = lambda n, size=11: f'{n}<u style="text-decoration:none;font-size:{size}px;font-weight:400;color:{META}"> g</u>'
CARET = f'<s style="display:inline-block;width:2px;height:20px;background:{BLUE};vertical-align:-3px;margin-left:1px"></s>'
KEYS = '<div class="kb">' + "".join(f'<span>{k}</span>' for k in "123456789") + '</div>'

def phone(body, shot="now_high"):
    return (f'<div class="ph" style="background:url(file://{SHOTS}/{shot}.png) 0 0/360px 780px"><div class="over" style="background:#000a"></div>'
            f'<div class="sheet2"><div class="hd"></div><div class="pad" style="padding-bottom:34px">{body}</div></div></div>')
def title(t, back=True): return f'<h3 style="margin-left:{-2 if back else 0}px;height:auto;min-height:32px">{icon("back", 22, INK) if back else ""}{t}</h3>'
def button(t, kind="p", top=14):
    c = {"p": f"background:{BLUE};color:{ONBLUE}", "q": f"background:{RAIL}", "off": f"background:{RAIL};color:#766d63", "m": f"background:{MEAL};color:#071c1c"}[kind]
    return f'<div class="btn" style="{c};margin-top:{top}px;flex:none">{t}</div>'
row = lambda left, right, h=48: f'<div style="display:flex;align-items:center;justify-content:space-between;min-height:{h}px;margin-top:4px">{left}{right}</div>'
def field(v, on=False, unit="g"):
    return (f'<span style="min-width:92px;height:42px;border-radius:12px;background:{RAIL};border:{2 if on else 1}px solid {BLUE if on else "#6b6259"};display:flex;align-items:center;justify-content:flex-end;padding:0 14px;gap:4px">'
            f'{S(v, 20, 600)}{CARET if on else ""}<span style="font-size:15px;color:{META if unit else "transparent"}">{unit or "g"}</span></span>')
SW = lambda on: (f'<span style="width:52px;height:32px;border-radius:16px;background:{BLUE if on else RULE};position:relative"><span style="position:absolute;top:4px;{"right" if on else "left"}:4px;width:24px;height:24px;border-radius:12px;background:{ONBLUE if on else META}"></span></span>')

# The first step of Bolus with its new line.
def first(carbs, name=""):
    said = S("Carbs", 17, 400, INK, "display:block") + (S(name, 14, 400, META) if name else "")
    return phone(title("Bolus", False) + row(S("Pre-bolus"), SW(False)) + row(f"<span>{said}</span>", field(carbs, not carbs)) + LINK
                 + row(S("Blood sugar"), field("212", unit=None)) + row(S("Correction"), f'<span style="display:flex;gap:14px;align-items:center">{S("+ 2.20 " + S("U", 13, 400, META), 17, 600)}{SW(True)}</span>') + button("Next", "p", 6))
LINK = row(S("Describe meal"), icon("chev", 20, META, 2))

def box(text, on=True, dim=False):
    return (f'<div style="margin-top:12px;min-height:112px;border-radius:16px;background:{RAIL};border:{2 if on else 1}px solid {BLUE if on else "#6b6259"};padding:12px 14px;font-size:17px;line-height:23px;color:{META if dim else INK}">{text}{CARET if on else ""}</div>')
def words(t): return f'<div style="font-size:15px;font-weight:500;color:{AMBER};margin-top:10px">{t}</div>'
MEALTEXT = "cup of rice, a grilled chicken thigh with teriyaki, some broccoli"
def describe(text=MEALTEXT, state=""):
    if state == "wait": tail = f'<div class="btn" style="background:{RAIL};margin-top:14px;color:{META};gap:10px"><span style="width:20px;height:20px;border-radius:10px;border:3px solid {RULE};border-top-color:{BLUE}"></span>Estimating</div>'
    elif state: tail = words(state) + button("Try again", "p", 12)
    else: tail = button("Estimate", "p" if text else "off")
    return phone(title("Describe meal") + box(text, state != "wait", state == "wait") + tail)

# A: a table, the four figures in columns; the ingredients scroll between the meal's row and the button.
COLS = (50, 44, 48, 34)
def cells(v, size, lead=600, c=INK): return "".join(S(x, size, lead if k == 1 else 400, c, f"width:{COLS[k]}px;text-align:right;flex:none") for k, x in enumerate(v))
def head(): return "".join(S(h, 12, 400, INK if k == 1 else META, f"width:{COLS[k]}px;text-align:right;flex:none") for k, h in enumerate(HEADS))
def table(items=ITEMS, total=TOTAL, name="Chicken Rice Bowl", tail=None, shot="now_high", kind="p", word="use"):
    top = f'<div style="display:flex;align-items:flex-end;margin-top:4px"><span style="flex:1"></span>{head()}</div><div style="display:flex;align-items:center;min-height:44px;border-bottom:1px solid {META}">{S("Meal", 17, 600, INK, "flex:1")}{cells(total, 17)}</div>'
    line = lambda n, p, v, low: (f'<div style="display:flex;align-items:baseline;padding:10px 0;border-bottom:1px solid {RULE}"><span style="flex:1;padding-right:4px;min-width:0">{S(n, 15, 400, INK, "display:block;line-height:19px")}'
                                 f'<span style="display:flex;align-items:center;gap:4px;margin-top:2px">{S(p + (" · " if low else ""), 12, 400, META, "white-space:pre")}{S("Unsure", 12, 500, AMBER) if low else ""}{CHEV()}</span></span>{cells(v, 15)}</div>')
    body = f'<div style="max-height:430px;overflow:hidden">{"".join(line(*i) for i in items)}</div>'
    return phone(title(name) + top + body + (tail or button(f"Save, {word} {total[1]} g", kind)), shot)

# B: the total large on top, a block of four per ingredient.
def four(v, size, w): return '<div style="display:flex;margin-top:4px">' + "".join(f'<span style="flex:1">{S(x if k == 0 else g(x, 12), size, w, INK, "display:block")}{S(h, 12, 400, META)}</span>' for k, (x, h) in enumerate(zip(v, HEADS))) + '</div>'
def blocks():
    return phone(title("Chicken Rice Bowl") + four(TOTAL, 26, 600) + "".join(f'<div style="border-top:1px solid {RULE};margin-top:10px;padding-top:10px">{S(n, 15, 600)} {S(p, 12, 400, AMBER if low else META)}{four(v, 17, 400)}</div>' for n, p, v, low in ITEMS) + button(f"Save, use {TOTAL[1]} g"))

# C: carbs lead, as the figure the dose stands on; the other three in one line under each name.
def lead():
    line = lambda v: f'{v[0]} kcal · {v[2]} g protein · {v[3]} g fat'
    return phone(title("Chicken Rice Bowl") + "".join(f'<div style="display:flex;align-items:center;min-height:60px;border-bottom:1px solid {RULE}"><span style="flex:1">{S(n, 17, 400, INK, "display:block")}{S(line(v), 14, 400, META)}</span>{S(g(v[1], 14), 18, 600)}</div>' for n, p, v, low in ITEMS)
                 + f'<div style="display:flex;align-items:center;min-height:64px"><span style="flex:1">{S("Meal", 17, 600, INK, "display:block")}{S(line(TOTAL), 14, 400, META)}</span>{S(g(TOTAL[1], 14), 22, 600)}</div>' + button(f"Save, use {TOTAL[1]} g", "p", 4))

def fix():
    n, p, v, _ = ITEMS[2]
    return phone(title(n) + S(p, 15, 400, META) + "".join(row(S(h), field(x, k == 1, "g" if k else None)) for k, (h, x) in enumerate(zip(HEADS, v)))
                 + f'<div style="display:flex;gap:12px"><div style="flex:1">{button("Remove", "q")}</div><div style="flex:1">{button("Done")}</div></div>')
def saving(): return table(tail=f'<div class="btn" style="background:{RAIL};margin-top:14px;color:{META};gap:10px"><span style="width:20px;height:20px;border-radius:10px;border:3px solid {RULE};border-top-color:{BLUE}"></span>Saving</div>')
def unsaved(): return table(tail=words("Meal not saved · Can't reach SparkyFitness") + button("Try again", "p", 12))
def log(v="", name=""):
    f = f'<div style="flex:7;height:56px;border-radius:16px;background:{RAIL};border:2px solid {MEAL};display:flex;align-items:center;justify-content:space-between;padding:0 14px">{S("Carbs", 15, 400, META)}<span>{S(v, 20, 600)}{CARET.replace(BLUE, MEAL)} {S("g", 15, 400, META)}</span></div>'
    go = f'background:{MEAL};color:#071c1c' if v else f'background:{RAIL};color:{META}'
    return phone(title("Log carbs", False) + f'<div style="display:flex;gap:12px;margin-top:12px">{f}<div class="btn" style="flex:3;{go}">Log</div></div>' + (f'<div style="margin-top:8px">{S(name, 14, 400, META)}</div>' if name else "") + LINK, "now_inRange")
def connect(state=""):
    f = lambda n, v, on=False: f'<div style="margin-top:14px">{S(n, 15, 400, META)}<div style="margin-top:6px;height:56px;border-radius:12px;background:{RAIL};border:2px solid {BLUE if on else RULE};display:flex;align-items:center;padding:0 16px;font-size:17px">{v}{CARET if on else ""}</div></div>'
    bar = f'<div class="sb"><span>2:30</span><span>100%</span></div><div class="bar" style="padding-left:4px;justify-content:flex-start;gap:4px"><div class="ib">{icon("back", 24, INK)}</div>SparkyFitness</div>'
    if state == "on": body = f'<div class="card" style="margin-top:12px"><div class="row"><span>Server</span><u>food.example.com</u></div></div>{button("Disconnect", "q", 16)}'
    else: body = (words(state) if state else "") + f("Server address", "food.example.com") + f("API key", "••••••••••••••••", True) + button("Connect", "p", 20)
    return f'<div class="ph">{bar}<div class="main">{body}</div></div>'

LONG = [("Homemade sourdough grilled cheese sandwich", "1 sandwich, about 2 slices", (1180, 112, 38, 64), False)] + ITEMS[1:]
EIGHT = ITEMS + [("Miso soup", "1 bowl", (84, 8, 6, 3), False), ("Edamame", "1/2 cup", (94, 7, 9, 4), False), ("Pickled ginger", "1 tbsp", (8, 2, 0, 0), False), ("Green tea with honey", "1 mug", (64, 17, 0, 0), True)]
add = lambda items: tuple(sum(i[2][k] for i in items) for k in range(4))
COOKIE = [("Chocolate chip cookie", "1 large", (220, 28, 2, 11), False)]
shoot("ml1-directions", [("A. A table", table()), ("B. Four figures each", blocks()), ("C. Carbs lead", lead())])
shoot("ml2-flow-1", [("1. Bolus", first("")), ("2. Describe", describe()), ("3. Estimating", describe(state="wait"))])
shoot("ml2-flow-2", [("4. Approve", table()), ("5. Saving", saving()), ("6. Saved, carbs in", first("62", "Chicken Rice Bowl"))])
shoot("ml3-states-1", [("No answer", describe(state="Can't reach SparkyFitness")), ("Not saved", unsaved()), ("Fix an ingredient", fix())])
shoot("ml3-states-2", [("Eight ingredients", table(EIGHT, add(EIGHT), "Teriyaki Chicken Dinner")), ("Long names", table(LONG, add(LONG), "Grilled Cheese and Chicken")), ("One more after a saved meal", table(COOKIE, add(COOKIE), "Chocolate Chip Cookie", word="add"))])
shoot("ml3-log-carbs", [("Log carbs", log()), ("Approve", table(COOKIE, add(COOKIE), "Chocolate Chip Cookie", shot="now_inRange", kind="m")), ("Saved, carbs in", log("28", "Chocolate Chip Cookie"))])
shoot("ml4-settings", [("Settings, SparkyFitness", connect()), ("Refused", connect("API key refused")), ("Connected", connect("on"))])
